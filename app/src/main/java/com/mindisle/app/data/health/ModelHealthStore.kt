package com.mindisle.app.data.health

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 单个模型的健康状态。
 *
 * 之所以单独存而不写进 StoreRoot：
 * 巡检每小时跑一次，状态变化频繁，塞进主配置会频繁触发整份 JSON 落盘。
 */
@Serializable
data class ModelHealth(
    /** 复合键：providerId|modelId */
    val key: String,
    /** ok | unavailable | misconfigured | unknown */
    val status: String = STATUS_UNKNOWN,
    /** 失败原因（给用户看的一句话） */
    val message: String = "",
    /** 上次检测时间戳 */
    val checkedAt: Long = 0L,
    /** 连续失败次数，用于区分「偶发」与「确实挂了」 */
    val failStreak: Int = 0,
) {
    val isOk: Boolean get() = status == STATUS_OK
    val isUnavailable: Boolean get() = status == STATUS_UNAVAILABLE
    val isMisconfigured: Boolean get() = status == STATUS_MISCONFIGURED

    /**
     * 是否应当禁止选择。
     *
     * 关键设计：**连续失败 2 次才拦**。
     *
     * 中转站偶发 502 很常见，如果测一次挂了就永久标红，
     * 用户会觉得「明明能用却被禁了」。要求连续失败才拦，
     * 能过滤掉绝大多数瞬时抖动。
     *
     * 配置错误（401/403/404）例外——那是确定性问题，一次就拦。
     */
    val isBlocked: Boolean
        get() = isMisconfigured || (isUnavailable && failStreak >= 2)

    companion object {
        const val STATUS_UNKNOWN = "unknown"
        const val STATUS_OK = "ok"
        /** 上游故障：502/503/504、upstream_error、超时 */
        const val STATUS_UNAVAILABLE = "unavailable"
        /** 配置问题：401/403/模型不存在 —— 需要用户去改配置 */
        const val STATUS_MISCONFIGURED = "misconfigured"
    }
}

/**
 * 模型健康状态仓库。
 *
 * 存在 filesDir/model_health.json，进程内用 StateFlow 供 UI 订阅。
 * 用复合键 providerId|modelId 索引，因为同一个 modelId 可能挂在多个服务商下。
 */
class ModelHealthStore(context: Context) {

    private val file = File(context.filesDir, "model_health.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    private val _states = MutableStateFlow<Map<String, ModelHealth>>(emptyMap())
    val states: StateFlow<Map<String, ModelHealth>> = _states.asStateFlow()

    init {
        // 同步读一次，保证首帧就有数据
        runCatching {
            if (file.exists()) {
                val arr = json.decodeFromString(
                    ListSerializer(ModelHealth.serializer()),
                    file.readText()
                )
                _states.value = arr.associateBy { it.key }
            }
        }
    }

    fun keyOf(providerId: String, modelId: String) = keyOfStatic(providerId, modelId)

    fun get(providerId: String, modelId: String): ModelHealth =
        _states.value[keyOf(providerId, modelId)] ?: ModelHealth(keyOf(providerId, modelId))

    /** 写入一次检测结果 */
    suspend fun put(h: ModelHealth) = withContext(Dispatchers.IO) {
        val cur = _states.value[h.key]
        // 失败时累加 streak；成功则清零
        val merged = h.copy(
            failStreak = if (h.isOk) 0 else (cur?.failStreak ?: 0) + 1
        )
        _states.value = _states.value + (merged.key to merged)
        persist()
    }

    /** 只标记为不可用（不覆盖已有 streak 之外的字段由 put 处理） */
    suspend fun markUnavailable(providerId: String, modelId: String, message: String) {
        put(
            ModelHealth(
                key = keyOf(providerId, modelId),
                status = ModelHealth.STATUS_UNAVAILABLE,
                message = message,
                checkedAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun markOk(providerId: String, modelId: String) {
        put(
            ModelHealth(
                key = keyOf(providerId, modelId),
                status = ModelHealth.STATUS_OK,
                message = "",
                checkedAt = System.currentTimeMillis(),
            )
        )
    }

    /** 服务商被删除时清掉它的所有模型状态 */
    suspend fun removeProvider(providerId: String) = withContext(Dispatchers.IO) {
        val kept = _states.value.filterKeys { !it.startsWith("$providerId|") }
        if (kept.size != _states.value.size) {
            _states.value = kept
            persist()
        }
    }

    private fun persist() {
        runCatching {
            val arr: List<ModelHealth> = _states.value.values.toList()
            file.writeText(json.encodeToString(ListSerializer(ModelHealth.serializer()), arr))
        }
    }

    companion object {
        /** UI 侧没有 Store 实例时也能算 key */
        fun keyOfStatic(providerId: String, modelId: String) = "$providerId|$modelId"
    }
}
