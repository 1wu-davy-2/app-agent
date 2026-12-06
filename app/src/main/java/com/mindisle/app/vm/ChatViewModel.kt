package com.mindisle.app.vm

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindisle.app.data.db.MessageEntity
import com.mindisle.app.data.model.ChatTurn
import com.mindisle.app.data.model.ImagePart
import com.mindisle.app.data.model.Role
import com.mindisle.app.data.model.Skill
import com.mindisle.app.data.model.StreamEvent
import com.mindisle.app.data.repo.ChatRepository
import com.mindisle.app.util.ChatImporter
import com.mindisle.app.util.Tokens
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

class ChatViewModel(
    private val repo: ChatRepository,
    private val convId: String,
    /** 生图仓库：聊天里的生图工具复用同一套生成与落盘逻辑 */
    private val imageRepo: com.mindisle.app.data.repo.ImageRepository? = null,
    /** 当前模型是否可注入生图工具（需支持多模态 + 已配置生图 Key） */
    private val imageToolAvailable: Boolean = false,
    /**
     * 记忆仓库。模型调 remember_fact 时写这里。
     * 可为 null（比如单元测试或未注入），调用点都用 `?.` 保护。
     */
    private val memoryRepo: com.mindisle.app.data.repo.MemoryRepository? = null,
    /**
     * OSS 备份编排器。可为 null（未配置/未开启备份），
     * 所有调用点都用 `?.` 安全调用，备份失败绝不影响主流程。
     */
    private val backup: com.mindisle.app.data.backup.ChatBackup? = null,
) : ViewModel() {

    private val _messages = MutableStateFlow<List<MessageEntity>>(emptyList())
    val messages: StateFlow<List<MessageEntity>> = _messages.asStateFlow()

    private val _streamingId = MutableStateFlow<String?>(null)
    val streamingId: StateFlow<String?> = _streamingId.asStateFlow()

    private val _streaming = MutableStateFlow(false)
    val streaming: StateFlow<Boolean> = _streaming.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _usage = MutableStateFlow(0)
    val usage: StateFlow<Int> = _usage.asStateFlow()

    private var job: Job? = null

    /** 本地尚未落库的流式消息（占位/增量），优先级高于数据库 */
    private var localStreaming: MessageEntity? = null

    companion object {
        /** imageWorkId 取这个值时，气泡渲染成「正在画…」占位卡。定义在实体上，多层共用。 */
        const val PAINTING_PLACEHOLDER = MessageEntity.PAINTING_PLACEHOLDER

        /**
         * 已确认不支持 tools 的「baseUrl|model」组合。
         * 进程级缓存：一旦某模型被网关拒绝过，后续对话直接不注入工具，
         * 避免每次都要试 4 轮降级（每轮都是一次完整请求，很慢）。
         */
        private val toolUnsupportedModels = java.util.Collections.synchronizedSet(
            mutableSetOf<String>()
        )
    }

    /** 本轮流式开始时刻（elapsedRealtime），用于统计 AI 回复耗时 */
    private var streamStartedAt: Long = 0L

    /** 从本轮开始到现在的耗时；未开始过则返回 0 */
    private fun elapsedSinceStart(): Long =
        if (streamStartedAt > 0L) SystemClock.elapsedRealtime() - streamStartedAt else 0L

    init {
        viewModelScope.launch {
            repo.messages(convId).collect { dbList ->
                publish(dbList)
                _usage.value = dbList.sumOf { Tokens.estimate(it.content) }
            }
        }
    }

    /**
     * 统一发布：数据库列表 + 本地流式消息，按 id 去重并按时间排序。
     * 必须保证 id 唯一，否则 LazyColumn 的 key 会冲突直接崩溃。
     */
    private fun publish(dbList: List<MessageEntity>) {
        val local = localStreaming
        val merged = if (local != null && dbList.none { it.id == local.id }) {
            dbList + local
        } else {
            dbList
        }
        _messages.value = merged
            .distinctBy { it.id }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
    }

    /** 仅更新本地流式消息，不写库 */
    private fun updateLocal(msg: MessageEntity) {
        localStreaming = msg
        val cur = _messages.value
        val base = if (cur.none { it.id == msg.id }) cur + msg else cur.map { if (it.id == msg.id) msg else it }
        _messages.value = base.distinctBy { it.id }.sortedWith(compareBy({ it.createdAt }, { it.id }))
    }

    fun send(
        text: String,
        role: Role?,
        skills: List<Skill>,
        streaming: Boolean,
        onTitleMayChange: () -> Unit,
        sourceLabel: String = "",
        images: List<ImagePart> = emptyList(),
    ) {
        if (text.isBlank() || _streaming.value) return
        viewModelScope.launch {
            val conv = repo.conversationOnce(convId) ?: return@launch
            val now = System.currentTimeMillis()

            // 把用户从相册选的图落盘成 ImageWork，才能进入 OSS 备份链路。
            // 之前只把缩略图塞进 messages.imageThumbs，原图不落盘，
            // 备份完全覆盖不到，换机就丢了。
            // 一条消息最多 4 张图，但 MessageEntity.imageWorkId 只有一个字段，
            // 所以：全部落盘并逐个入备份队列，imageWorkId 只记第一张供气泡显示。
            val savedWorkIds = if (images.isNotEmpty() && imageRepo != null) {
                images.mapNotNull { part ->
                    runCatching {
                        val bytes = android.util.Base64.decode(part.base64, android.util.Base64.DEFAULT)
                        imageRepo.saveUserImage(bytes, part.mimeType, convId = convId)
                    }.getOrNull()?.id
                }
            } else {
                emptyList()
            }

            val userMsg = MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = convId,
                role = "user",
                content = text.trim(),
                createdAt = now,
                sourceLabel = sourceLabel,
                // 缩略图随消息落库，气泡才能回显「这条消息带了图」
                imageThumbs = images.mapNotNull { it.thumbBase64.ifBlank { null } }
                    .joinToString("\n"),
                // 刻意不设置 imageWorkId：那是「AI 生图结果」的字段，
                // 设了气泡会从缩略图 chip 变成大图卡片，属于 UI 变更。
                // 这里只做备份，不改现有展示。
            )
            // 只写库，UI 由 DB Flow 驱动，避免同一条消息被追加两次
            repo.addMessage(userMsg)
            onTitleMayChange()
            // 用户消息立刻备份：即使随后 AI 请求失败，用户说的话也不会丢
            runCatching { backup?.enqueueMessage(userMsg) }
            // 聊天里上传的图原本完全不备份（原图不落盘）。
            // 现在已落盘成 ImageWork，这里逐张补入 blob 队列。
            savedWorkIds.forEach { wid ->
                runCatching { backup?.enqueueWorkBlob(convId, userMsg.id, wid, now) }
            }

            val assistantId = UUID.randomUUID().toString()
            val placeholder = MessageEntity(
                id = assistantId,
                conversationId = convId,
                role = "assistant",
                content = "",
                createdAt = now + 1,
                modelLabel = conv.modelLabel,
            )
            startStream(
                assistantId = assistantId,
                placeholder = placeholder,
                role = role,
                skills = skills,
                createdAt = placeholder.createdAt,
                images = images,
            )
        }
    }

    fun regenerate(
        assistantMsgId: String,
        role: Role?,
        skills: List<Skill>,
        streaming: Boolean,
    ) {
        if (_streaming.value) return
        viewModelScope.launch {
            val target = _messages.value.firstOrNull { it.id == assistantMsgId } ?: return@launch
            repo.deleteMessagesAfter(convId, target.createdAt - 1)
            val conv = repo.conversationOnce(convId) ?: return@launch
            startStream(
                assistantId = assistantMsgId,
                placeholder = target.copy(content = "", reasoning = "", failed = false, errorMessage = ""),
                role = role,
                skills = skills,
                createdAt = target.createdAt,
            )
        }
    }

    private fun startStream(
        assistantId: String,
        placeholder: MessageEntity,
        role: Role?,
        skills: List<Skill>,
        createdAt: Long,
        images: List<ImagePart> = emptyList(),
    ) {
        job?.cancel()
        // 用 elapsedRealtime 计时，抗系统时间跳变
        streamStartedAt = SystemClock.elapsedRealtime()
        _streamingId.value = assistantId
        _streaming.value = true
        _error.value = null
        updateLocal(placeholder)

        job = viewModelScope.launch {
            val conv = repo.conversationOnce(convId) ?: run {
                finishStream(assistantId, placeholder, false, "会话不存在", durationMs = elapsedSinceStart())
                return@launch
            }

            val history = repo.messages(convId).first().filter { it.id != assistantId }
            val req = repo.buildRequest(
                conv = conv,
                history = history,
                role = role,
                skills = skills,
                images = images,
                enableImageTool = imageToolAvailable && imageRepo != null,
            ).getOrElse { e ->
                val msg = e.message ?: "请求构建失败"
                finishStream(
                    assistantId,
                    placeholder.copy(failed = true, errorMessage = msg),
                    true,
                    msg,
                    durationMs = elapsedSinceStart(),
                )
                return@launch
            }

            val sb = StringBuilder()
            val rb = StringBuilder()
            var promptTok = 0
            var compTok = 0
            var failed = false
            var failMsg = ""
            var lastFlush = 0L
            // 本轮累积到的工具调用
            var pendingTools: List<com.mindisle.app.data.remote.ChatTools.ToolCall> = emptyList()

            // ------------------------------------------------ 工具格式降级重试
            // 不同网关对 tools 结构兼容性不同，逐级降级：完整 → 去 stream_options
            // → 去 tool_choice → Anthropic 结构。全都不行就彻底放弃工具，
            // 并把「这个模型不支持工具」记到内存，下次直接不注入，省掉 4 次重试。
            val modelKey = "${req.baseUrl}|${req.model}"
            var format = req.toolFormat
            // 记住起始档：fallback 只在「起点没关思考」时才有意义，
            // 且只允许用一次（它回到 FULL，而 FULL.next() 又指向 THINKING_AUTO，
            // 不加守卫会在两条链之间来回跑）。
            val startFormat = req.toolFormat
            var usedFallback = false
            var attempt = if (modelKey in toolUnsupportedModels) {
                // 已知不支持 tools：两个工具都不声明，省得再白试
                req.copy(enableImageTool = false, enableMemoryTool = false)
            } else req
            var gaveUpTools = false
            while (true) {
                sb.clear(); rb.clear()
                pendingTools = emptyList()
                failed = false
                failMsg = ""
                promptTok = 0; compTok = 0

                var toolFormatRejected = false
                repo.stream(attempt).collect { ev ->
                    when (ev) {
                        is StreamEvent.Delta -> {
                            sb.append(ev.text)
                            val t = System.currentTimeMillis()
                            if (t - lastFlush > 40) {
                                lastFlush = t
                                updateLocal(
                                    placeholder.copy(
                                        content = sb.toString(),
                                        reasoning = rb.toString(),
                                    )
                                )
                            }
                        }
                        is StreamEvent.Reasoning -> rb.append(ev.text)
                        is StreamEvent.Usage -> {
                            promptTok = ev.promptTokens
                            compTok = ev.completionTokens
                        }
                        is StreamEvent.Completed -> Unit
                        is StreamEvent.Failed -> {
                            failed = true
                            failMsg = ev.message
                            // 判断是不是 tools 格式被拒
                            if (attempt.anyToolEnabled &&
                                com.mindisle.app.data.remote.ChatTools.isToolFormatError(ev.message)
                            ) {
                                toolFormatRejected = true
                            }
                        }
                        is StreamEvent.ToolCalls -> pendingTools = ev.calls
                    }
                }

                val next = if (toolFormatRejected) {
                    // 先按常规链降级；链走完了还有一次「关掉思考」的兜底。
                    // 记忆工具默认从 THINKING_AUTO 起步（保住思考模式），
                    // 那条链里没有任何一档会关思考，而有些网关恰恰是
                    // 「带 tools + 开思考」就 400。这时靠 fallback() 再试一次，
                    // 避免直接把记忆功能判死。
                    //
                    // usedFallback 之后一律终止：兜底档就是最后一次尝试，
                    // 再往下走会从 FULL 绕回 THINKING_AUTO，把整条链重跑一遍。
                    when {
                        usedFallback -> null
                        else -> format.next() ?: format.fallback(startFormat)?.also { usedFallback = true }
                    }
                } else null
                if (next != null) {
                    // 还有更保守的档位可试
                    format = next
                    attempt = attempt.copy(toolFormat = next)
                    updateLocal(placeholder.copy(content = "", reasoning = ""))
                    continue
                }

                // 档位用尽仍被拒 → 彻底放弃工具，让对话本身能继续。
                // 同时记住这个模型不支持工具，下次不再白试 4 轮。
                if (toolFormatRejected && failed) {
                    gaveUpTools = true
                    toolUnsupportedModels.add(modelKey)
                    attempt = attempt.copy(enableImageTool = false, enableMemoryTool = false)
                    sb.clear(); rb.clear(); failed = false; failMsg = ""
                    repo.stream(attempt).collect { ev ->
                        when (ev) {
                            is StreamEvent.Delta -> sb.append(ev.text)
                            is StreamEvent.Reasoning -> rb.append(ev.text)
                            is StreamEvent.Usage -> {
                                promptTok = ev.promptTokens
                                compTok = ev.completionTokens
                            }
                            is StreamEvent.Completed -> Unit
                            is StreamEvent.Failed -> { failed = true; failMsg = ev.message }
                            is StreamEvent.ToolCalls -> Unit
                        }
                    }
                    updateLocal(placeholder.copy(content = sb.toString(), reasoning = rb.toString()))
                }
                break
            }

            // 工具被网关拒绝：说明这次没能画图，但对话本身继续
            if (gaveUpTools) {
                // 只有声明了生图工具才提「画图」——纯记忆模式下说这句会让用户莫名其妙
                appendToolNotice(
                    if (req.enableImageTool) {
                        "这次没能画图：当前中转不接受工具调用格式（模型本身是支持的，是中转网关的兼容问题）。" +
                            "可以在「生成」页手动生成。"
                    } else {
                        "当前中转不接受工具调用格式，这一轮没能自动记录记忆。" +
                            "记忆功能本身不受影响，可以在设置里手动添加。"
                    }
                )
            }

            if (sb.isNotEmpty() || rb.isNotEmpty()) {
                updateLocal(placeholder.copy(content = sb.toString(), reasoning = rb.toString()))
            }

            // ---------------------------------------------------- 记忆工具
            // 放在生图之前：记忆是同步轻量写入，且必须在本轮结束前完成。
            // 关键区别（和生图工具比）：
            // 1. 不插占位气泡、不追加任何消息——用户不该看到「AI 偷偷记了东西」；
            // 2. 不触发第二轮请求——它不产生需要模型回应的结果。
            //    如果像生图那样回填 tool_result 再请求一次，等于每记一条记忆
            //    都多花一次 API 费用，且模型可能借此再说一段废话。
            var memoryToolCalled = false
            if (!failed && pendingTools.isNotEmpty()) {
                pendingTools
                    .filter { it.name == com.mindisle.app.data.remote.ChatTools.TOOL_REMEMBER_FACT }
                    .forEach { call ->
                        memoryToolCalled = true
                        val content = call.memoryContent()
                        if (content != null) {
                            // 静默写入，失败也不打扰用户——记不住事不该是错误提示
                            runCatching {
                                memoryRepo?.remember(
                                    category = call.memoryCategory(),
                                    content = content,
                                    sourceConvId = convId,
                                    auto = true,
                                )
                            }
                        }
                    }
            }

            // ---------------------------------------------------- 工具执行
            // 方案 A：AI 说完这一轮，图片作为独立消息追加在后面。
            // 只处理生图工具，且一轮最多一次。
            val imageCall = pendingTools.firstOrNull {
                it.name == com.mindisle.app.data.remote.ChatTools.TOOL_GENERATE_IMAGE
            }
            val imagePrompt = imageCall?.prompt()

            if (!failed && imageCall != null) {
                val gen = imageRepo
                // 工具结果文本：会作为 tool_result 回填给模型，让它接着说话
                var toolResultText: String? = null

                if (imagePrompt == null) {
                    toolResultText = "工具参数解析失败，本次没有生成图片。"
                } else if (!imageToolAvailable || gen == null) {
                    toolResultText = "生图能力当前不可用（模型未开启多模态或未配置 Key）。"
                } else {
                    // 1) 立刻插入「正在画…」占位消息
                    val paintId = UUID.randomUUID().toString()
                    val paintAt = placeholder.createdAt + 1
                    repo.addMessage(
                        MessageEntity(
                            id = paintId,
                            conversationId = convId,
                            role = "assistant",
                            content = "",
                            createdAt = paintAt,
                            modelLabel = conv.modelLabel,
                            imageWorkId = PAINTING_PLACEHOLDER,
                            turnId = assistantId,
                        )
                    )

                    // 2) 同步生图（会等 30 秒左右）
                    val genResult = gen.generateForTool(imagePrompt) { _ ->
                        updateLocal(
                            placeholder.copy(
                                content = sb.toString(),
                                reasoning = rb.toString(),
                            )
                        )
                    }

                    genResult.onSuccess { r ->
                        // 占位消息替换为真实图片消息
                        repo.deleteMessage(paintId)
                        val imageMsg = MessageEntity(
                            id = UUID.randomUUID().toString(),
                            conversationId = convId,
                            role = "assistant",
                            content = "",
                            createdAt = paintAt,
                            modelLabel = conv.modelLabel,
                            imageWorkId = r.workId,
                            turnId = assistantId,
                        )
                        repo.addMessage(imageMsg)
                        // 图片消息落库后立刻备份（会同时触发 blob 上传）
                        runCatching { backup?.enqueueMessage(imageMsg) }
                        // 回填给模型的工具结果：只说「画好了 + 提示词」，
                        // 不带 Base64，避免上下文暴涨（图片已作为独立气泡给用户看）
                        toolResultText = "已生成图片并展示给用户。图片提示词：${imagePrompt.take(200)}"
                    }.onFailure { e ->
                        repo.deleteMessage(paintId)
                        toolResultText = "生图失败：${e.message ?: "未知错误"}"
                    }
                }

                // 3) 关键一步：把工具结果回填，再请求一次模型让它说最终的话。
                // 不做这一步，AI 气泡就是空的——因为第一轮只返回了 tool_calls。
                if (toolResultText != null) {
                    val followReq = attempt.copy(
                        turns = attempt.turns + listOf(
                            ChatTurn(role = "assistant", content = sb.toString()),
                            ChatTurn(role = "user", content = "（工具执行结果）$toolResultText"),
                        ),
                        // 第二轮不再注入任何工具：既避免它反复画，
                        // 也让请求回到「无 tools」形态（不需要回传 reasoning_content）
                        enableImageTool = false,
                        enableMemoryTool = false,
                    )
                    val followSb = StringBuilder()
                    val followRb = StringBuilder()
                    var followFailed = false
                    repo.stream(followReq).collect { ev ->
                        when (ev) {
                            is StreamEvent.Delta -> {
                                followSb.append(ev.text)
                                val t = System.currentTimeMillis()
                                if (t - lastFlush > 40) {
                                    lastFlush = t
                                    updateLocal(
                                        placeholder.copy(
                                            content = (sb.toString() + followSb.toString()),
                                            reasoning = rb.toString(),
                                        )
                                    )
                                }
                            }
                            is StreamEvent.Reasoning -> followRb.append(ev.text)
                            is StreamEvent.Usage -> {
                                promptTok += ev.promptTokens
                                compTok += ev.completionTokens
                            }
                            is StreamEvent.Completed -> Unit
                            is StreamEvent.Failed -> { followFailed = true }
                            is StreamEvent.ToolCalls -> Unit
                        }
                    }
                    // 把第二轮文本接到第一轮后面
                    if (followSb.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append("\n\n")
                        sb.append(followSb)
                    }
                    if (followRb.isNotEmpty()) {
                        if (rb.isNotEmpty()) rb.append("\n")
                        rb.append(followRb)
                    }
                    updateLocal(placeholder.copy(content = sb.toString(), reasoning = rb.toString()))
                }
            }

            val finalMsg = placeholder.copy(
                content = sb.toString(),
                reasoning = rb.toString(),
                promptTokens = promptTok,
                completionTokens = compTok,
                failed = failed,
                errorMessage = if (failed) failMsg else "",
            )

            // 模型只调了记忆工具、一句话没说（常见于纯陈述句「我养了只猫叫团子」）。
            // 此时若照常落库会留下一条空气泡，用户看到的是「AI 卡住了」。
            // 直接丢弃这条空消息：记忆已经静默写进去了，界面上不出现任何痕迹。
            // 注意必须同时从 _messages 里移除，否则 DB Flow 没变化、占位会一直留在列表里。
            if (!failed && memoryToolCalled && finalMsg.content.isBlank()) {
                localStreaming = null
                _messages.value = _messages.value.filterNot { it.id == assistantId }
                _streamingId.value = null
                _streaming.value = false
                streamStartedAt = 0L
                return@launch
            }

            finishStream(assistantId, finalMsg, failed && finalMsg.content.isBlank(), failMsg, durationMs = elapsedSinceStart())
        }
    }

    /** 在本轮里追加一条「系统提示」样式的 assistant 消息（工具失败的说明） */
    private suspend fun appendToolNotice(text: String) {
        runCatching {
            repo.addMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = convId,
                    role = "assistant",
                    content = text,
                    createdAt = System.currentTimeMillis(),
                    failed = true,
                    errorMessage = text,
                )
            )
        }
    }

    /** 落库并清空本地流式态；durationMs 为本轮 AI 回复耗时 */
    private suspend fun finishStream(
        assistantId: String,
        msg: MessageEntity,
        showError: Boolean,
        errMsg: String,
        durationMs: Long = 0L,
    ) {
        val finalMsg = msg.copy(durationMs = durationMs)
        runCatching { repo.updateMessage(finalMsg) }
        localStreaming = null
        _messages.value = _messages.value
            .map { if (it.id == assistantId) finalMsg else it }
            .distinctBy { it.id }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
        _streamingId.value = null
        _streaming.value = false
        streamStartedAt = 0L
        if (showError && errMsg.isNotBlank()) _error.value = errMsg

        // 备份：只传「已落库、非失败」的最终内容。
        // 放在最后一步，且内部吞掉所有异常，绝不影响上面任何 UI 状态。
        runCatching { backup?.enqueueMessage(finalMsg) }
    }

    fun stop() {
        job?.cancel()
        job = null
        val id = _streamingId.value
        val cur = localStreaming
        if (id != null && cur != null && cur.content.isNotBlank()) {
            // 手动中断也把已耗时随当前增量一起落库
            val finished = cur.copy(durationMs = elapsedSinceStart())
            viewModelScope.launch {
                runCatching { repo.updateMessage(finished) }
                localStreaming = null
                _messages.value = _messages.value
                    .map { if (it.id == id) finished else it }
                    .distinctBy { it.id }
                    .sortedWith(compareBy({ it.createdAt }, { it.id }))
                _streamingId.value = null
                _streaming.value = false
                streamStartedAt = 0L
                // 中断的回复同样值得备份——用户主动停止，内容仍然是他想要的
                runCatching { backup?.enqueueMessage(finished) }
            }
        } else {
            localStreaming = null
            _streamingId.value = null
            _streaming.value = false
            streamStartedAt = 0L
        }
    }

    fun editMessage(id: String, newContent: String) {
        viewModelScope.launch {
            repo.editMessage(id, newContent)
            runCatching { backup?.enqueueEdit(id, newContent, convId) }
        }
    }

    /** 追加结果：条数 + 是否按模型窗口截断过 */
    data class AppendOutcome(val count: Int, val truncated: Boolean)

    /**
     * 把外部文档解析出的消息追加到当前会话（作为 user 消息入库，AI 可见）。
     * [maxDocTokens] 为文档可用的上下文预算，超出时从尾部截断并在内容里留提示。
     * 无论成功失败都会回调 onDone，避免 UI 卡在 loading 态。
     */
    fun appendFromText(
        raw: String,
        modelLabel: String,
        sourceLabel: String,
        onDone: (AppendOutcome) -> Unit,
        maxDocTokens: Int = Int.MAX_VALUE,
    ) {
        viewModelScope.launch {
            val parsed = withContextIO { ChatImporter.parseForAppend(raw) }
            if (parsed.isFailure) {
                val e = parsed.exceptionOrNull()
                _error.value = "导入失败：${e?.message ?: "解析失败"}"
                onDone(AppendOutcome(0, false))
                return@launch
            }
            val result = parsed.getOrThrow()
            val (pairs, truncated) = withContextIO {
                trimPairsToBudget(result.pairs, maxDocTokens)
            }
            if (pairs.isEmpty()) {
                _error.value = "没有可导入的消息"
                onDone(AppendOutcome(0, false))
                return@launch
            }
            val label = if (result.title.isNotBlank()) {
                "$sourceLabel · ${result.title}"
            } else sourceLabel
            val n = repo.appendMessages(convId, pairs, modelLabel, label)
            if (n == 0) {
                _error.value = "没有追加任何消息"
                onDone(AppendOutcome(0, false))
                return@launch
            }
            onDone(AppendOutcome(n, truncated))
        }
    }

    /** 按预算保留最新消息；单条超限时保留开头并标注截断 */
    private fun trimPairsToBudget(
        pairs: List<Pair<String, String>>,
        maxTokens: Int,
    ): Pair<List<Pair<String, String>>, Boolean> {
        if (pairs.isEmpty() || maxTokens == Int.MAX_VALUE) return pairs to false
        val kept = ArrayDeque<Pair<String, String>>()
        var used = 0
        var truncated = false
        for (i in pairs.indices.reversed()) {
            val (role, content) = pairs[i]
            val room = maxTokens - used
            if (room <= 8) { truncated = true; break }
            var keptContent = content
            var cost = Tokens.estimate(content) + 8
            if (cost > room) {
                if (kept.isNotEmpty()) { truncated = true; break }
                keptContent = fitToTokens(content, (room - 24).coerceAtLeast(32))
                cost = Tokens.estimate(keptContent) + 8
                truncated = true
            }
            kept.addFirst(role to keptContent)
            used += cost
            if (i > 0 && used >= maxTokens) { truncated = true; break }
        }
        return kept.toList() to truncated
    }

    /** 二分查找能放下的最大前缀，避免长文本反复线性扫描 */
    private fun fitToTokens(text: String, maxTokens: Int): String {
        if (Tokens.estimate(text) <= maxTokens) return text
        var lo = 0
        var hi = text.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (Tokens.estimate(text.substring(0, mid)) <= maxTokens) lo = mid else hi = mid - 1
        }
        return text.substring(0, lo).trimEnd() + "\n\n［内容已按模型窗口截断］"
    }

    private suspend fun <T> withContextIO(block: () -> T): T =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }

    fun deleteMessage(id: String) {
        viewModelScope.launch {
            repo.deleteMessage(id)
            runCatching { backup?.enqueueDelete(id, convId) }
        }
    }

    fun clearError() { _error.value = null }

    override fun onCleared() {
        job?.cancel()
        super.onCleared()
    }
}
