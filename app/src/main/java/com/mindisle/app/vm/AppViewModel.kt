package com.mindisle.app.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mindisle.app.data.Seeds
import com.mindisle.app.data.model.AppSettings
import com.mindisle.app.data.model.Provider
import com.mindisle.app.data.model.Role
import com.mindisle.app.data.model.Skill
import com.mindisle.app.data.model.StoreRoot
import com.mindisle.app.data.prefs.StoreRepo
import com.mindisle.app.data.remote.ChatApi
import com.mindisle.app.data.repo.ChatRepository
import com.mindisle.app.data.secure.SecretBox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val store = StoreRepo(app)
    private val secrets = SecretBox()
    private val api = ChatApi()
    val repo = ChatRepository(app, store, api, secrets)

    val root: StateFlow<StoreRoot> = store.root
        .stateIn(viewModelScope, SharingStarted.Eagerly, StoreRoot())

    val conversations = repo.conversations
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init {
        viewModelScope.launch {
            store.ensureRoles(Seeds.roles)
            store.ensureSkills(Seeds.skills)
        }
    }

    fun showToast(msg: String) { _toast.value = msg }
    fun clearToast() { _toast.value = null }

    // ---------------------------------------------------------------- 设置

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            val cur = store.snapshot()
            store.saveSettings(transform(cur.settings))
        }
    }

    // ---------------------------------------------------------------- 会话

    fun startConversation(
        role: Role,
        provider: Provider,
        modelId: String,
        modelLabel: String,
        skillIds: List<String>,
        onCreated: (String) -> Unit,
    ) = viewModelScope.launch {
        val conv = repo.createConversation(
            role = role,
            provider = provider,
            modelId = modelId,
            modelLabel = modelLabel,
            skillIds = skillIds,
            systemPrompt = "",
        )
        onCreated(conv.id)
    }

    fun deleteConversation(id: String) = viewModelScope.launch {
        repo.deleteConversation(id)
        showToast("已删除对话")
    }

    fun renameConversation(id: String, title: String) = viewModelScope.launch {
        repo.renameConversation(id, title)
    }

    fun setPinned(id: String, pinned: Boolean) = viewModelScope.launch { repo.setPinned(id, pinned) }

    fun setArchived(id: String, archived: Boolean) = viewModelScope.launch { repo.setArchived(id, archived) }

    fun updateConversationPrompt(id: String, prompt: String) = viewModelScope.launch {
        repo.updateConversationPrompt(id, prompt)
        showToast(if (prompt.isBlank()) "已恢复角色默认提示词" else "提示词已保存")
    }

    fun updateConversationSkills(id: String, skillIds: List<String>) = viewModelScope.launch {
        repo.updateConversationSkills(id, skillIds)
    }

    fun updateConversationModel(id: String, providerId: String, modelId: String, modelLabel: String) =
        viewModelScope.launch {
            repo.updateConversationModel(id, providerId, modelId, modelLabel)
            showToast("已切换到 $modelLabel")
        }

    // ---------------------------------------------------------------- Provider

    fun saveProvider(p: Provider) = viewModelScope.launch { store.saveProvider(p) }

    fun deleteProvider(id: String) = viewModelScope.launch {
        store.deleteProvider(id)
        showToast("已删除服务商")
    }

    fun encryptKey(plain: String): String = secrets.encrypt(plain)

    fun decryptKey(enc: String): String = secrets.decrypt(enc)

    fun maskKey(enc: String): String = secrets.mask(secrets.decrypt(enc))

    fun fetchModels(protocol: String, baseUrl: String, apiKey: String, onDone: (Result<List<String>>) -> Unit) {
        viewModelScope.launch {
            _busy.value = true
            val res = withContextIO { api.listModels(protocol, baseUrl, apiKey) }
            _busy.value = false
            onDone(res)
        }
    }

    // ---------------------------------------------------------------- Role

    fun saveRole(r: Role) = viewModelScope.launch { store.saveRole(r) }

    fun deleteRole(id: String) = viewModelScope.launch {
        store.deleteRole(id)
        showToast("已删除角色")
    }

    // ---------------------------------------------------------------- Skill

    fun saveSkill(s: Skill) = viewModelScope.launch { store.saveSkill(s) }

    fun toggleSkill(s: Skill) = viewModelScope.launch { store.saveSkill(s.copy(enabled = !s.enabled)) }

    fun deleteSkill(id: String) = viewModelScope.launch {
        store.deleteSkill(id)
        showToast("已删除技能")
    }

    fun importSkillMarkdown(raw: String): Result<Skill> {
        val parsed = SkillParser.parse(raw) ?: return Result.failure(IllegalArgumentException("格式无法识别"))
        return Result.success(parsed)
    }

    private suspend fun <T> withContextIO(block: suspend () -> T): T =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }
}

/** 从 Markdown 文本解析 Skill */
object SkillParser {

    /**
     * 支持 front-matter 或纯文本：
     * ---
     * name: 深度倾听
     * description: xxx
     * category: 情感
     * triggers: 难受,崩溃
     * ---
     * 提示词正文...
     */
    fun parse(raw: String): Skill? {
        val text = raw.trim()
        if (text.isEmpty()) return null

        var name = ""
        var desc = ""
        var category = "自定义"
        var triggers = emptyList<String>()
        var body = text

        if (text.startsWith("---")) {
            val end = text.indexOf("\n---", 3)
            if (end > 0) {
                val meta = text.substring(3, end).trim()
                body = text.substring(end + 4).trim()
                meta.lines().forEach { line ->
                    val idx = line.indexOf(':')
                    if (idx <= 0) return@forEach
                    val k = line.substring(0, idx).trim().lowercase()
                    val v = line.substring(idx + 1).trim()
                    when (k) {
                        "name", "title", "名称" -> name = v
                        "description", "desc", "描述" -> desc = v
                        "category", "分类" -> category = v.ifBlank { "自定义" }
                        "triggers", "trigger", "触发词" ->
                            triggers = v.split(",", "，", ";", "；").map { it.trim() }.filter { it.isNotEmpty() }
                    }
                }
            }
        }

        if (body.isBlank()) return null
        if (name.isBlank()) {
            // 取第一个 Markdown 标题或首行
            val firstHeading = body.lineSequence().firstOrNull { it.trimStart().startsWith("#") }
            name = firstHeading?.trimStart()?.trimStart('#')?.trim()
                ?: body.lineSequence().firstOrNull()?.take(24)
                ?: "自定义技能"
        }
        if (desc.isBlank()) {
            desc = body.lineSequence().drop(1).firstOrNull { it.isNotBlank() }?.trim()?.take(60).orEmpty()
        }

        return Skill(
            id = "skill_custom_" + java.util.UUID.randomUUID().toString().take(8),
            name = name,
            description = desc,
            category = category,
            triggers = triggers,
            prompt = body,
            enabled = true,
            builtIn = false,
            order = 100,
        )
    }
}
