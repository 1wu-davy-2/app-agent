package com.mindisle.app.data.health

import com.mindisle.app.data.model.Provider
import com.mindisle.app.data.model.StoreRoot
import com.mindisle.app.data.secure.SecretBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 模型健康检测调度器。
 *
 * ## 为什么不做事后巡检
 *
 * 之前版本每小时自动巡检一轮，会把偶发 502 的模型永久标红，
 * 用户会觉得「明明能用却被禁了」。现在改为**只在有意义的时机检测**：
 *
 * 1. **App 启动后**：跑一次全量，让用户立刻知道哪些挂了
 * 2. **手动触发**：设置页「立即检测」
 * 3. **聊天报错时**：只测报错的那一个
 * 4. **编辑服务商保存前**：测没测过或超过 1 小时的
 *
 * 而且判定上加了一层：**连续失败 2 次才算不可用**（见 [ModelHealth.isBlocked]），
 * 单次抖动不会拦人。
 */
class ModelHealthMonitor(
    private val store: ModelHealthStore,
    private val probe: com.mindisle.app.data.remote.ModelProbe,
    private val secrets: SecretBox,
    private val readRoot: suspend () -> StoreRoot,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    /** 是否正在检测，UI 可显示进度 */
    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking.asStateFlow()

    /**
     * 启动后检测一次全量。
     *
     * 只跑一次，不循环——避免常驻后台耗电，也避免把偶发故障固化。
     */
    fun startOnce() {
        scope.launch {
            // 等 3 秒，避开首屏渲染和初始化高峰
            delay(3_000)
            runCatching { checkAll() }
        }
    }

    /** 全量检测：所有启用的模型，串行执行 */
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
                // 间隔 300ms，避免瞬时限流把结果打成「不可用」
                if (idx < targets.size - 1) delay(300)
            }
        } finally {
            _checking.value = false
        }
    }

    /**
     * 聊天报错时触发单模型检测。
     *
     * 只有错误看起来是「上游不可用」才测，避免参数错误、
     * 额度不足这类问题也去探一遍（那些不是模型挂了）。
     */
    suspend fun checkOneOnError(
        provider: Provider,
        modelId: String,
        errorMessage: String,
    ) {
        if (!com.mindisle.app.data.remote.ModelProbe.isUnavailableError(errorMessage)) return
        runCatching { checkOne(provider, modelId) }
    }

    /** 探测单个模型并落库 */
    suspend fun checkOne(provider: Provider, modelId: String) {
        val key = secrets.decrypt(provider.apiKeyEnc)
        val result = probe.probe(provider, modelId, key)
        store.put(
            ModelHealth(
                key = store.keyOf(provider.id, modelId),
                status = result.status,
                message = result.message,
                checkedAt = System.currentTimeMillis(),
            )
        )
    }

    companion object {
        /** 检测结果的有效期：超过 1 小时视为过期，保存前需要重测 */
        const val VALID_MS = 60L * 60L * 1000L
    }
}
