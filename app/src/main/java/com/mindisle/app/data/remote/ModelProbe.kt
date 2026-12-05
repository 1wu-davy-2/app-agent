package com.mindisle.app.data.remote

import com.mindisle.app.data.model.Provider
import com.mindisle.app.data.model.Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * 模型可用性探测：在「添加/编辑服务商」页面点「检测」时用。
 *
 * 发一句极短请求（"你好"，max_tokens=8），根据响应判定这个模型现在能不能用。
 * **只在用户主动点击时执行**，不做后台巡检、不记录状态、不在聊天界面标红——
 * 那套自动检测会误伤（中转偶发 502 就把模型永久标红），体验很差。
 *
 * ## 判定规则（关键：区分「上游挂了」和「配置错了」）
 *
 * | 情况 | 判定 |
 * |---|---|
 * | 200 且有内容 | 可用 |
 * | 502/503/504、upstream_error | 不可用（中转商到模型商之间断了）|
 * | 连接超时 | 不可用 |
 * | 401 / 403 / 404 | 配置错误（Key 无效、无权限、模型不存在）|
 * | 429 限流 | 可用（只是临时排队，模型本身在）|
 * | 400 参数错 | 可用（请求到达了模型商，链路是通的）|
 */
class ModelProbe(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** 探测结果。[status] 取 [STATUS_OK] / [STATUS_UNAVAILABLE] / [STATUS_MISCONFIGURED] */
    data class Probe(
        val status: String,
        val message: String,
    ) {
        val isOk: Boolean get() = status == STATUS_OK
    }

    /**
     * 对单个模型发一次最小请求。
     *
     * @param apiKey 明文 Key
     */
    suspend fun probe(
        provider: Provider,
        modelId: String,
        apiKey: String,
    ): Probe = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext Probe(STATUS_MISCONFIGURED, "没有填写 API Key")
        }

        val (url, body) = buildProbeRequest(provider, modelId)
        val rb = Request.Builder()
            .url(url)
            .post(body.toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json")

        when (provider.protocol) {
            Protocol.ANTHROPIC -> {
                rb.header("x-api-key", apiKey)
                rb.header("anthropic-version", "2023-06-01")
            }
            else -> rb.header("Authorization", "Bearer $apiKey")
        }
        provider.extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) rb.header(k, v) }

        try {
            client.newCall(rb.build()).execute().use { resp ->
                val text = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")

                if (resp.isSuccessful) {
                    // 200 还要确认真的有内容回来，避免上游返回空壳
                    return@withContext if (looksLikeValidReply(text)) {
                        Probe(STATUS_OK, "")
                    } else {
                        Probe(STATUS_UNAVAILABLE, "上游返回了空响应")
                    }
                }
                classifyHttpError(resp.code, text)
            }
        } catch (e: SocketTimeoutException) {
            Probe(STATUS_UNAVAILABLE, "连接超时，上游无响应")
        } catch (e: IOException) {
            Probe(STATUS_UNAVAILABLE, "网络错误：${e.message ?: "无法连接"}")
        } catch (e: Throwable) {
            Probe(STATUS_UNAVAILABLE, e.message ?: "检测失败")
        }
    }

    // ---------------------------------------------------------------- 内部

    private fun buildProbeRequest(provider: Provider, modelId: String): Pair<String, String> {
        val base = provider.baseUrl.trim().trimEnd('/')
        // 探测用的提示词：极短，几乎不消耗 token
        val prompt = "你好"

        return when (provider.protocol) {
            Protocol.ANTHROPIC -> {
                val url = if (base.endsWith("/v1")) "$base/messages" else "$base/v1/messages"
                val body = buildJsonObject {
                    put("model", modelId)
                    put("max_tokens", 8)
                    putJsonArray("messages") {
                        add(buildJsonObject {
                            put("role", "user")
                            put("content", prompt)
                        })
                    }
                }.toString()
                url to body
            }
            Protocol.RESPONSES -> {
                val url = if (base.endsWith("/v1")) "$base/responses" else "$base/v1/responses"
                val body = buildJsonObject {
                    put("model", modelId)
                    put("max_output_tokens", 8)
                    put("input", prompt)
                }.toString()
                url to body
            }
            else -> {
                val url = if (base.endsWith("/v1")) {
                    "$base/chat/completions"
                } else {
                    "$base/v1/chat/completions"
                }
                val body = buildJsonObject {
                    put("model", modelId)
                    put("max_tokens", 8)
                    // 不流式，探测要的是最终状态码
                    put("stream", false)
                    putJsonArray("messages") {
                        add(buildJsonObject {
                            put("role", "user")
                            put("content", prompt)
                        })
                    }
                }.toString()
                url to body
            }
        }
    }

    /** 200 时判断响应体里是否真有内容（防止上游返回 200 空壳） */
    private fun looksLikeValidReply(text: String): Boolean {
        if (text.isBlank()) return false
        return runCatching {
            val o = json.parseToJsonElement(text).jsonObject
            val hasError = o["error"] != null
            val hasPayload = o["choices"] != null || o["content"] != null || o["output"] != null
            !hasError && hasPayload
        }.getOrDefault(false)
    }

    private fun classifyHttpError(code: Int, body: String): Probe {
        val apiMsg = extractApiMessage(body)
        val lower = body.lowercase()

        // 上游链路故障：中转商到模型商之间的问题
        val upstreamBroken = code == 502 || code == 503 || code == 504 ||
            "upstream_error" in lower ||
            "upstream access forbidden" in lower ||
            ("upstream" in lower && "error" in lower)

        return when {
            upstreamBroken -> Probe(
                STATUS_UNAVAILABLE,
                "上游服务异常（HTTP $code）${apiMsg?.let { "：$it" } ?: ""}"
            )
            code == 401 -> Probe(STATUS_MISCONFIGURED, "API Key 无效或已过期")
            code == 403 -> Probe(STATUS_MISCONFIGURED, "该 Key 无此模型权限")
            code == 404 -> Probe(STATUS_MISCONFIGURED, "模型不存在或接口地址错误")
            // 429 限流：模型是好的，只是暂时排队
            code == 429 -> Probe(STATUS_OK, "")
            // 400 说明请求到达了模型商，链路通，参数问题不该算不可用
            code in 400..499 -> Probe(STATUS_OK, "")
            code in 500..599 -> Probe(
                STATUS_UNAVAILABLE,
                "服务端错误（HTTP $code）${apiMsg?.let { "：$it" } ?: ""}"
            )
            else -> Probe(STATUS_UNAVAILABLE, "未知错误（HTTP $code）")
        }
    }

    private fun extractApiMessage(body: String): String? = runCatching {
        val o = json.parseToJsonElement(body).jsonObject
        (o["error"] as? kotlinx.serialization.json.JsonObject)
            ?.get("message")?.jsonPrimitive?.contentOrNull
            ?: o["message"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()?.takeIf { it.isNotBlank() }?.take(120)

    companion object {
        const val STATUS_OK = "ok"
        const val STATUS_UNAVAILABLE = "unavailable"
        const val STATUS_MISCONFIGURED = "misconfigured"

        /**
         * 从聊天失败的报错文本判断是否属于「模型不可用」。
         *
         * 用于决定聊天出错后要不要触发一次即时检测——
         * 只有上游链路问题才值得测，参数错误/额度不足测了也没意义。
         */
        fun isUnavailableError(message: String): Boolean {
            val m = message.lowercase()
            return "502" in m || "503" in m || "504" in m ||
                "upstream_error" in m ||
                "upstream access forbidden" in m ||
                "服务端错误" in m ||
                "上游" in m ||
                "连接超时" in m ||
                "网络连接失败" in m
        }
    }
}
