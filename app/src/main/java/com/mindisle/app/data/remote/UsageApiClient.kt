package com.mindisle.app.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * uuapi 额度查询：`GET /v1/usage`。
 *
 * 实测返回（2026-12-05）：
 * ```
 * { "quota": { "limit": 0.5, "remaining": 0.26, "used": 0.24, "unit": "USD" },
 *   "remaining": 0.26, "unit": "USD", "isValid": true, "status": "active" }
 * ```
 * 注意 `remaining` 是**美元**，不是人民币。单次生图约 0.08 USD。
 */
class UsageApiClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Quota(
        val remaining: Double,
        val limit: Double,
        val used: Double,
        val unit: String,
        val valid: Boolean,
    )

    suspend fun fetch(baseUrl: String, apiKey: String): Result<Quota> = withContext(Dispatchers.IO) {
        runCatching {
            if (apiKey.isBlank()) throw IllegalStateException("还没填生图 API Key")

            val req = Request.Builder()
                .url(usageUrl(baseUrl))
                .addHeader("Authorization", "Bearer $apiKey")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(
                        if (resp.code == 401) "生图 API Key 无效" else "额度查询失败（HTTP ${resp.code}）"
                    )
                }
                parse(text)
            }
        }
    }

    private fun parse(text: String): Quota {
        val root = json.parseToJsonElement(text).jsonObject

        // 优先读 quota 对象，字段名有多种写法，逐个兜底
        val q = root["quota"] as? JsonObject
        fun num(vararg keys: String): Double? {
            keys.forEach { k ->
                (q?.get(k) ?: root[k])?.jsonPrimitive?.contentOrNull
                    ?.toDoubleOrNull()?.let { return it }
            }
            return null
        }
        fun str(vararg keys: String): String? {
            keys.forEach { k ->
                (q?.get(k) ?: root[k])?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() }?.let { return it }
            }
            return null
        }

        val remaining = num("remaining", "balance") ?: -1.0
        val limit = num("limit", "total") ?: 0.0
        val used = num("used", "spent") ?: (limit - remaining).coerceAtLeast(0.0)
        val unit = str("unit") ?: "USD"

        val valid = (root["isValid"] ?: root["is_active"] ?: root["status"])
            ?.jsonPrimitive?.contentOrNull
            ?.let { it != "false" && it != "inactive" && it != "disabled" }
            ?: true

        return Quota(remaining, limit, used, unit, valid)
    }

    /** /v1/usage 挂在根域上：把 baseUrl 末尾的 /v1 去掉再拼 */
    private fun usageUrl(baseUrl: String): String {
        val b = baseUrl.trim().trimEnd('/').removeSuffix("/v1")
        return "$b/v1/usage"
    }
}
