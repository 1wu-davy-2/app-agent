package com.mindisle.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindisle.app.data.db.MessageEntity
import com.mindisle.app.data.model.ChatTurn
import com.mindisle.app.data.model.Role
import com.mindisle.app.data.model.Skill
import com.mindisle.app.data.model.StreamEvent
import com.mindisle.app.data.repo.ChatRepository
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

    init {
        viewModelScope.launch {
            repo.messages(convId).collect { list ->
                // 保留尚未落库的本地流式消息，避免被数据库旧值覆盖导致气泡消失
                val streamingIdNow = _streamingId.value
                val local = _messages.value.firstOrNull { it.id == streamingIdNow }
                _messages.value = if (local != null && list.none { it.id == local.id }) {
                    list + local
                } else {
                    list
                }
                _usage.value = list.sumOf { Tokens.estimate(it.content) }
            }
        }
    }

    fun send(
        text: String,
        role: Role?,
        skills: List<Skill>,
        streaming: Boolean,
        onTitleMayChange: () -> Unit,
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
            )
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
            _streamingId.value = assistantId
            _messages.value = _messages.value + userMsg + placeholder
            _streaming.value = true
            _error.value = null

            startStream(assistantId, conv.modelId, role, skills, streaming)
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
            // 删除该条及之后
            repo.deleteMessagesAfter(convId, target.createdAt - 1)
            val conv = repo.conversationOnce(convId) ?: return@launch
            _streamingId.value = assistantMsgId
            _streaming.value = true
            _error.value = null
            startStream(assistantMsgId, conv.modelId, role, skills, streaming, reuseId = assistantMsgId, createdAt = target.createdAt)
        }
    }

    private fun startStream(
        assistantId: String,
        modelId: String,
        role: Role?,
        skills: List<Skill>,
        useStreaming: Boolean,
        reuseId: String? = null,
        createdAt: Long = System.currentTimeMillis(),
    ) {
        job = viewModelScope.launch {
            val conv = repo.conversationOnce(convId) ?: return@launch
            val history = repo.messages(convId).first()
            val req = repo.buildRequest(conv, history.filter { it.id != assistantId }, role, skills)
                .getOrElse { e ->
                    _error.value = e.message ?: "请求构建失败"
                    _streaming.value = false
                    _streamingId.value = null
                    return@launch
                }

            val sb = StringBuilder()
            var reasoning = StringBuilder()
            var promptTok = 0
            var compTok = 0
            var failed = false
            var failMsg = ""

            repo.stream(req).collect { ev ->
                when (ev) {
                    is StreamEvent.Delta -> {
                        sb.append(ev.text)
                        upsertLocal(assistantId, sb.toString(), reasoning.toString(), createdAt)
                    }
                    is StreamEvent.Reasoning -> {
                        reasoning.append(ev.text)
                        upsertLocal(assistantId, sb.toString(), reasoning.toString(), createdAt)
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

            val finalText = sb.toString()
            val finalMsg = MessageEntity(
                id = assistantId,
                conversationId = convId,
                role = "assistant",
                content = finalText,
                reasoning = reasoning.toString(),
                createdAt = createdAt,
                modelLabel = conv.modelLabel,
                promptTokens = promptTok,
                completionTokens = compTok,
                failed = failed,
                errorMessage = if (failed) failMsg else "",
            )
            repo.updateMessage(finalMsg)
            _messages.value = _messages.value.map { if (it.id == assistantId) finalMsg else it }
            if (failed && finalText.isBlank()) {
                _error.value = failMsg
            }
            _streaming.value = false
            _streamingId.value = null
        }
    }

    private fun upsertLocal(id: String, content: String, reasoning: String, createdAt: Long) {
        val cur = _messages.value
        if (cur.none { it.id == id }) {
            _messages.value = cur + MessageEntity(
                id = id,
                conversationId = convId,
                role = "assistant",
                content = content,
                reasoning = reasoning,
                createdAt = createdAt,
            )
            return
        }
        _messages.value = cur.map { m ->
            if (m.id == id) m.copy(content = content, reasoning = reasoning) else m
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        viewModelScope.launch {
            val id = _streamingId.value ?: return@launch
            val cur = _messages.value.firstOrNull { it.id == id }
            if (cur != null) {
                repo.updateMessage(cur)
            }
            _streaming.value = false
            _streamingId.value = null
        }
    }

    fun editMessage(id: String, newContent: String) {
        viewModelScope.launch {
            repo.editMessage(id, newContent)
        }
    }

    fun deleteMessage(id: String) {
        viewModelScope.launch {
            repo.deleteMessage(id)
        }
    }

    fun clearError() { _error.value = null }

    override fun onCleared() {
        job?.cancel()
        super.onCleared()
    }
}
