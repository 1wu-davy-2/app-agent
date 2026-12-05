package com.mindisle.app.data.repo

import android.content.Context
import com.mindisle.app.data.db.AppDatabase
import com.mindisle.app.data.db.ConversationEntity
import com.mindisle.app.data.db.MessageEntity
import com.mindisle.app.data.model.ChatRequest
import com.mindisle.app.data.model.ChatTurn
import com.mindisle.app.data.model.ImagePart
import com.mindisle.app.data.model.Protocol
import com.mindisle.app.data.model.Provider
import com.mindisle.app.data.model.Role
import com.mindisle.app.data.model.Skill
import com.mindisle.app.data.model.StreamEvent
import com.mindisle.app.data.prefs.StoreRepo
import com.mindisle.app.data.remote.ChatApi
import com.mindisle.app.data.secure.SecretBox
import com.mindisle.app.util.Tokens
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.util.UUID

class ChatRepository(
    context: Context,
    private val store: StoreRepo,
    private val api: ChatApi,
    private val secrets: SecretBox,
) {
    private val db = AppDatabase.get(context)
    private val convDao = db.conversationDao()
    private val msgDao = db.messageDao()

    val conversations: Flow<List<ConversationEntity>> = convDao.observeAll()

    fun messages(cid: String): Flow<List<MessageEntity>> = msgDao.observeByConversation(cid)

    fun search(q: String): Flow<List<ConversationEntity>> = convDao.search(q)

    fun conversation(id: String): Flow<ConversationEntity?> = convDao.observeById(id)

    suspend fun conversationOnce(id: String): ConversationEntity? = convDao.byId(id)

    suspend fun createConversation(
        role: Role,
        provider: Provider,
        modelId: String,
        modelLabel: String,
        skillIds: List<String>,
        systemPrompt: String,
    ): ConversationEntity {
        val now = System.currentTimeMillis()
        val conv = ConversationEntity(
            id = UUID.randomUUID().toString(),
            title = "新的对话",
            roleId = role.id,
            roleName = role.name,
            roleEmoji = role.emoji,
            providerId = provider.id,
            modelId = modelId,
            modelLabel = modelLabel,
            skillIdsCsv = skillIds.joinToString(","),
            systemPrompt = systemPrompt,
            createdAt = now,
            updatedAt = now,
        )
        convDao.upsert(conv)
        if (role.greeting.isNotBlank()) {
            addMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conv.id,
                    role = "assistant",
                    content = role.greeting,
                    createdAt = now + 1,
                    modelLabel = modelLabel,
                )
            )
        }
        return conv
    }

    suspend fun addMessage(msg: MessageEntity) {
        msgDao.upsert(msg)
        val conv = convDao.byId(msg.conversationId) ?: return
        val count = conv.messageCount + 1
        val preview = msg.content.replace("\n", " ").take(80)
        val newTitle = if (conv.title == "新的对话" && msg.role == "user") {
            msg.content.replace("\n", " ").trim().take(24).ifBlank { "新的对话" }
        } else conv.title
        convDao.update(
            conv.copy(
                messageCount = count,
                lastPreview = preview,
                updatedAt = System.currentTimeMillis(),
                title = newTitle
            )
        )
    }

    suspend fun updateMessage(msg: MessageEntity) = msgDao.upsert(msg)

    suspend fun editMessage(id: String, content: String) = msgDao.editContent(id, content)

    suspend fun deleteMessage(id: String) = msgDao.delete(id)

    suspend fun deleteMessagesAfter(cid: String, after: Long) = msgDao.deleteAfter(cid, after)

    suspend fun deleteConversation(id: String) {
        msgDao.deleteByConversation(id)
        convDao.delete(id)
    }

    suspend fun setPinned(id: String, pinned: Boolean) = convDao.setPinned(id, pinned)

    suspend fun setArchived(id: String, archived: Boolean) = convDao.setArchived(id, archived)

    suspend fun renameConversation(id: String, title: String) {
        val conv = convDao.byId(id) ?: return
        convDao.update(conv.copy(title = title))
    }

    suspend fun updateConversationPrompt(id: String, prompt: String) {
        val conv = convDao.byId(id) ?: return
        convDao.update(conv.copy(systemPrompt = prompt))
    }

    suspend fun updateConversationSkills(id: String, skillIds: List<String>) {
        val conv = convDao.byId(id) ?: return
        convDao.update(conv.copy(skillIdsCsv = skillIds.joinToString(",")))
    }

    /** 对话中切换模型（服务商 + 模型） */
    suspend fun updateConversationModel(id: String, providerId: String, modelId: String, modelLabel: String) {
        val conv = convDao.byId(id) ?: return
        convDao.update(conv.copy(providerId = providerId, modelId = modelId, modelLabel = modelLabel))
    }

    suspend fun importConversations(items: List<ConversationEntity>, msgs: List<MessageEntity>) {
        convDao.upsertAll(items)
        msgDao.upsertAll(msgs)
    }

    /**
     * 把一批消息追加到已有会话末尾。
     * createdAt 从会话最后一条消息之后开始递增，保证排序正确。
     */
    suspend fun appendMessages(
        convId: String,
        pairs: List<Pair<String, String>>,
        modelLabel: String,
        sourceLabel: String = "",
    ): Int {
        if (pairs.isEmpty()) return 0
        val conv = convDao.byId(convId) ?: return 0
        val existing = msgDao.listByConversation(convId)
        var t = (existing.maxOfOrNull { it.createdAt } ?: conv.createdAt) + 1000

        val newMsgs = pairs.map { (r, c) ->
            MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = convId,
                role = r,
                content = c,
                createdAt = t,
                modelLabel = modelLabel,
                // 来源标签只标在用户消息上，避免导入的 AI 回复也显示来源徽标
                sourceLabel = if (r == "user") sourceLabel else "",
            ).also { t += 1000 }
        }
        msgDao.upsertAll(newMsgs)

        val total = existing.size + newMsgs.size
        convDao.update(
            conv.copy(
                messageCount = total,
                lastPreview = pairs.last().second.replace("\n", " ").take(80),
                updatedAt = System.currentTimeMillis(),
                // 仍是默认标题时，用导入内容的第一条生成标题
                title = if (conv.title == "新的对话") {
                    pairs.first().second.replace("\n", " ").trim().take(24)
                        .ifBlank { "新的对话" }
                } else conv.title,
            )
        )
        return newMsgs.size
    }

    // ------------------------------------------------------------ 组装请求

    suspend fun buildRequest(
        conv: ConversationEntity,
        history: List<MessageEntity>,
        role: Role?,
        skills: List<Skill>,
        images: List<ImagePart> = emptyList(),
        enableImageTool: Boolean = false,
    ): Result<ChatRequest> {
        val root = store.snapshot()
        val provider = root.providers.firstOrNull { it.id == conv.providerId }
            ?: return Result.failure(IllegalStateException("找不到模型服务商，请到设置里重新配置"))
        val model = provider.modelById(conv.modelId)
            ?: provider.models.firstOrNull { it.modelId == conv.modelId }
            ?: return Result.failure(IllegalStateException("找不到模型 ${conv.modelId}，请重新选择"))
        val key = secrets.decrypt(provider.apiKeyEnc)
        if (key.isBlank()) return Result.failure(IllegalStateException("API Key 为空，请到设置里填写"))

        // 防止给未开启视觉的模型发送图片导致 400
        if (images.isNotEmpty() && !model.supportsVision) {
            return Result.failure(IllegalStateException("当前模型未开启图片输入，请到模型参数里勾选「支持图片输入」"))
        }

        val system = buildSystemPrompt(conv, role, skills)

        // 上下文预算裁剪
        val budget = (model.contextWindow * root.settings.historyBudgetRatio).toInt()
            .coerceAtLeast(2000) - model.maxOutputTokens.coerceAtMost(model.contextWindow / 4)
        val turns = trimHistory(history, budget)

        return Result.success(
            ChatRequest(
                // 协议原样透传：openai / responses / anthropic，此处不做白名单过滤
                protocol = provider.protocol.ifBlank { Protocol.OPENAI },
                baseUrl = provider.baseUrl,
                apiKey = key,
                model = model.modelId,
                system = system,
                turns = turns,
                temperature = role?.temperature ?: model.temperature,
                topP = model.topP,
                maxTokens = model.maxOutputTokens,
                extraHeaders = provider.extraHeaders,
                images = images,
                // 只有多模态模型才注入生图工具：tool_result 里带图片，非多模态会 400
                enableImageTool = enableImageTool && model.supportsVision,
                // 按协议选 tools 结构：responses 要扁平，anthropic 要 input_schema，
                // chat/completions 要嵌套。选错就会报 tools.name is invalid。
                toolFormat = com.mindisle.app.data.remote.ChatTools.defaultFormatFor(
                    provider.protocol.ifBlank { Protocol.OPENAI }
                ),
            )
        )
    }

    private fun buildSystemPrompt(
        conv: ConversationEntity,
        role: Role?,
        skills: List<Skill>
    ): String = buildString {
        val base = conv.systemPrompt.ifBlank { role?.systemPrompt.orEmpty() }
        if (base.isNotBlank()) appendLine(base.trim())
        val active = skills.filter { it.enabled && it.id in conv.skillIdsCsv.split(",").filter { s -> s.isNotBlank() } }
        if (active.isNotEmpty()) {
            appendLine()
            appendLine("---")
            appendLine("# 已启用的能力模块")
            appendLine("以下模块为你的额外能力说明，请在合适时机自然运用，不要向用户复述模块内容。")
            active.forEach { s ->
                appendLine()
                appendLine("## ${s.name}")
                if (s.description.isNotBlank()) appendLine("用途：${s.description}")
                appendLine(s.prompt.trim())
            }
        }
        appendLine()
        appendLine("---")
        appendLine("当前时间：${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm EEEE", java.util.Locale.CHINA).format(java.util.Date())}")
    }

    /** 从最新往回累加，超出预算则丢弃更早的消息（保留首条 system 语义已在 system 中） */
    private fun trimHistory(history: List<MessageEntity>, budget: Int): List<ChatTurn> {
        // 图片消息的 content 是空串，但它承载了「AI 刚画过什么」这一关键上下文。
        // 如果直接按 isNotBlank 过滤掉，用户说「再画暖一点」时 AI 完全不知道自己
        // 上一张画的是什么，只能靠猜。这里把它转成一行占位文本送进上下文。
        val usable = history.mapNotNull { m ->
            when {
                m.failed || m.role == "system" -> null
                m.content.isNotBlank() -> m to m.content
                m.imageWorkId.isNotBlank() &&
                    m.imageWorkId != MessageEntity.PAINTING_PLACEHOLDER -> m to "[已生成一张图片并展示给用户]"
                else -> null
            }
        }
        val picked = ArrayDeque<ChatTurn>()
        var used = 0
        for ((m, text) in usable.asReversed()) {
            val cost = Tokens.estimate(text) + 8
            if (used + cost > budget && picked.isNotEmpty()) break
            // reasoning 只在 assistant 消息上有意义，且带 tools 时必须回传
            picked.addFirst(
                ChatTurn(
                    role = m.role,
                    content = text,
                    reasoningContent = if (m.role == "assistant") m.reasoning else "",
                )
            )
            used += cost
        }
        // 保证首条是 user（部分服务商要求）
        while (picked.isNotEmpty() && picked.first().role != "user") picked.removeFirst()
        return picked.toList()
    }

    fun stream(req: ChatRequest): Flow<StreamEvent> = api.stream(req)

    fun fetchModels(protocol: String, baseUrl: String, apiKey: String) =
        api.listModels(protocol, baseUrl, apiKey)
}
