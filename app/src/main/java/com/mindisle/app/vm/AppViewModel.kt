package com.mindisle.app.vm

import android.app.Application
import com.mindisle.app.BuildConfig
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mindisle.app.audio.SpeechConfig
import com.mindisle.app.audio.SpeechManager
import com.mindisle.app.audio.Voices
import com.mindisle.app.data.Seeds
import com.mindisle.app.data.model.AppSettings
import com.mindisle.app.data.model.Provider
import com.mindisle.app.data.model.Role
import com.mindisle.app.data.model.Skill
import com.mindisle.app.data.model.StoreRoot
import com.mindisle.app.data.model.effectiveBackupBucket
import com.mindisle.app.data.model.effectiveBackupEndpoint
import com.mindisle.app.data.model.effectiveBackupRegion
import com.mindisle.app.data.prefs.StoreRepo
import com.mindisle.app.data.remote.ChatApi
import com.mindisle.app.data.repo.ChatRepository
import com.mindisle.app.data.secure.SecretBox
import com.mindisle.app.reminder.ReminderCopy
import com.mindisle.app.reminder.ReminderNotifier
import com.mindisle.app.reminder.ReminderScheduler
import com.mindisle.app.reminder.ReminderSlot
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

    /** 生图仓库：任务队列 + 落盘 + 作品记录 */
    private val imageDb = com.mindisle.app.data.db.AppDatabase.get(app)
    val imageRepo = com.mindisle.app.data.repo.ImageRepository(app, imageDb, store, secrets)

    /** 长期记忆仓库：跨会话的用户画像，设置页可查看/编辑/删除 */
    val memoryRepo = com.mindisle.app.data.repo.MemoryRepository(app)

    /**
     * 聊天备份到 OSS 的编排器。
     * 独立于页面生命周期，失败静默，只在设置页显示一个状态圆点。
     */
    val backup = com.mindisle.app.data.backup.ChatBackup(app, imageDb, store, secrets)

    /** 备份状态（设置页圆点用） */
    val backupStatus = backup.status

    /** 作品列表（新→旧） */
    val imageWorks = imageRepo.works
    /** 生成任务列表 */
    val imageTasks = imageRepo.tasks
    /** 有作品完成时的一次性事件，UI 收到后弹通知并消费 */
    val imageFinished = imageRepo.finishedEvent

    // ---------------------------------------------------------------- 版本更新
    // 注意：这些字段必须在 init 块之前声明。
    // Kotlin 属性按声明顺序初始化，如果 init 里调用 checkUpdate() 时
    // _updateAvailable 还没初始化，它就是 null，访问 .value 会 NPE 崩溃。

    private val updateChecker = com.mindisle.app.data.update.UpdateChecker()

    /** 发现的新版本；null 表示没有更新或还没查过 */
    private val _updateAvailable =
        MutableStateFlow<com.mindisle.app.data.update.UpdateChecker.Release?>(null)
    val updateAvailable: StateFlow<com.mindisle.app.data.update.UpdateChecker.Release?> =
        _updateAvailable.asStateFlow()

    private val _checkingUpdate = MutableStateFlow(false)
    val checkingUpdate: StateFlow<Boolean> = _checkingUpdate.asStateFlow()

    // ---------------------------------------------------------------- 新人引导

    /** 引导是否展示中 */
    private val _showOnboarding = MutableStateFlow(false)
    val showOnboarding: StateFlow<Boolean> = _showOnboarding.asStateFlow()

    /** 全局语音调度器：试听与聊天朗读共用，保证同一时刻只有一个声音 */
    val speech = SpeechManager(app)

    /** 正在朗读的消息 id，null 表示空闲 */
    private val _speakingId = MutableStateFlow<String?>(null)
    val speakingId: StateFlow<String?> = _speakingId.asStateFlow()

    /** 正在试听的音色 id，null 表示没有在试听 */
    private val _previewingVoiceId = MutableStateFlow<String?>(null)
    val previewingVoiceId: StateFlow<String?> = _previewingVoiceId.asStateFlow()

    /** 语音功能是否已被判定为不可用（Edge 接口失效时置 true） */
    private val _voiceUnavailable = MutableStateFlow(false)
    val voiceUnavailable: StateFlow<Boolean> = _voiceUnavailable.asStateFlow()

    // ------------------------------------------------- 模型健康状态（标红用）
    // 注意：这些字段必须在 init 块之前声明。
    // Kotlin 属性按声明顺序初始化，init 里调用 healthMonitor.startOnce() 时
    // 如果 healthMonitor 还没初始化就是 null，会 NPE 闪退（之前踩过这个坑）。

    /** 探测工具（编辑页草稿检测和后台检测共用同一个连接池） */
    private val draftProbe = com.mindisle.app.data.remote.ModelProbe()

    /** 健康状态仓库：独立存 filesDir，不塞进 StoreRoot 避免频繁落盘 */
    val healthStore = com.mindisle.app.data.health.ModelHealthStore(app)

    /** 检测调度器：启动跑一次全量，之后按需（手动/聊天报错/保存前） */
    val healthMonitor = com.mindisle.app.data.health.ModelHealthMonitor(
        store = healthStore,
        probe = draftProbe,
        secrets = secrets,
        readRoot = { store.snapshot() },
    )

    /** 模型健康状态（providerId|modelId → 状态），UI 据此标红 */
    val modelHealth = healthStore.states

    /** 是否正在检测 */
    val healthChecking = healthMonitor.checking

    init {
        speech.onError = { msg ->
            // 语音不可用属于"功能级"失败，用红色横幅提示而不是普通 toast
            _voiceUnavailable.value = true
            showError("语音暂不可用")
            _speakingId.value = null
            _previewingVoiceId.value = null
        }
        speech.onFinished = {
            _speakingId.value = null
            _previewingVoiceId.value = null
        }
    }

    val root: StateFlow<StoreRoot> = store.root
        .stateIn(viewModelScope, SharingStarted.Eagerly, StoreRoot())

    val conversations = repo.conversations
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 全部记忆（新→旧），设置页的列表数据源 */
    val memories = memoryRepo.all
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    /** 错误提示：红色横幅，与普通 toast 区分 */
    private val _errorToast = MutableStateFlow<String?>(null)
    val errorToast: StateFlow<String?> = _errorToast.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    init {
        viewModelScope.launch {
            store.ensureRoles(Seeds.roles)
            store.ensureSkills(Seeds.skills)
        }
        // 启动备份消费循环，并补传上次进程被杀时没传完的记录。
        // 内部吞掉所有异常，启动失败也不影响 App 正常使用。
        runCatching { backup.start() }
        // 启动后主动扫一遍：把上次进程被杀时漏传的图片补上（30 分钟节流）
        runCatching { backup.scanAndSync() }
        // 清理上次生图被中断留下的「正在画…」占位消息（否则界面上永远转圈）
        viewModelScope.launch {
            runCatching { imageRepo.purgeStalePaintingPlaceholders() }
        }
        // 静默检查更新：只在新版存在时弹窗，失败不打扰
        checkUpdate(silent = true)
        // 启动后检测一次模型可用性（只跑一次，不循环）
        healthMonitor.startOnce()
        // 没看过引导就展示一次
        maybeShowOnboarding()
    }

    // ---------------------------------------------------------------- 版本更新

    /**
     * 检查更新。
     *
     * @param silent true 表示启动时自动检查——失败不提示、没有新版也不提示，
     *   只在真的发现新版时弹窗。手动点「检查更新」传 false，会给反馈。
     */
    fun checkUpdate(silent: Boolean = true) {
        if (_checkingUpdate.value) return
        viewModelScope.launch {
            _checkingUpdate.value = true
            try {
                val latest = updateChecker.latest(com.mindisle.app.data.update.UpdateChecker.REPO)
                if (latest == null) {
                    if (!silent) showToast("检查失败，请稍后重试")
                    return@launch
                }
                val newer = com.mindisle.app.data.update.UpdateChecker.isNewer(
                    latest = latest,
                    curVersion = BuildConfig.VERSION_NAME,
                    curBuild = BuildConfig.BUILD_NUMBER,
                )
                if (newer) {
                    _updateAvailable.value = latest
                } else if (!silent) {
                    showToast("已是最新版本 ${BuildConfig.VERSION_NAME}")
                }
            } finally {
                _checkingUpdate.value = false
            }
        }
    }

    fun dismissUpdate() { _updateAvailable.value = null }

    /** 启动时判断要不要展示引导：没看完过就展示 */
    fun maybeShowOnboarding() {
        viewModelScope.launch {
            if (!store.snapshot().settings.onboardingDone) {
                _showOnboarding.value = true
            }
        }
    }

    /** 结束引导（看完或跳过都算），之后不再自动弹出 */
    fun finishOnboarding() {
        _showOnboarding.value = false
        viewModelScope.launch {
            val cur = store.snapshot().settings
            if (!cur.onboardingDone) {
                store.saveSettings(cur.copy(onboardingDone = true))
            }
        }
    }

    /** 从设置页手动重看引导 */
    fun replayOnboarding() { _showOnboarding.value = true }

    /**
     * 回到前台时触发一次备份扫描同步。
     *
     * 内部有 30 分钟节流（见 ChatBackup.scanAndSync），
     * 所以频繁切前后台不会反复上传。
     */
    fun scanBackupOnForeground() {
        runCatching { backup.scanAndSync() }
    }

    fun showToast(msg: String) { _toast.value = msg }
    fun clearToast() { _toast.value = null }

    fun showError(msg: String) { _errorToast.value = msg }
    fun clearError() { _errorToast.value = null }

    // ---------------------------------------------------------------- 记忆

    /** 手动添加一条记忆（设置页）。auto = false，界面上标「手动」 */
    fun addMemory(category: String, content: String) = viewModelScope.launch {
        if (content.isBlank()) return@launch
        val added = memoryRepo.addManual(category, content)
        // 命中已有记录时不提示「已添加」，避免用户以为存了两条
        showToast(if (added) "已记住" else "这条已经记过了")
    }

    fun toggleMemory(id: String, enabled: Boolean) = viewModelScope.launch {
        memoryRepo.setEnabled(id, enabled)
    }

    fun updateMemory(id: String, content: String) = viewModelScope.launch {
        memoryRepo.updateContent(id, content)
        showToast("已保存")
    }

    fun deleteMemory(id: String) = viewModelScope.launch {
        memoryRepo.delete(id)
        showToast("已删除")
    }

    // ---------------------------------------------------------------- 打赏提醒

    /** 是否应弹出打赏提醒（由 UI 观察，弹完调 markRewardShown） */
    private val _showReward = MutableStateFlow(false)
    val showReward: StateFlow<Boolean> = _showReward.asStateFlow()

    /**
     * 一轮对话完成时调用。
     *
     * 规则：
     *  - 首次安装：完成第一轮对话就弹（让新用户知道可以支持一下）
     *  - 之后每天首次触发时随机抽一个 2–30 的阈值，当天累计轮数达到即弹一次
     *  - 当天已弹过则不再计数
     */
    fun onConversationRoundFinished() {
        viewModelScope.launch {
            val s = store.snapshot().settings
            if (!s.rewardEnabled) return@launch
            val today = todayKey()

            // 首次安装后的第一轮对话：直接弹，并初始化当天的状态
            if (s.rewardDateKey == 0) {
                store.saveSettings(
                    s.copy(
                        rewardDateKey = today,
                        rewardThreshold = (2..30).random(),
                        rewardRoundCount = 1,
                        rewardShownToday = true,
                    )
                )
                _showReward.value = true
                return@launch
            }

            // 跨天：重抽阈值并清零，这一轮也计入新的一天
            val base = if (s.rewardDateKey != today) {
                store.saveSettings(
                    s.copy(
                        rewardDateKey = today,
                        rewardThreshold = (2..30).random(),
                        rewardRoundCount = 0,
                        rewardShownToday = false,
                    )
                )
                store.snapshot().settings
            } else s

            if (base.rewardShownToday) return@launch

            val next = base.rewardRoundCount + 1
            val hit = next >= base.rewardThreshold.coerceAtLeast(2)
            store.saveSettings(
                base.copy(
                    rewardRoundCount = next,
                    rewardShownToday = hit,
                )
            )
            if (hit) _showReward.value = true
        }
    }

    fun markRewardShown() { _showReward.value = false }

    /** 关闭打赏提醒：当天不再弹 */
    fun dismissReward() {
        _showReward.value = false
        viewModelScope.launch {
            val s = store.snapshot().settings
            store.saveSettings(s.copy(rewardShownToday = true))
        }
    }

    private fun todayKey(): Int {
        val c = java.util.Calendar.getInstance()
        return c.get(java.util.Calendar.YEAR) * 10000 +
            (c.get(java.util.Calendar.MONTH) + 1) * 100 +
            c.get(java.util.Calendar.DAY_OF_MONTH)
    }

    // ---------------------------------------------------------------- 设置

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            val cur = store.snapshot()
            store.saveSettings(transform(cur.settings))
        }
    }

    // ---------------------------------------------------------------- 每日提醒

    /**
     * 开关每日提醒，并在设置**落盘之后**重排闹钟。
     *
     * 与 [setBackupEnabled] 同一个道理：不能写成
     * `updateSettings{...}; scheduleNext(...)`——updateSettings 是异步的，
     * 重排会读到还没更新的旧配置，结果「开关打开了但闹钟没排上」且不报错。
     */
    fun setReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val cur = store.snapshot().settings
            store.saveSettings(cur.copy(reminderEnabled = enabled))
            val latest = store.snapshot().settings
            if (enabled) {
                ReminderScheduler.ensureScheduled(getApplication(), latest)
            } else {
                ReminderScheduler.cancel(getApplication())
                ReminderNotifier.cancel(getApplication())
            }
        }
    }

    /** 改某个时段的开关或时刻，落盘后重排 */
    fun setReminderSlot(slot: ReminderSlot, enabled: Boolean, minute: Int? = null) {
        viewModelScope.launch {
            val cur = store.snapshot().settings
            val m = (minute ?: 0).coerceIn(0, 24 * 60 - 1)
            val next = when (slot) {
                ReminderSlot.MORNING -> cur.copy(
                    reminderMorningEnabled = enabled,
                    reminderMorningMinute = if (minute != null) m else cur.reminderMorningMinute,
                )
                ReminderSlot.NOON -> cur.copy(
                    reminderNoonEnabled = enabled,
                    reminderNoonMinute = if (minute != null) m else cur.reminderNoonMinute,
                )
                ReminderSlot.EVENING -> cur.copy(
                    reminderEveningEnabled = enabled,
                    reminderEveningMinute = if (minute != null) m else cur.reminderEveningMinute,
                )
            }
            store.saveSettings(next)
            ReminderScheduler.scheduleNext(getApplication(), store.snapshot().settings)
        }
    }

    /**
     * 回前台时重排闹钟（自愈）。
     *
     * 不做节流：排一个闹钟是毫秒级操作，而且用户可能刚在系统设置里
     * 改过权限或时间，每次回前台重排一遍是最省心的正确性保障。
     */
    fun refreshReminderSchedule() {
        viewModelScope.launch {
            runCatching {
                val s = store.snapshot().settings
                ReminderScheduler.ensureScheduled(getApplication(), s)
            }
        }
    }

    /** 用户被自动降频后点「恢复」，清掉降频标记并重排 */
    fun restoreReminderFromQuiet() {
        viewModelScope.launch {
            val cur = store.snapshot().settings
            store.saveSettings(cur.copy(reminderQuieted = false, reminderIgnoreStreak = 0))
            ReminderScheduler.scheduleNext(getApplication(), store.snapshot().settings)
            showToast("提醒已恢复")
        }
    }

    /**
     * 立即发一条测试提醒。
     *
     * 真机验证几乎只能靠这个按钮：等一个真实的早上 8:30 太慢，
     * 而闹钟在模拟器上又测不出厂商省电策略的真实表现。
     */
    fun sendTestReminder(slot: ReminderSlot = ReminderSlot.MORNING) {
        val (text, _) = ReminderCopy.pick(slot, -1)
        val ok = ReminderNotifier.notify(getApplication(), slot, text)
        showToast(
            if (ok) "已发送。没看到的话检查系统通知权限"
            else "没有通知权限，请先在系统设置里允许通知"
        )
    }

    /**
     * 下一个待触发时刻，给设置页展示「下次提醒：明天 08:30」。
     *
     * 不用 `store.snapshot()`（那是 suspend 的，UI 层调不了），
     * 直接读已经在内存里的 `root` StateFlow——设置页本来就是靠它渲染的，
     * 两者天然一致，也不会多一次磁盘 IO。
     */
    fun nextReminderAt(): Long? = runCatching {
        ReminderScheduler.nextTrigger(root.value.settings)?.atMillis
    }.getOrNull()

    /**
     * 开关备份，并在设置**落盘之后**触发同步。
     *
     * 不能写成 `updateSettings{...}; backup.syncNow()`：
     * updateSettings 是异步的，syncNow 会读到还没更新的 backupEnabled=false，
     * 结果就是「开关打开了但历史数据没开始补传」，而且不会报错。
     */
    fun setBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val cur = store.snapshot().settings
            store.saveSettings(cur.copy(backupEnabled = enabled))
            if (enabled) backup.syncNow()
        }
    }

    /**
     * 保存备份配置。
     *
     * Secret 只在用户真的填了新值时才覆盖——界面上留空表示「不修改」，
     * 避免用户改个桶名就把已存的 SK 清空。
     */
    fun saveBackupConfig(
        bucket: String,
        region: String,
        endpoint: String,
        ak: String,
        sk: String?,
    ) {
        viewModelScope.launch {
            val cur = store.snapshot().settings
            val enc = if (sk.isNullOrBlank()) cur.backupSkEnc else secrets.encrypt(sk)

            // 只有「桶 / 地域 / Endpoint」真的变了才需要重新全量扫一遍。
            // 否则用户每次点开对话框按保存都会触发一次全量回填，白跑一堆 HEAD 请求。
            val targetChanged = bucket.trim() != cur.effectiveBackupBucket ||
                region.trim() != cur.effectiveBackupRegion ||
                endpoint.trim() != cur.effectiveBackupEndpoint

            store.saveSettings(
                cur.copy(
                    backupBucket = bucket.trim(),
                    backupRegion = region.trim(),
                    backupEndpoint = endpoint.trim(),
                    backupAk = ak.trim(),
                    backupSkEnc = enc,
                    // 配置改了就清掉上次的测试结果，避免显示过期的「连接成功」
                    backupLastCheckError = "",
                    backupBackfillDone = if (targetChanged) false else cur.backupBackfillDone,
                )
            )
            // 设置已落盘后再触发，否则回填读到的还是旧配置
            backup.syncNow()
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
        // 先把备份标记发出去，再删库——顺序反了就查不到会话信息了
        runCatching { backup.enqueueDeleteConversation(id) }
        // 顺手清理这个会话生成的图片文件，否则删了会话图还占着磁盘
        runCatching { imageRepo.deleteWorksOfConversation(id) }
        repo.deleteConversation(id)
        showToast("已删除对话")
    }

    fun renameConversation(id: String, title: String) = viewModelScope.launch {
        repo.renameConversation(id, title)
    }

    /**
     * 从 [convId] 分叉出新会话并回调新 id（UI 据此跳转）。
     *
     * 失败时给明确提示而不是静默——用户点完「复制为新会话」什么都没发生，
     * 会以为是按钮坏了。
     */
    fun forkConversation(convId: String, fromMsgId: String, onCreated: (String) -> Unit) =
        viewModelScope.launch {
            val newId = runCatching { repo.forkConversation(convId, fromMsgId) }.getOrNull()
            if (newId == null) {
                showError("分叉失败，原消息可能已被删除")
                return@launch
            }
            // 备份不在这里特判：分支的后续消息会照常走 addMessage → 增量备份，
            // 复制出来的历史交给启动时的 scanAndSync 兜底（与导入会话的处理一致）
            onCreated(newId)
            showToast("已创建分支，之后两边独立")
        }

    /** 删除确认框用：这个会话派生出了几个分支 */
    suspend fun branchCountOf(convId: String): Int =
        runCatching { repo.branchCount(convId) }.getOrDefault(0)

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

    // ------------------------------------------------- 编辑页：草稿态模型检测

    /**
     * 检测一组「还没保存」的模型配置。
     *
     * 编辑服务商页面里，模型列表是本地草稿（rows），还没进 Store，
     * 所以直接构造临时 Provider 去探测。结果只回传给 UI，不落任何状态——
     * 用户可能取消保存，不该留下痕迹。
     *
     * @param onResult 每个模型探完回调一次 (modelId, Probe)
     */
    suspend fun probeDraftModels(
        protocol: String,
        baseUrl: String,
        apiKey: String,
        modelIds: List<String>,
        onResult: (String, com.mindisle.app.data.remote.ModelProbe.Probe) -> Unit,
    ) {
        if (baseUrl.isBlank() || apiKey.isBlank() || modelIds.isEmpty()) return

        // 用一个临时 Provider 承载协议/地址/额外头
        val temp = com.mindisle.app.data.model.Provider(
            id = "__draft__",
            name = "draft",
            protocol = protocol,
            baseUrl = baseUrl.trim(),
        )
        modelIds.forEachIndexed { idx, mid ->
            val probe = draftProbe.probe(temp, mid, apiKey)
            onResult(mid, probe)
            // 间隔一下，避免瞬时限流
            if (idx < modelIds.size - 1) kotlinx.coroutines.delay(300)
        }
    }

    fun maskKey(enc: String): String = secrets.mask(secrets.decrypt(enc))

    // ------------------------------------------------- 模型健康状态方法

    /** 手动触发全量检测（设置页按钮） */
    fun recheckAllModels() {
        viewModelScope.launch {
            showToast("正在检测模型可用性…")
            healthMonitor.checkAll()
            val blocked = modelHealth.value.values.count { it.isBlocked }
            showToast(if (blocked == 0) "所有模型均可用" else "$blocked 个模型不可用")
        }
    }

    /** 聊天报错时触发单模型检测 */
    fun checkModelOnChatError(providerId: String, modelId: String, errorMessage: String) {
        viewModelScope.launch {
            val provider = store.snapshot().providers.firstOrNull { it.id == providerId } ?: return@launch
            healthMonitor.checkOneOnError(provider, modelId, errorMessage)
        }
    }

    /** 查询某模型的上次检测时间（保存前判断是否超过 1 小时） */
    fun healthCheckedAt(providerId: String, modelId: String): Long =
        healthStore.get(providerId, modelId).checkedAt

    /**
     * 把编辑页的检测结果写进健康库。
     * 保存时调用，让刚测出的状态立刻反映到聊天页模型列表。
     */
    fun recordDraftHealth(providerId: String, results: Map<String, Pair<String, String>>) {
        if (results.isEmpty()) return
        viewModelScope.launch {
            results.forEach { (mid, pair) ->
                healthStore.put(
                    com.mindisle.app.data.health.ModelHealth(
                        key = healthStore.keyOf(providerId, mid),
                        status = pair.first,
                        message = pair.second,
                        checkedAt = System.currentTimeMillis(),
                    )
                )
            }
        }
    }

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

    // ---------------------------------------------------------------- 语音

    /** 按当前设置组装朗读参数 */
    fun speechConfig(): SpeechConfig {
        val s = root.value.settings
        return SpeechConfig(
            voice = Voices.byId(s.voiceId).voiceName,
            speed = s.voiceSpeed,
        )
    }

    /** 点气泡上的喇叭：整段朗读 */
    fun speakMessage(messageId: String, text: String) {
        if (_speakingId.value == messageId) {
            stopSpeaking()
            return
        }
        if (text.isBlank()) {
            showToast("这条消息没有可朗读的内容")
            return
        }
        _speakingId.value = messageId
        speech.speak(messageId, text, speechConfig())
    }

    fun stopSpeaking() {
        speech.cancel()
        _speakingId.value = null
        _previewingVoiceId.value = null
    }

    /** 设置页试听：播打包好的样音，不消耗接口 */
    fun previewVoice(voiceId: String) {
        // 再点一次同一个音色 = 停止
        if (_previewingVoiceId.value == voiceId) {
            stopSpeaking()
            return
        }
        val spec = Voices.byId(voiceId)
        val resId = voiceRawRes(spec.rawName)
        if (resId == 0) {
            showToast("该音色暂无试听样本")
            return
        }
        _speakingId.value = null
        _previewingVoiceId.value = voiceId
        speech.previewVoice(resId)
    }

    private fun voiceRawRes(name: String): Int = runCatching {
        getApplication<Application>().resources
            .getIdentifier(name, "raw", getApplication<Application>().packageName)
    }.getOrDefault(0)

    // ---------------------------------------------------------------- 生图

    /** 提交生图任务，立刻返回；真正执行在后台 */
    fun submitImageTask(req: com.mindisle.app.data.model.ImageGenRequest) {
        viewModelScope.launch {
            imageRepo.submit(req)
            // 记住本次选择，下次进来沿用
            store.saveSettings(
                store.snapshot().settings.copy(
                    imageLastSize = req.size,
                    imageLastGif = req.kind == com.mindisle.app.data.model.ImageGenRequest.KIND_GIF,
                    imageLastFrameMs = req.frameDurationMs,
                )
            )
            showToast("已挂起，可继续生成")
        }
    }

    fun cancelImageTask(id: String) {
        viewModelScope.launch {
            imageRepo.cancelTask(id)
            showToast("已取消该任务")
        }
    }

    fun deleteImageWork(id: String) {
        viewModelScope.launch {
            imageRepo.deleteWork(id)
            showToast("已删除")
        }
    }

    fun consumeImageFinished() = imageRepo.consumeFinished()

    /** 保存生图 API Key（加密存储） */
    fun saveImageApiKey(plain: String, baseUrl: String) {
        viewModelScope.launch {
            val enc = if (plain.isBlank()) "" else secrets.encrypt(plain)
            store.saveSettings(
                store.snapshot().settings.copy(
                    imageApiKeyEnc = enc,
                    imageBaseUrl = baseUrl.ifBlank { "https://uuapi.io/v1" },
                )
            )
            showToast(if (plain.isBlank()) "已清空生图 Key" else "已保存生图 API Key")
        }
    }

    /** 读出明文 Key 给设置面板回显（留空则返回空串） */
    fun imageApiKeyPlain(): String = runCatching {
        // 用 StateFlow 的当前值，避免在 Composable 里调用 suspend 的 snapshot()
        secrets.decrypt(root.value.settings.imageApiKeyEnc)
    }.getOrDefault("")

    companion object {
        const val PREVIEW_ID = "__preview__"
    }


    private suspend fun <T> withContextIO(block: suspend () -> T): T =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { block() }

    override fun onCleared() {
        speech.release()
        super.onCleared()
    }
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
