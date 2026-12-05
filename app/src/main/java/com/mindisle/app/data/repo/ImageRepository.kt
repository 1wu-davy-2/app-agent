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

    suspend fun clearFinishedTasks() = db.imageTaskDao().clearFinished()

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

            // 3) 落盘原图
            val workId = UUID.randomUUID().toString()
            val file = saveFile(workId, result.bytes, result.mimeType)
                ?: throw IllegalStateException("图片保存失败，请检查存储空间")

            val work = ImageWorkEntity(
                id = workId,
                prompt = prompt,
                kind = ImageGenRequest.KIND_IMAGE,
                filePath = file.absolutePath,
                width = result.width,
                height = result.height,
                sizeBytes = file.length(),
                requestSize = size,
                textToImage = true,
                createdAt = System.currentTimeMillis(),
            )
            db.imageWorkDao().upsert(work)
            pruneOverflow()

            // 4) 产出给 AI 看的压缩图（长边 1024 / WebP，约 100–150KB）
            onProgress("准备回传给模型…")
            val compact = compressForModel(file)

            ToolGenResult(
                workId = workId,
                filePath = file.absolutePath,
                width = result.width,
                height = result.height,
                compactBase64 = compact?.base64.orEmpty(),
                compactMime = compact?.mimeType ?: "image/webp",
            )
        }
    }

    data class ToolGenResult(
        val workId: String,
        val filePath: String,
        val width: Int,
        val height: Int,
        /** 给模型看的压缩图（Base64，不含 data: 前缀） */
        val compactBase64: String,
        val compactMime: String,
    )

    /**
     * 把原图压成适合上传给模型的尺寸：长边 1024、WebP q80。
     * 4K 原图（约 4MB）压完通常只剩 100–150KB，肉眼几乎无差别。
     */
    private fun compressForModel(file: File): CompactImage? = runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0) return@runCatching null

        var sample = 1
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        while (longEdge / (sample * 2) >= 1024) sample *= 2

        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val src = android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
            ?: return@runCatching null

        // 精确缩到长边 1024
        val le = maxOf(src.width, src.height)
        val scaled = if (le > 1024) {
            val r = 1024f / le
            android.graphics.Bitmap.createScaledBitmap(
                src,
                (src.width * r).toInt().coerceAtLeast(1),
                (src.height * r).toInt().coerceAtLeast(1),
                true,
            )
        } else src

        val bos = java.io.ByteArrayOutputStream()
        val ok = scaled.compress(android.graphics.Bitmap.CompressFormat.WEBP, 80, bos)
        // 压缩完已转成字节数组，bitmap 不再需要；交给 GC 回收即可。
        // 不手动 recycle：万一这张 bitmap 被别处引用（如 UI 复用），会闪退。
        if (!ok) return@runCatching null

        CompactImage(
            base64 = android.util.Base64.encodeToString(bos.toByteArray(), android.util.Base64.NO_WRAP),
            mimeType = "image/webp",
        )
    }.getOrNull()

    private data class CompactImage(val base64: String, val mimeType: String)

    companion object {
        private const val MAX_CONCURRENT = 2
        /** 本地最多保留 200 张，再多删最老的 */
        private const val KEEP_WORKS = 200
    }
}
