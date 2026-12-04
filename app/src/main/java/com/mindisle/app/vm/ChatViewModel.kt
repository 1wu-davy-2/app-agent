package com.mindisle.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindisle.app.data.db.MessageEntity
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
    ) {
        if (text.isBlank() || _streaming.value) return
        viewModelScope.launch {
            val conv = repo.conversationOnce(convId) ?: return@launch
            val now = System.currentTimeMillis()

            val userMsg = MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = convId,
                role = "user",
                content = text.trim(),
                createdAt = now,
                sourceLabel = sourceLabel,
            )
            // 只写库，UI 由 DB Flow 驱动，避免同一条消息被追加两次
            repo.addMessage(userMsg)
            onTitleMayChange()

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
    ) {
        job?.cancel()
        _streamingId.value = assistantId
        _streaming.value = true
        _error.value = null
        updateLocal(placeholder)

        job = viewModelScope.launch {
            val conv = repo.conversationOnce(convId) ?: run {
                finishStream(assistantId, placeholder, false, "会话不存在")
                return@launch
            }

            val history = repo.messages(convId).first().filter { it.id != assistantId }
            val req = repo.buildRequest(conv, history, role, skills).getOrElse { e ->
                val msg = e.message ?: "请求构建失败"
                finishStream(assistantId, placeholder.copy(failed = true, errorMessage = msg), true, msg)
                return@launch
            }

            val sb = StringBuilder()
            val rb = StringBuilder()
            var promptTok = 0
            var compTok = 0
            var failed = false
            var failMsg = ""
            var lastFlush = 0L

            repo.stream(req).collect { ev ->
                when (ev) {
                    is StreamEvent.Delta -> {
                        sb.append(ev.text)
                        // 节流：每 40ms 刷新一次 UI，避免逐字重组造成掉帧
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
                    is StreamEvent.Reasoning -> {
                        rb.append(ev.text)
                    }
                    is StreamEvent.Usage -> {
                        promptTok = ev.promptTokens
                        compTok = ev.completionTokens
                    }
                    is StreamEvent.Completed -> Unit
                    is StreamEvent.Failed -> {
                        failed = true
                        failMsg = ev.message
                    }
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
            finishStream(assistantId, finalMsg, failed && finalMsg.content.isBlank(), failMsg)
        }
    }

    /** 落库并清空本地流式态 */
    private suspend fun finishStream(
        assistantId: String,
        msg: MessageEntity,
        showError: Boolean,
        errMsg: String,
    ) {
        runCatching { repo.updateMessage(msg) }
        localStreaming = null
        _messages.value = _messages.value
            .map { if (it.id == assistantId) msg else it }
            .distinctBy { it.id }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
        _streamingId.value = null
        _streaming.value = false
        if (showError && errMsg.isNotBlank()) _error.value = errMsg
    }

    fun stop() {
        job?.cancel()
        job = null
        val id = _streamingId.value
        val cur = localStreaming
        if (id != null && cur != null && cur.content.isNotBlank()) {
            viewModelScope.launch {
                runCatching { repo.updateMessage(cur) }
                localStreaming = null
                _streamingId.value = null
                _streaming.value = false
            }
        } else {
            localStreaming = null
            _streamingId.value = null
            _streaming.value = false
        }
    }

    fun editMessage(id: String, newContent: String) {
        viewModelScope.launch { repo.editMessage(id, newContent) }
    }

    /**
     * 把外部文档解析出的消息追加到当前会话。
     * 无论成功失败都会回调 onDone（失败时为 0），避免 UI 卡在 loading 态。
     */
    fun appendFromText(
        raw: String,
        modelLabel: String,
        sourceLabel: String,
        onDone: (Int) -> Unit,
    ) {
        viewModelScope.launch {
            val parsed = withContextIO { ChatImporter.parseForAppend(raw) }
            if (parsed.isFailure) {
                val e = parsed.exceptionOrNull()
                _error.value = "导入失败：${e?.message ?: "解析失败"}"
                onDone(0)
                return@launch
            }
            val result = parsed.getOrThrow()
            val label = if (result.title.isNotBlank()) {
                "$sourceLabel · ${result.title}"
            } else sourceLabel
            val n = repo.appendMessages(convId, result.pairs, modelLabel, label)
            if (n == 0) {
                _error.value = "没有追加任何消息"
                onDone(0)
                return@launch
            }
            onDone(n)
        }
    }

    private suspend fun <T> withContextIO(block: () -> T): T =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }

    fun deleteMessage(id: String) {
        viewModelScope.launch { repo.deleteMessage(id) }
    }

    fun clearError() { _error.value = null }

    override fun onCleared() {
        job?.cancel()
        super.onCleared()
    }
}
