package com.mindisle.app.data.repo

import android.content.Context
import com.mindisle.app.data.db.ImageTaskEntity
import com.mindisle.app.data.db.ImageWorkEntity
import com.mindisle.app.data.model.ImageGenRequest
import com.mindisle.app.data.remote.ChatTools
import com.mindisle.app.data.remote.ImageApiClient
import com.mindisle.app.data.secure.SecretBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 生图仓库：负责任务队列、并发控制、落盘与作品记录。
 *
 * 设计要点：
 * - **任务化**：点生成立刻入库为 task 并返回，不阻塞 UI。UI 可继续填下一条。
 * - **串行队列**：同一时刻只跑 [MAX_CONCURRENT] 个，避免中转限流。
 * - **文件落盘**：图片写进 `filesDir/generated/`，数据库只存路径。
 * - **完成后清理**：task 标记 done 并删除，work 入库，通过 [finishedEvent] 通知 UI 弹提示。
 */
class ImageRepository(
    private val context: Context,
    private val db: com.mindisle.app.data.db.AppDatabase,
    private val store: com.mindisle.app.data.prefs.StoreRepo,
    private val secrets: SecretBox,
) {

    private val api = ImageApiClient()
    private val usageApi = com.mindisle.app.data.remote.UsageApiClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 同时最多跑 2 个，够用且不容易被中转限流 */
    private val semaphore = Semaphore(MAX_CONCURRENT)

    /** 排队中的任务（内存队列，重启后由 DB 里的 pending 恢复） */
    private val queue = Channel<String>(Channel.UNLIMITED)

    private val _finishedEvent = MutableStateFlow<FinishedEvent?>(null)
    /** 有作品生成完成时发出一次，UI 收到后弹通知并清空 */
    val finishedEvent: StateFlow<FinishedEvent?> = _finishedEvent.asStateFlow()

    val works = db.imageWorkDao().observeAll()
    val tasks = db.imageTaskDao().observeAll()

    init {
        // 队列消费者
        scope.launch {
            for (taskId in queue) {
                scope.launch {
                    semaphore.withPermit { runTask(taskId) }
                }
            }
        }
        // 上次没跑完的任务，重启后接着跑
        scope.launch {
            db.imageTaskDao().active().forEach { queue.send(it.id) }
        }
    }

    // ---------------------------------------------------------------- 对外

    /** 提交一个任务，立刻返回 taskId；真正执行在后台 */
    suspend fun submit(req: ImageGenRequest): String {
        val id = UUID.randomUUID().toString()
        db.imageTaskDao().upsert(
            ImageTaskEntity(
                id = id,
                prompt = req.prompt,
                kind = req.kind,
                requestSize = req.size,
                frameCount = req.frameCount,
                frameDurationMs = req.frameDurationMs,
                textToImage = req.textToImage,
                status = "pending",
                progress = 0,
                createdAt = System.currentTimeMillis(),
            )
        )
        queue.send(id)
        return id
    }

    suspend fun cancelTask(id: String) {
        db.imageTaskDao().delete(id)
    }

    suspend fun deleteWork(id: String) {
        val work = db.imageWorkDao().byId(id) ?: return
        runCatching { File(work.filePath).delete() }
        db.imageWorkDao().delete(id)
    }

    /**
     * 保存用户从相册选的图（聊天里发的那种）。
     *
     * ## 为什么要走 image_works
     *
     * 聊天发图原本只是把 Base64 塞进请求体、缩略图存进 messages.imageThumbs，
     * **原图不落盘**——所以 OSS 备份完全覆盖不到它，换机就丢了。
     *
     * 这里把原图存成 ImageWorkEntity（textToImage=false），
     * 就能复用已有的 blob 备份链路：
     * - 实时：ChatBackup.enqueueMessage → enqueueWorkBlob
     * - 回填：backfillStandaloneImages 会扫全表
     * - 恢复：按 att 事件里的 sha 下载还原
     *
     * 用 textToImage=false 标记为「用户上传」，作品页据此过滤，
     * pruneOverflow 也不会清理它们。
     *
     * @return 落库后的作品记录；失败返回 null（不影响发消息主流程）
     */
    suspend fun saveUserImage(
        bytes: ByteArray,
        mime: String,
        fileName: String = "",
        /** 所属会话，用于把图归到该会话的 OSS 文件夹下 */
        convId: String = "",
    ): ImageWorkEntity? = runCatching {
        val id = java.util.UUID.randomUUID().toString()
        val dir = File(context.filesDir, "user_uploads").apply { mkdirs() }
        val ext = when (mime) {
            "image/gif" -> "gif"
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            else -> "png"
        }
        val f = File(dir, "$id.$ext")
        f.writeBytes(bytes)

        val work = ImageWorkEntity(
            id = id,
            // 用户图没有提示词，用文件名占位，方便恢复后还能看出是哪张
            prompt = fileName.ifBlank { "用户上传的图片" },
            kind = "image",
            filePath = f.absolutePath,
            sizeBytes = bytes.size.toLong(),
            // textToImage=false 表示「不是纯文生图」；
            // source="user" 才是「用户上传」的准标记，作品页和清理配额都靠它
            textToImage = false,
            source = "user",
            convId = convId,
            createdAt = System.currentTimeMillis(),
        )
        db.imageWorkDao().upsert(work)
        work
    }.getOrNull()

    suspend fun clearFinishedTasks() = db.imageTaskDao().clearFinished()

    /**
     * 删除某个会话关联的所有作品（连同文件）。
     *
     * [ImageWorkEntity] 本身不存 conversationId（生图页的作品不属于任何会话），
     * 所以通过 messages 表反查：找出该会话里所有 imageWorkId 非空的消息，
     * 再按 id 删作品。这样聊天内生成的图会随会话一起清掉，
     * 而生图页里独立生成、未被发进对话的图不受影响。
     *
     * ## 为什么要再查一次引用计数
     *
     * 「从这条分叉」会复制消息，但**图片文件不复制**——新分支的消息指向
     * 同一个 imageWorkId，否则每分叉一次就多几十 MB 磁盘。既然共享，
     * 删除父会话时若无脑删文件，分支里的图就变成「图片已删除」。
     * 所以只有在「除了这个会话之外再没有别的消息引用它」时才真正删。
     *
     * 注意调用顺序：本方法必须在 messages 落库删除**之前**调用
     * （AppViewModel 里就是这么排的），否则计数恒为 0，等于没判断。
     */
    suspend fun deleteWorksOfConversation(convId: String): Int {
        val workIds = runCatching {
            db.messageDao().listByConversation(convId)
                .mapNotNull { it.imageWorkId.takeIf { w -> w.isNotBlank() } }
                .filter { it != com.mindisle.app.data.db.MessageEntity.PAINTING_PLACEHOLDER }
                .toSet()
        }.getOrDefault(emptySet())

        var n = 0
        workIds.forEach { wid ->
            val stillUsed = runCatching {
                db.messageDao().countByImageWorkIdExcluding(wid, convId)
            }.getOrDefault(0)
            // 还有别的会话（分支）在用这张图，只解除本会话的引用，文件留着
            if (stillUsed > 0) return@forEach
            runCatching { deleteWork(wid) }.onSuccess { n++ }
        }
        return n
    }

    /**
     * 清理残留的「正在画…」占位消息。
     *
     * 生图要等约 30 秒，如果这期间 App 被杀，占位消息会永久留在库里，
     * 界面上一直转圈永不结束。启动时扫一遍删掉。
     */
    suspend fun purgeStalePaintingPlaceholders(): Int = runCatching {
        val stale = db.messageDao()
            .listByImageWorkId(com.mindisle.app.data.db.MessageEntity.PAINTING_PLACEHOLDER)
        stale.forEach { db.messageDao().delete(it.id) }
        stale.size
    }.getOrDefault(0)

    fun consumeFinished() {
        _finishedEvent.value = null
    }

    // ---------------------------------------------------------------- 执行

    private suspend fun runTask(taskId: String) {
        val task = db.imageTaskDao().observeAll().first()
            .firstOrNull { it.id == taskId } ?: return
        // 已被取消
        if (task.status == "done") return

        db.imageTaskDao().setStatus(taskId, "running", 8)

        val key = runCatching { secrets.decrypt(store.snapshot().settings.imageApiKeyEnc) }
            .getOrDefault("")
        if (key.isBlank()) {
            fail(taskId, "还没填生图 API Key，去「生成」页右上角 ⚙ 里填一下")
            return
        }
        val baseUrl = store.snapshot().settings.imageBaseUrl

        db.imageTaskDao().setStatus(taskId, "running", 25)

        val req = ImageGenRequest(
            prompt = task.prompt,
            kind = task.kind,
            size = task.requestSize,
            frameCount = task.frameCount,
            frameDurationMs = task.frameDurationMs,
            textToImage = task.textToImage,
        )

        val result = api.generate(baseUrl, key, req)

        result.onFailure { e ->
            fail(taskId, e.message ?: "生成失败")
        }.onSuccess { r ->
            db.imageTaskDao().setStatus(taskId, "running", 80)
            val saved = withContext(Dispatchers.IO) { saveFile(taskId, r.bytes, r.mimeType) }
            if (saved == null) {
                fail(taskId, "图片保存失败，请检查存储空间")
                return@onSuccess
            }

            val work = ImageWorkEntity(
                id = taskId,
                prompt = task.prompt,
                kind = task.kind,
                filePath = saved.absolutePath,
                width = r.width,
                height = r.height,
                sizeBytes = saved.length(),
                requestSize = task.requestSize,
                frameCount = task.frameCount,
                frameDurationMs = task.frameDurationMs,
                textToImage = task.textToImage,
                createdAt = System.currentTimeMillis(),
            )
            db.imageWorkDao().upsert(work)
            db.imageTaskDao().delete(taskId)
            pruneOverflow()

            _finishedEvent.value = FinishedEvent(
                workId = work.id,
                prompt = work.prompt,
                kind = work.kind,
            )
        }
    }

    private suspend fun fail(taskId: String, msg: String) {
        db.imageTaskDao().setStatus(taskId, "failed", 100, msg)
        _finishedEvent.value = FinishedEvent(
            workId = "",
            prompt = "",
            kind = "",
            error = msg,
        )
    }

    /** 写进 filesDir/generated/，扩展名按真实格式给 */
    private fun saveFile(taskId: String, bytes: ByteArray, mime: String): File? = runCatching {
        val dir = File(context.filesDir, "generated").apply { mkdirs() }
        val ext = when (mime) {
            "image/gif" -> "gif"
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            else -> "png"
        }
        val f = File(dir, "$taskId.$ext")
        f.writeBytes(bytes)
        f
    }.getOrNull()

    /** 超出保留上限时删掉最老的（连同文件） */
    private suspend fun pruneOverflow() {
        val extra = db.imageWorkDao().overflow(KEEP_WORKS)
        extra.forEach { w ->
            runCatching { File(w.filePath).delete() }
            db.imageWorkDao().delete(w.id)
        }
    }

    data class FinishedEvent(
        val workId: String,
        val prompt: String,
        val kind: String,
        val error: String = "",
    ) {
        val isError: Boolean get() = error.isNotBlank()
    }

    // ---------------------------------------------------------------- 工具调用用

    /**
     * 同步生成一张图（供聊天里的 AI 工具调用使用）。
     *
     * 与 [submit] 的区别：这是**阻塞式**的，生成完直接返回结果，
     * 因为 tool calling 需要拿到 tool_result 才能让模型继续说话。
     *
     * 返回 [ToolGenResult]：包含作品 id、原图路径、以及给 AI 看的压缩图 Base64。
     */
    suspend fun generateForTool(
        prompt: String,
        size: String = "4096x2304",
        onProgress: (String) -> Unit = {},
    ): Result<ToolGenResult> = withContext(Dispatchers.IO) {
        runCatching {
            val settings = store.snapshot().settings
            val key = runCatching { secrets.decrypt(settings.imageApiKeyEnc) }.getOrDefault("")
            if (key.isBlank()) {
                throw IllegalStateException("生图功能还没配置 API Key，请到「生成」页右上角设置")
            }

            // 1) 额度预检
            onProgress("检查额度…")
            val quota = usageApi.fetch(settings.imageBaseUrl, key).getOrElse { e ->
                throw IllegalStateException("额度查询失败：${e.message}")
            }
            if (!quota.valid) throw IllegalStateException("生图账号状态异常，无法生成")
            if (quota.remaining < ChatTools.COST_PER_IMAGE_USD) {
                throw IllegalStateException(
                    "额度不足：余额 ${"%.2f".format(quota.remaining)} ${quota.unit}，" +
                        "单次需要 ${"%.2f".format(ChatTools.COST_PER_IMAGE_USD)} ${quota.unit}"
                )
            }

            // 2) 生成
            onProgress("正在生成图片…")
            val req = ImageGenRequest(
                prompt = prompt,
                kind = ImageGenRequest.KIND_IMAGE,
                size = size,
            )
            val result = api.generate(settings.imageBaseUrl, key, req).getOrElse { e ->
                throw IllegalStateException(e.message ?: "生成失败")
            }

            // 3) 落盘原图 + 写库
            //
            // 这一段必须**不可取消**：OkHttp 的 execute() 是阻塞调用，
            // 不响应协程取消。用户中途退出聊天页时，协程被 cancel，
            // 但网络请求仍会跑完并把字节写到磁盘——如果此时 upsert 抛
            // CancellationException，就会留下一个「有文件、无记录」的孤儿图，
            // 永远不会被 pruneOverflow 清理，反复几次就是几十 MB 静默泄漏。
            //
            // NonCancellable 保证「写文件」与「写库」是一个原子单元：
            // 要么都成功，要么都失败，绝不会只留下半截。
            val workId = UUID.randomUUID().toString()
            val saved = withContext(NonCancellable) {
                val f = saveFile(workId, result.bytes, result.mimeType)
                    ?: return@withContext null
                val w = ImageWorkEntity(
                    id = workId,
                    prompt = prompt,
                    kind = ImageGenRequest.KIND_IMAGE,
                    filePath = f.absolutePath,
                    width = result.width,
                    height = result.height,
                    sizeBytes = f.length(),
                    requestSize = size,
                    textToImage = true,
                    createdAt = System.currentTimeMillis(),
                )
                // 写库失败就把刚写的文件删掉，不留孤儿
                val ok = runCatching { db.imageWorkDao().upsert(w) }.isSuccess
                if (!ok) {
                    runCatching { f.delete() }
                    null
                } else f
            } ?: throw IllegalStateException("图片保存失败，请检查存储空间")

            withContext(NonCancellable) { pruneOverflow() }

            ToolGenResult(
                workId = workId,
                filePath = saved.absolutePath,
                width = result.width,
                height = result.height,
            )
        }
    }

    /**
     * 生图工具的结果。
     *
     * 注意这里**不含压缩图 Base64**：早先版本会额外做一次 4K 解码 + 缩放 + WebP 编码
     * 产出一份给模型看的图，但调用方从未使用（上下文里只回传了文字），
     * 等于每次画图白耗 300–800ms 和几 MB 内存。已移除。
     */
    data class ToolGenResult(
        val workId: String,
        val filePath: String,
        val width: Int,
        val height: Int,
    )

    companion object {
        private const val MAX_CONCURRENT = 2
        /** 本地最多保留 200 张，再多删最老的 */
        private const val KEEP_WORKS = 200
    }
}
