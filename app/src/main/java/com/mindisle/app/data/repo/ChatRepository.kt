package com.mindisle.app.data.repo

import android.content.Context
import androidx.room.withTransaction
import com.mindisle.app.data.db.AppDatabase
import com.mindisle.app.data.db.ConversationEntity
import com.mindisle.app.data.db.MemoryEntity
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
    private val memoryDao = db.memoryDao()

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

    /**
     * 从 [convId] 分叉出新会话，保留分叉点之前的全部历史，之后两条线独立发展。
     *
     * @param fromMsgId 分叉点。空串 = 整段复制；非空 = 只复制到这条消息（含）为止。
     * @return 新会话 id；父会话不存在或分叉点消息不属于该会话时返回 null
     *
     * ## 为什么每条消息都要重新生成 id
     *
     * `MessageDao.upsert` 是 `OnConflictStrategy.REPLACE`，也就是 SQLite 的
     * `INSERT OR REPLACE`：主键冲突时会**先删掉旧行再插入新行**。
     * 如果复制时沿用父会话的 message id，新会话的插入会直接抹掉父会话里
     * 那一条消息——用户看到的现象是「分叉完父会话少了半截历史」，
     * 而且是不可恢复的静默数据损坏。所以 id 必须全部重新生成。
     *
     * ## 为什么整段操作要放在一个事务里
     *
     * 复制 100 条消息中途失败（比如磁盘满），若不包事务会留下一个
     * 「标题是分支、消息只有一半」的残废会话，用户很难判断该不该删。
     */
    suspend fun forkConversation(convId: String, fromMsgId: String): String? {
        val parent = convDao.byId(convId) ?: return null
        val history = msgDao.listByConversation(convId)

        // 按 id 定位分叉点，比比较 createdAt 可靠：导入的消息可能撞同一毫秒
        val endIndex = if (fromMsgId.isBlank()) {
            history.lastIndex
        } else {
            history.indexOfFirst { it.id == fromMsgId }
        }
        // 分叉点找不到（消息已被删）时不做「整段复制」的降级，
        // 否则用户以为只保留到这条，实际拿到全部历史
        if (fromMsgId.isNotBlank() && endIndex < 0) return null
        val copied = if (endIndex < 0) emptyList() else history.subList(0, endIndex + 1)
            .filter { m ->
                // 「正在画…」占位不进新分支：它只是一次未完成生图的残骸，
                // 复制过去会在新会话里永远转圈。
                m.imageWorkId != MessageEntity.PAINTING_PLACEHOLDER &&
                    // 纯失败消息（内容为空）也跳过：failed 标记下面会被重置，
                    // 留着就成了一条空气泡。
                    !(m.failed && m.content.isBlank())
            }

        val now = System.currentTimeMillis()
        val newId = UUID.randomUUID().toString()

        val msgs = copied.map { m ->
            m.copy(
                // 必须换 id，见上面的说明
                id = UUID.randomUUID().toString(),
                conversationId = newId,
                // 失败态不带进新分支：新分支里出现一条「生成失败」的红字，
                // 用户会以为是这次分叉弄坏的
                failed = false,
                errorMessage = "",
                // imageWorkId 原样保留，指向同一张图，不复制文件（见 deleteWorksOfConversation）
            )
        }

        db.withTransaction {
            // 标题在事务里算：同一父会话连点两次分叉时，两次的「已有分支」查询
            // 不会都读到空集，避免出现两个「· 分支」
            val conv = parent.copy(
                id = newId,
                title = branchTitle(parent),
                // 分支不继承置顶/归档：用户从父会话分出来是想继续聊，
                // 直接继承会让分支突然插到列表顶部，或落进归档里找不到
                pinned = false,
                archived = false,
                createdAt = now,
                updatedAt = now,
                messageCount = msgs.size,
                lastPreview = msgs.lastOrNull()?.content?.replace("\n", " ")?.take(80).orEmpty(),
                parentConvId = parent.id,
                forkFromMsgId = fromMsgId,
            )
            convDao.upsert(conv)
            if (msgs.isNotEmpty()) msgDao.upsertAll(msgs)
        }
        return newId
    }

    /**
     * 生成分支标题：父标题 · 分支 / 父标题 · 分支 N。
     *
     * 标题在列表里只显示一行，太长了会被截断，所以先按 24 字上限给后缀留位置。
     * 同一个父会话下的分支要能一眼区分，所以同父分支已有标题时递增序号。
     */
    private suspend fun branchTitle(parent: ConversationEntity): String {
        val siblings = convDao.branchTitles(parent.id).toSet()
        var n = 1
        var candidate: String
        while (true) {
            val suffix = if (n == 1) " · 分支" else " · 分支 $n"
            val base = parent.title
                .take((MAX_TITLE_CHARS - suffix.length).coerceAtLeast(4))
                .trimEnd()
            candidate = base + suffix
            if (candidate !in siblings) break
            n++
        }
        return candidate
    }

    suspend fun setPinned(id: String, pinned: Boolean) = convDao.setPinned(id, pinned)

    suspend fun setArchived(id: String, archived: Boolean) = convDao.setArchived(id, archived)

    /** 这个会话派生出的分支数量（删除确认框里提示用） */
    suspend fun branchCount(convId: String): Int = convDao.countBranches(convId)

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

        val system = buildSystemPrompt(conv, role, skills, root.settings.memoryEnabled)

        // 上下文预算裁剪
        val budget = (model.contextWindow * root.settings.historyBudgetRatio).toInt()
            .coerceAtLeast(2000) - model.maxOutputTokens.coerceAtMost(model.contextWindow / 4)
        val turns = trimHistory(history, budget)

        // 只有多模态模型才注入生图工具：tool_result 里带图片，非多模态会 400
        val imageTool = enableImageTool && model.supportsVision
        val memoryTool = root.settings.memoryEnabled

        // 按协议选 tools 结构：responses 要扁平，anthropic 要 input_schema，
        // chat/completions 要嵌套。选错就会报 tools.name is invalid。
        val baseFormat = com.mindisle.app.data.remote.ChatTools.defaultFormatFor(
            provider.protocol.ifBlank { Protocol.OPENAI }
        )
        // 只声明记忆工具时，从「保留思考模式」那一档起步，而不是 FULL。
        //
        // 原因：FULL 会发 `thinking: disabled`，那是为了绕开
        // 「思考模式 + tool_choice」的 400。但记忆工具不需要 tool_choice 强制调用
        // （模型自己判断该不该记），而思考模式对陪伴类对话的共情质量影响很大。
        // 记忆默认开启，若沿用 FULL 等于把所有人的思考模式都关了——这是
        // 用户完全感知不到、但回复质量实打实下降的退化。
        // 生图场景保持原样（FULL），不动既有行为。
        val toolFormat = if (!imageTool && memoryTool &&
            baseFormat == com.mindisle.app.data.remote.ChatTools.Format.FULL
        ) {
            com.mindisle.app.data.remote.ChatTools.Format.THINKING_AUTO
        } else baseFormat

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
                enableImageTool = imageTool,
                // 记忆工具不依赖图片能力，但用户关掉开关时就不声明
                enableMemoryTool = memoryTool,
                toolFormat = toolFormat,
            )
        )
    }

    /**
     * 组装系统提示词。
     *
     * 顺序：角色提示词 → 「关于用户」记忆 → 能力模块 → 当前时间。
     * 记忆放在角色之后、技能之前：模型读提示词是「先知道自己是谁，
     * 再知道对面是谁，最后知道有哪些额外能力」，符合叙事顺序；
     * 而技能通常很长，把记忆夹在最后容易被长文本稀释。
     */
    private suspend fun buildSystemPrompt(
        conv: ConversationEntity,
        role: Role?,
        skills: List<Skill>,
        memoryEnabled: Boolean,
    ): String = buildString {
        val base = conv.systemPrompt.ifBlank { role?.systemPrompt.orEmpty() }
        if (base.isNotBlank()) appendLine(base.trim())

        val memoryBlock = buildMemoryBlock(memoryEnabled)
        if (memoryBlock.isNotBlank()) {
            appendLine()
            appendLine("---")
            appendLine(memoryBlock)
        }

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

    /**
     * 生成「关于用户」段落。空记忆时返回空串，调用方据此整段跳过
     * （不留空标题——模型看到「# 关于用户」下面什么都没有，会倾向于
     * 自己编一段用户画像出来）。
     *
     * 取舍：
     * - 最多 40 条。再多收益很低：记忆越长，模型越容易抓错重点，
     *   而且每条都是 token 成本（用户自费）。40 条足够覆盖「近况 + 家人 +
     *   主要偏好 + 基本情况」。
     * - 总字数 2000 封顶。40 条 × 60 字 ≈ 2400 字，所以正常情况不会触发；
     *   这是给「用户手动粘贴了一段长文」这种情况兜底的，防止长记忆把
     *   上下文挤爆、导致真正的对话历史被裁掉。
     * - 超出 40 条时按类别优先级取舍（近况 > 重要的人 > 偏好 > 基本画像 > 其他），
     *   同类别内按 updatedAt 倒序。近况排最前是因为它最能让用户产生
     *   「她真的记得我」的感觉。
     */
    private suspend fun buildMemoryBlock(memoryEnabled: Boolean): String {
        if (!memoryEnabled) return ""
        val rows = memoryDao.enabledOnce()
        if (rows.isEmpty()) return ""

        // 先按类别优先级、再按更新时间排序，取前 40 条
        val picked = rows
            .sortedWith(
                compareBy({ MemoryEntity.priority(it.category) }, { -it.updatedAt })
            )
            .take(MAX_MEMORY_ITEMS)
            // 展示时仍按时间倒序，用户读起来像一条时间线
            .sortedByDescending { it.updatedAt }

        val fmt = java.text.SimpleDateFormat("M月d日", java.util.Locale.CHINA)
        val sb = StringBuilder()
        val header = "# 关于用户\n以下是你记得的、关于这个用户的长期信息。自然地运用，不要生硬复述，也不要让用户觉得被监视。\n"
        sb.append(header)
        // 标题与说明也计入总量，否则「上限 2000 字」会随标题变化而失真
        var chars = header.length
        for (m in picked) {
            val line = "- [${MemoryEntity.labelOf(m.category)}] ${m.content}（记录于${fmt.format(java.util.Date(m.updatedAt))}）"
            // 单条就超限时直接停，不再硬塞半句
            if (chars + line.length > MAX_MEMORY_CHARS) break
            sb.appendLine(line)
            chars += line.length
        }
        return if (sb.length == header.length) "" else sb.toString().trimEnd()
    }

    companion object {
        /** 最多注入的记忆条数。超过后按类别优先级取舍，见 [buildMemoryBlock] */
        const val MAX_MEMORY_ITEMS = 40

        /** 记忆段落总字符上限，防止长记忆挤爆上下文 */
        const val MAX_MEMORY_CHARS = 2000

        /**
         * 会话标题长度上限。与 addMessage 里自动起标题的 take(24) 对齐，
         * 分叉标题也要守住这个长度，否则列表里会被省略号截掉后半截。
         */
        const val MAX_TITLE_CHARS = 24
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
