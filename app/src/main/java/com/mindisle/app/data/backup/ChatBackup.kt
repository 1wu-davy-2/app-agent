package com.mindisle.app.data.backup

import android.content.Context
import com.mindisle.app.data.db.AppDatabase
import com.mindisle.app.data.db.MessageEntity
import com.mindisle.app.data.db.PendingBackupEntity
import com.mindisle.app.data.model.effectiveBackupAk
import com.mindisle.app.data.model.effectiveBackupBucket
import com.mindisle.app.data.model.effectiveBackupEndpoint
import com.mindisle.app.data.model.effectiveBackupRegion
import com.mindisle.app.data.prefs.StoreRepo
import com.mindisle.app.data.secure.SecretBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 聊天备份到阿里云 OSS 的编排层。
 *
 * ## 设计原则：备份是影子，不能有任何反馈通向主界面
 * 所有对外的 `enqueue*` 方法**永远不抛异常、永远不回调失败**。
 * 失败只做三件事：记本地日志、写待传表、更新设置页那个小圆点。
 * 聊天界面、气泡、输入框任何地方都不出现「备份失败」字样。
 *
 * ## 为什么用应用级 scope 而不是 viewModelScope
 * `viewModelScope` 会随聊天页销毁而取消。备份跑在里面的话，
 * 用户聊完立刻退出 → 最后几轮静默丢失，且用户毫无感知。
 * 这里用 [scope]，生命周期跟随进程。
 *
 * ## 为什么串行
 * `AppendObject` 要求 position 严格递增，并发写同一对象必然 409。
 * 单线程串行天然避免冲突，且备份是低频任务，串行不影响体验。
 */
