package com.mindisle.app.data.health

import com.mindisle.app.data.model.Provider
import com.mindisle.app.data.model.StoreRoot
import com.mindisle.app.data.secure.SecretBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 模型健康巡检调度器。
 *
 * 三个触发时机：
 * 1. **启动时**：App 打开后跑一次，让用户立刻看到哪些模型挂了
 * 2. **定时**：每 [INTERVAL_MS]（1 小时）跑一次
 * 3. **聊天异常**：某个模型在对话中报错，单独探测它一次
 *
 * 巡检是串行的（[mutex]），避免同时发几十个请求把中转打爆。
 */
class ModelHealthMonitor(
    private val store: ModelHealthStore,
    private val checker: ModelHealthChecker,
    private val secrets: SecretBox,
    private val readRoot: suspend () -> StoreRoot,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    /** 是否正在巡检，UI 可显示进度 */
    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    private var loopJob: Job? = null

    /** 启动常驻巡检循环：先立刻跑一次，之后每小时一次 */
    fun start() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            // 启动后稍等 2 秒，避开首屏渲染高峰
            delay(2_000)
            while (true) {
                runCatching { checkAll() }
                delay(INTERVAL_MS)
            }
        }
    }

    fun stop() {
        loopJob?.cancel()
        loopJob = null
    }

    /**
     * 全量巡检：所有启用的模型。
     * 串行执行，每个之间留一点间隔，避免瞬时限流。
     */
    suspend fun checkAll() = mutex.withLock {
        val root = readRoot()
        val targets = root.providers.flatMap { p ->
            p.models.filter { it.enabled }.map { p to it.modelId }
        }
        if (targets.isEmpty()) return@withLock

        _checking.value = true
        try {
            targets.forEachIndexed { idx, (provider, modelId) ->
                runCatching { checkOne(provider, modelId) }
                // 每个之间歇 300ms，别把中转打爆
                if (idx < targets.size - 1) delay(300)
            }
        } finally {
            _checking.value = false
        }
    }

    /**
     * 单模型即时检测。聊天里报错时调用。
     *
     * @param onlyIfUnavailableError 只有错误看起来是「上游不可用」才检测，
     *   避免参数错误、额度不足也去探一遍
     */
    suspend fun checkOneOnError(
        provider: Provider,
        modelId: String,
        errorMessage: String,
    ) {
        if (!ModelHealthChecker.isUnavailableError(errorMessage)) return
        runCatching { checkOne(provider, modelId) }
    }

    /** 探测单个模型并落库 */
    suspend fun checkOne(provider: Provider, modelId: String) {
        val key = secrets.decrypt(provider.apiKeyEnc)
        val probe = checker.probe(provider, modelId, key)
        store.put(
            ModelHealth(
                key = store.keyOf(provider.id, modelId),
                status = probe.status,
                message = probe.message,
                checkedAt = System.currentTimeMillis(),
            )
        )
    }

    companion object {
        /** 巡检周期：1 小时 */
        const val INTERVAL_MS = 60L * 60L * 1000L
    }
}