class ChatBackup(
    private val context: Context,
    private val db: AppDatabase,
    private val store: StoreRepo,
    private val secrets: SecretBox,
) {
    private val dao = db.pendingBackupDao()
    private val msgDao = db.messageDao()
    private val convDao = db.conversationDao()
    private val imageWorkDao = db.imageWorkDao()

    /** 触发信号：有新任务时叫醒消费循环，不做忙轮询 */
    private val textSignal = Channel<Unit>(Channel.CONFLATED)
    private val blobSignal = Channel<Unit>(Channel.CONFLATED)

    /** 按会话串行，避免同一对象被两个协程同时追加 */
    private val convLocks = mutableMapOf<String, Mutex>()
    private val locksGuard = Mutex()

    /**
     * 回填闸门。
     *
     * 增量写入必须先过这道闸：如果回填还没跑完就允许增量先写，
     * 会先把 `chats/{convId}.jsonl` 创建出来，等回填执行时 HEAD 发现对象已存在
     * 就直接跳过——老消息就永久漏了，而且没有任何报错。
     *
     * 这里用 Mutex 而不是布尔标志：增量协程会**等待**回填完成再继续，
     * 而不是直接丢弃（丢弃就等于丢消息）。
     */
    private val backfillGate = Mutex()

    /** 回填是否正在跑（防重入，避免 start/syncNow 并发触发两次全量扫描） */
    private val backfillRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    private val _status = MutableStateFlow(BackupStatus())
    /** 设置页那个小圆点读这个 */
    val status: StateFlow<BackupStatus> = _status.asStateFlow()

    private var started = false

    // ---------------------------------------------------------------- 生命周期

    /** 启动两个队列的消费循环 + 补传上次没传完的。可重复调用，只生效一次。 */
    fun start() {
        if (started) return
        started = true
        scope.launch { textLoop() }
        scope.launch { blobLoop() }
        scope.launch { refreshStatus() }
        // 先回填历史，再补传增量。顺序反了虽然后面有闸门兜着，
        // 但先回填能让对象里的内容天然按时间有序，读起来更自然。
        safeLaunch { backfillIfNeeded() }
        // 补传：上次进程被杀时留下的记录
        textSignal.trySend(Unit)
        blobSignal.trySend(Unit)
    }

    // ---------------------------------------------------------------- 对外入口

    /**
     * 备份一条消息。**必须在消息落库之后调用**。
     *
     * 只做「写一条待传记录」，真正上传交给后台。这样调用方零阻塞、零异常。
     */
    fun enqueueMessage(msg: MessageEntity) {
        if (msg.failed) return          // 失败消息不入备份，避免脏数据
        val convId = msg.conversationId
        safeLaunch {
            val conv = convDao.byId(convId) ?: return@safeLaunch
            val ts = System.currentTimeMillis()

            val lines = StringBuilder()
            // 会话元信息：每次消息都带一条 meta，成本极低（几十字节），
            // 好处是即使之前某次 meta 丢了，后续也能自愈
            lines.append(
                BackupEvent.line(
                    BackupEvent.meta(
                        convId = convId,
                        title = conv.title,
                        roleName = conv.roleName,
                        roleEmoji = conv.roleEmoji,
                        modelLabel = conv.modelLabel,
                        createdAt = conv.createdAt,
                        ts = ts,
                    )
                )
            )
            lines.append(
                BackupEvent.line(
                    BackupEvent.msg(
                        convId = convId,
                        msgId = msg.id,
                        role = msg.role,
                        content = msg.content,
                        reasoning = msg.reasoning,
                        createdAt = msg.createdAt,
                        modelLabel = msg.modelLabel,
                        turnId = msg.turnId,
                        ts = ts,
                    )
                )
            )
            dao.insert(
                PendingBackupEntity(
                    id = UUID.randomUUID().toString(),
                    queue = PendingBackupEntity.QUEUE_TEXT,
                    convId = convId,
                    payload = lines.toString(),
                    createdAt = ts,
                )
            )

            // 图片附件单独入 blob 队列（用户关闭图片备份时跳过）
            if (msg.imageWorkId.isNotBlank() &&
                msg.imageWorkId != PLACEHOLDER_PAINTING &&
                !imagesDisabled()
            ) {
                enqueueWorkBlob(convId, msg.id, msg.imageWorkId, ts)
            }
            textSignal.trySend(Unit)
        }
    }

    /** 消息被编辑 */
    fun enqueueEdit(msgId: String, content: String, convId: String) {
        safeLaunch {
            dao.insert(
                PendingBackupEntity(
                    id = UUID.randomUUID().toString(),
                    queue = PendingBackupEntity.QUEUE_TEXT,
                    convId = convId,
                    payload = BackupEvent.line(
                        BackupEvent.edit(msgId, content, System.currentTimeMillis())
                    ),
                    createdAt = System.currentTimeMillis(),
                )
            )
            textSignal.trySend(Unit)
        }
    }

    /** 消息被删除 */
    fun enqueueDelete(msgId: String, convId: String) {
        safeLaunch {
            dao.insert(
                PendingBackupEntity(
                    id = UUID.randomUUID().toString(),
                    queue = PendingBackupEntity.QUEUE_TEXT,
                    convId = convId,
                    payload = BackupEvent.line(
                        BackupEvent.del(msgId, System.currentTimeMillis())
                    ),
                    createdAt = System.currentTimeMillis(),
                )
            )
            textSignal.trySend(Unit)
        }
    }

    /**
     * 会话被删除。
     * 注意：**不删 OSS 上的对象**，只写一条标记。
     * 用户的诉求是「不想丢内容」，删会话多半是手误，保留历史更有价值。
     */
    fun enqueueDeleteConversation(convId: String) {
        safeLaunch {
            dao.insert(
                PendingBackupEntity(
                    id = UUID.randomUUID().toString(),
                    queue = PendingBackupEntity.QUEUE_TEXT,
                    convId = convId,
                    payload = BackupEvent.line(
                        BackupEvent.delConv(convId, System.currentTimeMillis())
                    ),
                    createdAt = System.currentTimeMillis(),
                )
            )
            textSignal.trySend(Unit)
        }
    }

    /**
     * 生图页产出的图片（不绑定会话）。
     * 这类图没有会话归属，只上传二进制本体，事件里不留痕。
     */
    fun enqueueStandaloneImage(workId: String) {
        safeLaunch {
            enqueueWorkBlob(convId = "", msgId = "", workId = workId, ts = System.currentTimeMillis())
            blobSignal.trySend(Unit)
        }
    }

    /** 判断图片备份是否被关闭，关闭时 blob 队列直接不跑 */
    private suspend fun imagesDisabled(): Boolean {
        val s = runCatching { store.snapshot().settings }.getOrNull() ?: return false
        return !s.backupImages
    }

    // ---------------------------------------------------------------- 内部：入队 blob

    /**
     * 把一张图片的 blob 入队上传。
     *
     * 公开是因为一条消息可能带多张图（最多 4 张），
     * 而 [MessageEntity.imageWorkId] 只能记一个，
     * 所以 ChatViewModel 会把第 2 张及之后的图单独补进来。
     */
    suspend fun enqueueWorkBlob(convId: String, msgId: String, workId: String, ts: Long) {
        val work = imageWorkDao.byId(workId) ?: return
        val file = File(work.filePath)
        // 文件已被清理（pruneOverflow 或用户手动删）→ 只记一条没有 blob 的 att，
        // 保留「这里曾经有张图 + 提示词」，不传空引用
        if (!file.exists()) {
            if (convId.isNotBlank()) {
                dao.insert(
                    PendingBackupEntity(
                        id = UUID.randomUUID().toString(),
                        queue = PendingBackupEntity.QUEUE_TEXT,
                        convId = convId,
                        payload = BackupEvent.line(
                            BackupEvent.att(
                                convId = convId,
                                msgId = msgId,
                                kind = if (work.source == "user") "user" else "gen",
                                blob = "",
                                prompt = work.prompt,
                                width = work.width,
                                height = work.height,
                                mime = "",
                                sizeBytes = 0,
                                ts = ts,
                            )
                        ),
                        createdAt = ts,
                    )
                )
            }
            return
        }

        // 先算 sha，得到确定的对象 key；同一张图重复入队会自动去重
        val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() }.getOrNull() }
            ?: return
        val ext = file.extension.ifBlank { "bin" }
        val sha = BlobKey.shaOf(bytes)

        // 文本事件里记 att（含 sha 与提示词）
        if (convId.isNotBlank()) {
            dao.insert(
                PendingBackupEntity(
                    id = UUID.randomUUID().toString(),
                    queue = PendingBackupEntity.QUEUE_TEXT,
                    convId = convId,
                    payload = BackupEvent.line(
                        BackupEvent.att(
                            convId = convId,
                            msgId = msgId,
                            kind = if (work.source == "user") "user" else "gen",
                            blob = sha,
                            prompt = work.prompt,
                            width = work.width,
                            height = work.height,
                            mime = mimeOf(ext),
                            sizeBytes = bytes.size.toLong(),
                            ts = ts,
                        )
                    ),
                    createdAt = ts,
                )
            )
        }

        // 二进制本体进 blob 队列。payload 存文件路径，上传时才读，
        // 避免把几 MB 字节塞进 Room。
        dao.insert(
            PendingBackupEntity(
                id = "blob_$sha.$ext",
                queue = PendingBackupEntity.QUEUE_BLOB,
                convId = convId,
                payload = "${file.absolutePath}\u0000${sha}\u0000${ext}\u0000${mimeOf(ext)}",
                createdAt = ts,
            )
        )
        textSignal.trySend(Unit)
    }

    // ---------------------------------------------------------------- 消费循环：文本

    private suspend fun textLoop() {
        while (true) {
            textSignal.receive()
            drainText()
        }
    }

    private suspend fun drainText() {
        val cfg = buildConfig() ?: return
        val client = OssClient(cfg)
        val device = DeviceId.folder(context)

        while (true) {
            val batch = withContext(Dispatchers.IO) {
                dao.due(System.currentTimeMillis(), limit = 40)
                    .filter { it.queue == PendingBackupEntity.QUEUE_TEXT }
            }
            if (batch.isEmpty()) {
                refreshStatus()
                return
            }

            // 按会话分组：同一个 convId 的事件合并成一次追加，省请求也保证顺序
            batch.groupBy { it.convId }.forEach { (convId, items) ->
                appendGroup(client, cfg, device, convId, items)
            }
            refreshStatus()
        }
    }

    /**
     * 把同一会话的一批事件一次性追加。
     *
     * 关键：**position 以 OSS 返回的为准**，不信本地记录。
     * 「上次写成功但响应丢了」时本地水位偏小，用它必 409；
     * 先 HEAD 一次拿到真实大小，彻底避免。
     */
    private suspend fun appendGroup(
        client: OssClient,
        cfg: OssConfig,
        device: String,
        convId: String,
        items: List<PendingBackupEntity>,
    ) {
        // 用「标题_convId8」做文件夹，OSS 上可读
        val title = withContext(Dispatchers.IO) {
            runCatching { convDao.byId(convId)?.title }.getOrNull().orEmpty()
        }
        val key = objectKey(cfg, device, ConvFolder.chatPath(title, convId))
        val lock = lockFor(convId)

        // 先等回填跑完：否则增量会抢先创建对象，导致回填被 HEAD 判为「已备份」而跳过老消息
        backfillGate.withLock {
            // 空实现，只为排队等回填释放
        }

        lock.withLock {
            val head = client.head(key)
            val position = when (head) {
                is OssClient.Result.Ok -> {
                    if (head.value.exists && !head.value.appendable) {
                        // 对象存在但不是 Appendable（曾被 PUT 覆盖过）
                        // 只能放弃追加，标记后让用户手动处理
                        items.forEach {
                            dao.markAbandoned(
                                it.id,
                                "对象已存在且非 Appendable 类型，无法追加。请在 OSS 控制台删除 $key 后重试。"
                            )
                        }
                        return@withLock
                    }
                    head.value.size
                }
                is OssClient.Result.Fatal -> {
                    items.forEach { dao.markAbandoned(it.id, head.reason) }
                    return@withLock
                }
                is OssClient.Result.Retryable -> {
                    items.forEach { scheduleRetry(it, head.reason) }
                    return@withLock
                }
            }

            val payload = items.joinToString("") { it.payload }
            val bytes = payload.toByteArray(Charsets.UTF_8)

            when (val r = client.append(key, position, bytes)) {
                is OssClient.Result.Ok -> {
                    items.forEach { dao.markDone(it.id) }
                }
                is OssClient.Result.Fatal -> {
                    // 配置/权限问题，重试无意义
                    items.forEach { dao.markAbandoned(it.id, r.reason) }
                }
                is OssClient.Result.Retryable -> {
                    items.forEach { scheduleRetry(it, r.reason) }
                }
            }
        }
    }

    // ---------------------------------------------------------------- 消费循环：图片

    private suspend fun blobLoop() {
        while (true) {
            blobSignal.receive()
            drainBlob()
        }
    }

    private suspend fun drainBlob() {
        val cfg = buildConfig() ?: return
        if (imagesDisabled()) {
            refreshStatus()
            return
        }
        // 仅 WiFi 且当前不是 WiFi → 先不传，等网络变化由外部再次触发
        if (isBlobBlockedByNetwork()) {
            refreshStatus()
            return
        }
        val client = OssClient(cfg)
        val device = DeviceId.folder(context)

        while (true) {
            val batch = withContext(Dispatchers.IO) {
                dao.due(System.currentTimeMillis(), limit = 10)
                    .filter { it.queue == PendingBackupEntity.QUEUE_BLOB }
            }
            if (batch.isEmpty()) {
                refreshStatus()
                return
            }

            batch.forEach { item ->
                val parts = item.payload.split("\u0000")
                if (parts.size < 4) {
                    dao.markAbandoned(item.id, "blob 记录格式异常")
                    return@forEach
                }
                val (path, sha, ext, mime) = parts
                val file = File(path)
                if (!file.exists()) {
                    // 本地文件已删，跳过（事件里已记了没有 blob 的 att）
                    dao.markDone(item.id)
                    return@forEach
                }

                val bytes = withContext(Dispatchers.IO) {
                    runCatching { file.readBytes() }.getOrNull()
                } ?: run {
                    dao.markAbandoned(item.id, "读取本地文件失败")
                    return@forEach
                }

                // 已存在就跳过：内容寻址天然幂等，省一次 MB 级上传
                // 路径带会话归属：{标题}_{convId8}/images/sha.ext，
                // 用户打开 OSS 就能看到「这个会话的对话 + 它发过的图」在一起
                val convTitle = withContext(Dispatchers.IO) {
                    if (item.convId.isBlank()) "" else
                        runCatching { convDao.byId(item.convId)?.title }.getOrNull().orEmpty()
                }
                val key = objectKey(
                    cfg, device,
                    ConvFolder.imagePath(item.convId, convTitle, sha, ext),
                )
                val head = client.head(key)
                if (head is OssClient.Result.Ok && head.value.exists) {
                    dao.markDone(item.id)
                    return@forEach
                }

                when (val r = client.put(key, bytes, mime)) {
                    is OssClient.Result.Ok -> dao.markDone(item.id)
                    is OssClient.Result.Fatal -> dao.markAbandoned(item.id, r.reason)
                    is OssClient.Result.Retryable -> scheduleRetry(item, r.reason)
                }
            }
            refreshStatus()
        }
    }

    // ---------------------------------------------------------------- 网络判断

    private suspend fun isBlobBlockedByNetwork(): Boolean {
        val s = runCatching { store.snapshot().settings }.getOrNull() ?: return false
        if (!s.backupImagesWifiOnly) return false
        return !isOnWifi()
    }

    private fun isOnWifi(): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? android.net.ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
    }.getOrDefault(false)

    /** 网络恢复时由外部调用，唤醒图片队列 */
    fun onNetworkAvailable() {
        blobSignal.trySend(Unit)
        textSignal.trySend(Unit)
    }

    // ---------------------------------------------------------------- 退避与状态

    /** 指数退避：5s → 15s → 60s → 5min → 15min，最多 8 次后放弃 */
    private suspend fun scheduleRetry(item: PendingBackupEntity, reason: String) {
        val attempts = item.attempts + 1
        if (attempts >= MAX_ATTEMPTS) {
            dao.markAbandoned(item.id, reason)
            return
        }
        val delayMs = BACKOFF_MS.getOrElse(attempts - 1) { BACKOFF_MS.last() }
        dao.markRetry(
            id = item.id,
            attempts = attempts,
            nextAttemptAt = System.currentTimeMillis() + delayMs,
            error = reason.take(300),
        )
    }

    private suspend fun refreshStatus() {
        val pending = runCatching { dao.pendingCount() }.getOrDefault(0)
        val abandoned = runCatching { dao.abandoned(1).size }.getOrDefault(0)
        val s = runCatching { store.snapshot().settings }.getOrNull()
        val enabled = s?.backupEnabled == true && s.effectiveBackupBucket.isNotBlank()

        _status.value = BackupStatus(
            enabled = enabled,
            pendingCount = pending,
            hasAbandoned = abandoned > 0,
            lastError = s?.backupLastCheckError.orEmpty(),
            backfilling = backfillRunning.get() || (enabled && s?.backupBackfillDone == false),
        )
    }

    /** 供设置页手动重试放弃的任务 */
    suspend fun retryAbandoned(): Int = withContext(Dispatchers.IO) {
        val n = runCatching { dao.retryAbandoned() }.getOrDefault(0)
        textSignal.trySend(Unit)
        blobSignal.trySend(Unit)
        n
    }

    /** 测试连通性，返回是否成功与原因（设置页展示用） */
    suspend fun testConnection(): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cfg = buildConfig() ?: return@withContext false to "备份未开启或桶名为空"
        val client = OssClient(cfg)
        when (val r = client.ping()) {
            is OssClient.Result.Ok -> true to ""
            is OssClient.Result.Fatal -> false to r.reason
            is OssClient.Result.Retryable -> false to r.reason
        }
    }

    /** 立即补传一次（用户点「立即备份」） */
    fun syncNow() {
        textSignal.trySend(Unit)
        blobSignal.trySend(Unit)
        safeLaunch { backfillIfNeeded() }
    }

    /**
     * 进入 App 时调用的「扫描同步」。
     *
     * 与 [syncNow] 的区别：
     * - [syncNow] 只唤醒两个队列（传的是已经入队的记录）
     * - 这里额外扫一遍 image_works，把「因为实时入队失败/进程被杀
     *   而漏掉的图片」补上——HEAD 幂等，已传过的会直接跳过
     *
     * ## 为什么要节流
     * 每次切回前台都全量 HEAD 一遍图片，图多了会很耗流量和电。
     * 默认 30 分钟内只扫一次；用户手动点「立即备份」不受限制。
     *
     * @param force true 表示忽略节流（手动触发时用）
     */
    fun scanAndSync(force: Boolean = false) {
        textSignal.trySend(Unit)
        blobSignal.trySend(Unit)

        val now = System.currentTimeMillis()
        if (!force && now - lastScanAt.get() < SCAN_THROTTLE_MS) return
        lastScanAt.set(now)

        safeLaunch {
            // 先把上次没跑完的历史回填补上（已 done 的会立即返回）
            backfillIfNeeded()
            // 再扫一遍图片增量：回填 done 之后新增的图靠这里兜底
            runCatching { scanImagesOnly() }
            refreshStatus()
        }
    }

    /** 距上次扫描的时间戳，用于节流 */
    private val lastScanAt = java.util.concurrent.atomic.AtomicLong(0L)

    /**
     * 只扫图片，不做会话回填。
     *
     * 幂等：每张图先 HEAD，OSS 上已有同 sha 的对象就跳过。
     */
    private suspend fun scanImagesOnly() {
        val s = runCatching { store.snapshot().settings }.getOrNull() ?: return
        if (!s.backupEnabled) return
        if (!s.backupImages) return
        val cfg = buildConfig() ?: return
        val client = OssClient(cfg)
        val device = DeviceId.folder(context)
        backfillStandaloneImages(client, cfg, device)
    }

    // ---------------------------------------------------------------- 历史回填

    /**
     * 历史回填：把「装新版本之前就已经存在的会话」整体补传一遍。
     *
     * ## 为什么必须有这一步
     * 增量逻辑只在「新消息产生」时入队。老用户升级后，库里几十上百个历史会话
     * 永远不会被碰到——用户以为开了备份就安全了，实际上老数据一条都没上去。
     *
     * ## 幂等性怎么保证（关键）
     * 以 **OSS 上对象是否存在** 为唯一判据，而不是本地标记：
     * - 每个会话先 `HEAD chats/{convId}.jsonl`
     * - 已存在且 size > 0 → 说明备份过，跳过（增量会继续往里追加）
     * - 不存在 → 一次性把该会话全部消息拼成 JSONL，`position=0` 创建
     *
     * 这样即使回填到一半被杀、或者用户反复开关备份、或者重装 App，
     * 都不会产生重复内容，也不会漏。
     *
     * ## 为什么一个会话只发一次请求
     * 老会话可能有几百条消息（几十 KB 到几百 KB）。分多次追加会拉长窗口期，
     * 中途失败就会留下「半个会话」。一次性追加是原子的：要么整个会话上去，
     * 要么一条都没有，下次重来。AppendObject 单次上限 5GB，完全够用。
     *
     * ## 并发安全
     * 回填与增量写同一个对象，必须走同一个 [lockFor] 锁。
     * 否则可能回填刚 HEAD 完发现不存在，增量抢先创建了对象，
     * 回填再用 position=0 追加就会 409。
     */
    private suspend fun backfillIfNeeded() {
        // 防重入：start() 与 syncNow() 可能同时触发，两个协程都进闸门会重复回填
        if (!backfillRunning.compareAndSet(false, true)) return
        try {
            doBackfill()
        } finally {
            backfillRunning.set(false)
        }
    }

    private suspend fun doBackfill() {
        val s = runCatching { store.snapshot().settings }.getOrNull() ?: return
        if (!s.backupEnabled) return
        // 路径方案升级（1 → 2：改用「标题_convId8」文件夹）时，
        // 老对象的 key 全变了，但 backupBackfillDone 还是 true，
        // 不重置的话回填不会跑，新文件夹里只有增量、历史全缺。
        //
        // 注意不要写成递归调用自己：万一 saveSettings 一直失败，
        // 会无限递归直到栈溢出。这里用局部标记直接往下走。
        var alreadyBackfilled = s.backupBackfillDone
        if (s.backupPathScheme < CURRENT_PATH_SCHEME) {
            runCatching {
                store.saveSettings(
                    s.copy(
                        backupBackfillDone = false,
                        backupPathScheme = CURRENT_PATH_SCHEME,
                    )
                )
            }
            // 不管存没存成功，本次都按「需要回填」处理，避免卡死
            alreadyBackfilled = false
        }
        if (alreadyBackfilled) return
        val cfg = buildConfig() ?: return

        val client = OssClient(cfg)
        val device = DeviceId.folder(context)

        // 全程独占闸门：回填期间所有增量写入都在 appendGroup 里排队等待。
        // 回填通常几秒到几十秒（取决于会话数与图片数），用户完全无感。
        backfillGate.withLock {
            // 按创建时间升序：先补最老的会话，符合「先救老数据」的直觉
            val convs = withContext(Dispatchers.IO) {
                runCatching { convDao.allOnce() }.getOrDefault(emptyList())
            }
            if (convs.isEmpty()) {
                markBackfillDone()
                return@withLock
            }

            var allOk = true
            var index = 0
            for (conv in convs) {
                val ok = backfillOne(client, cfg, device, conv.id, conv.title)
                if (!ok) allOk = false
                index++
                // 每 10 个会话让出一次：老用户可能有上百个会话，
                // 连续发几百个请求容易被系统当作异常流量，也让 UI 线程饿死
                if (index % 10 == 0) kotlinx.coroutines.delay(200)
            }

            // 图片也补一遍（生图页的独立作品不绑定会话，单独处理）
            if (!backfillStandaloneImages(client, cfg, device)) allOk = false

            if (allOk) markBackfillDone()
        }
        refreshStatus()
    }

    /** 回填单个会话；返回 false 表示失败（下次启动会重试） */
    private suspend fun backfillOne(
        client: OssClient,
        cfg: OssConfig,
        device: String,
        convId: String,
        convTitle: String = "",
    ): Boolean {
        val key = objectKey(cfg, device, ConvFolder.chatPath(convTitle, convId))
        val lock = lockFor(convId)

        return lock.withLock {
            // 已存在就跳过：说明之前备份过（可能是上一轮回填成功，或增量已创建）
            val head: OssClient.Result<OssClient.HeadInfo> = client.head(key)
            when (head) {
                is OssClient.Result.Fatal -> return@withLock false
                is OssClient.Result.Retryable -> return@withLock false
                is OssClient.Result.Ok -> {
                    if (head.value.exists && head.value.size > 0) return@withLock true
                }
            }

            val conv = withContext(Dispatchers.IO) {
                runCatching { convDao.byId(convId) }.getOrNull()
            } ?: return@withLock true     // 会话已被删，无需回填

            val msgs = withContext(Dispatchers.IO) {
                runCatching { msgDao.listByConversation(convId) }.getOrDefault(emptyList())
            }

            val ts = System.currentTimeMillis()
            val sb = StringBuilder()
            sb.append(
                BackupEvent.line(
                    BackupEvent.meta(
                        convId = conv.id,
                        title = conv.title,
                        roleName = conv.roleName,
                        roleEmoji = conv.roleEmoji,
                        modelLabel = conv.modelLabel,
                        createdAt = conv.createdAt,
                        ts = ts,
                    )
                )
            )

            msgs.forEach { m ->
                if (m.failed) return@forEach
                sb.append(
                    BackupEvent.line(
                        BackupEvent.msg(
                            convId = conv.id,
                            msgId = m.id,
                            role = m.role,
                            content = m.content,
                            reasoning = m.reasoning,
                            createdAt = m.createdAt,
                            modelLabel = m.modelLabel,
                            turnId = m.turnId,
                            ts = ts,
                        )
                    )
                )
                // 图片消息：事件里记 att，并把文件塞进 blob 队列
                if (m.imageWorkId.isNotBlank() &&
                    m.imageWorkId != PLACEHOLDER_PAINTING
                ) {
                    runCatching { enqueueWorkBlob(conv.id, m.id, m.imageWorkId, ts) }
                }
            }

            val bytes = sb.toString().toByteArray(Charsets.UTF_8)
            when (val r = client.append(key, 0L, bytes)) {
                is OssClient.Result.Ok -> true
                else -> false    // 失败就整个会话下次重来，不写半截
            }
        }
    }

    /**
     * 回填生图页里那些「不属于任何会话」的作品。
     * 它们没有对话上下文，只上传二进制本体，不产生事件。
     */
    private suspend fun backfillStandaloneImages(
        client: OssClient,
        cfg: OssConfig,
        device: String,
    ): Boolean {
        val s = runCatching { store.snapshot().settings }.getOrNull() ?: return true
        if (!s.backupImages) return true

        val works = withContext(Dispatchers.IO) {
            runCatching { imageWorkDao.all() }.getOrDefault(emptyList())
        }

        var allOk = true
        works.forEach { w ->
            val file = File(w.filePath)
            if (!file.exists()) return@forEach
            val bytes = withContext(Dispatchers.IO) {
                runCatching { file.readBytes() }.getOrNull()
            } ?: return@forEach
            val ext = file.extension.ifBlank { "bin" }
            val sha = BlobKey.shaOf(bytes)
            // 有会话归属的图放进该会话文件夹，生图页作品放全局 images/
            val convTitle = withContext(Dispatchers.IO) {
                if (w.convId.isBlank()) "" else
                    runCatching { convDao.byId(w.convId)?.title }.getOrNull().orEmpty()
            }
            val key = objectKey(
                cfg, device,
                ConvFolder.imagePath(w.convId, convTitle, sha, ext),
            )

            // 已存在就跳过，省一次 MB 级上传
            val h = client.head(key)
            if (h is OssClient.Result.Ok && h.value.exists) return@forEach

            when (client.put(key, bytes, mimeOf(ext))) {
                is OssClient.Result.Ok -> Unit
                else -> allOk = false
            }
        }
        return allOk
    }

    private suspend fun markBackfillDone() {
        runCatching {
            val cur = store.snapshot().settings
            if (!cur.backupBackfillDone) {
                store.saveSettings(cur.copy(backupBackfillDone = true))
            }
        }
    }

    /** 用户手动触发「重新全量回填」（比如换桶之后） */
    fun restartBackfill() {
        safeLaunch {
            runCatching {
                val cur = store.snapshot().settings
                store.saveSettings(cur.copy(backupBackfillDone = false))
            }
            backfillIfNeeded()
        }
    }

    // ---------------------------------------------------------------- 工具

    private suspend fun buildConfig(): OssConfig? {
        val s = runCatching { store.snapshot().settings }.getOrNull() ?: return null
        if (!s.backupEnabled) return null

        // 每一字段都做「设置页的值 → 内置值」的回落。
        // 为什么不能只靠 AppSettings 的默认值：DataStore 里一旦存过空串，
        // 反序列化就不会再取默认值，内置凭证永远用不上。
        val bucket = s.effectiveBackupBucket
        if (bucket.isBlank()) return null

        val ak = s.effectiveBackupAk
        if (ak.isBlank()) return null

        // SK：优先用设置页填的（加密存 DataStore），
        // 没填过就用构建期内置的——但内置值是密文，需要运行时解密，
        // 不再是以前那种直接读 BuildConfig 明文的做法。
        val sk = runCatching { secrets.decrypt(s.backupSkEnc) }.getOrDefault("")
            .ifBlank {
                runCatching {
                    com.mindisle.app.data.secure.BuiltInSecrets.accessKeySecret
                }.getOrDefault("")
            }
        if (sk.isBlank()) return null

        return OssConfig(
            bucket = bucket.trim(),
            region = s.effectiveBackupRegion.trim(),
            endpoint = s.effectiveBackupEndpoint.trim(),
            ak = ak.trim(),
            sk = sk,
            prefix = s.backupPrefix.trim().ifBlank { "backup" },
        )
    }

    private suspend fun lockFor(convId: String): Mutex = locksGuard.withLock {
        convLocks.getOrPut(convId) { Mutex() }
    }

    /**
     * 拼完整对象 key：`{prefix}/{device}/{相对路径}`
     *
     * 三层隔离：prefix 区分用途、device 区分手机、相对路径区分会话/内容。
     * 任何一层都不会跨设备覆盖，两台手机永远不会写同一个 key。
     */
    private fun objectKey(cfg: OssConfig, device: String, relative: String): String {
        val p = cfg.prefix.trim().trim('/').ifBlank { "backup" }
        return "$p/$device/$relative"
    }

    private fun mimeOf(ext: String): String = when (ext.lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> "application/octet-stream"
    }

    /**
     * 唯一允许的异常处理方式：吞掉并记日志。
     * 绝不上抛、绝不 toast、绝不回调 UI。
     */
    private fun safeLaunch(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e    // 协程取消必须透传，否则会破坏结构化并发
            } catch (e: Throwable) {
                BackupLog.w("enqueue", e)
            }
        }
    }

    data class BackupStatus(
        val enabled: Boolean = false,
        val pendingCount: Int = 0,
        val hasAbandoned: Boolean = false,
        val lastError: String = "",
        /** 是否正在补传历史数据 */
        val backfilling: Boolean = false,
    ) {
        /** 设置页小圆点颜色：灰/绿/黄/红 */
        val level: Level
            get() = when {
                !enabled -> Level.OFF
                hasAbandoned || lastError.isNotBlank() -> Level.ERROR
                backfilling -> Level.PENDING
                pendingCount > 0 -> Level.PENDING
                else -> Level.OK
            }

        enum class Level { OFF, OK, PENDING, ERROR }
    }

    companion object {
        /** 待传记录里「正在画」占位符，不能当成真实作品去传 */
        private val PLACEHOLDER_PAINTING =
            com.mindisle.app.data.db.MessageEntity.PAINTING_PLACEHOLDER

        private const val MAX_ATTEMPTS = 8

        /**
         * 进 App 自动扫描的节流窗口。
         *
         * 30 分钟内只扫一次图片：每次切前台都 HEAD 一遍所有图太耗流量。
         * 新产生的图走实时入队（enqueueWorkBlob），不依赖这个扫描。
         */
        private const val SCAN_THROTTLE_MS = 30L * 60L * 1000L

        /**
         * 当前的对象路径方案版本。
         *
         * 1 = `chats/{convId}.jsonl` + `blobs/xx/sha.ext`（老）
         * 2 = `{标题}_{convId8}/chat.jsonl` + `{标题}_{convId8}/images/sha.ext`
         *
         * 改动路径时必须 +1，否则老用户升级后回填不会重跑，历史数据在 OSS 上「消失」。
         */
        private const val CURRENT_PATH_SCHEME = 2

        /** 第 n 次失败后的等待：5s, 15s, 60s, 5min, 15min, 30min, 1h */
        private val BACKOFF_MS = longArrayOf(
            5_000, 15_000, 60_000, 300_000, 900_000, 1_800_000, 3_600_000
        )

        /**
         * 应用级 scope：跟随进程而非页面。
         * SupervisorJob 保证一个任务炸了不影响其他；
         * 单线程保证同一会话的事件严格有序（AppendObject 要求）。
         */
        private val scope = CoroutineScope(
            SupervisorJob() + Dispatchers.IO.limitedParallelism(1)
        )
    }
}

/** 极简日志：只写 logcat，绝不弹窗。用于排查「为什么没备份上」 */
internal object BackupLog {
    private const val TAG = "MindIsleBackup"
    fun w(where: String, e: Throwable) {
        runCatching {
            android.util.Log.w(TAG, "[$where] ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    fun i(where: String, msg: String) {
        runCatching { android.util.Log.i(TAG, "[$where] $msg") }
    }
}
