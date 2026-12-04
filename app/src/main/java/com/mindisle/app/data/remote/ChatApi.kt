package com.mindisle.app.data.remote

import com.mindisle.app.data.model.ChatRequest
import com.mindisle.app.data.model.ChatTurn
import com.mindisle.app.data.model.Protocol
import com.mindisle.app.data.model.StreamEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.util.concurrent.TimeUnit

class ChatApi(
    private val client: OkHttpClient = defaultClient()
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)   // SSE 长连接不超时
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    // ---------------------------------------------------------------- 模型列表

    /** 拉取模型列表，返回 model id 列表 */
    fun listModels(protocol: String, baseUrl: String, apiKey: String): Result<List<String>> =
        runCatching {
            val url = when (protocol) {
                Protocol.ANTHROPIC -> join(baseUrl, "/v1/models")
                else -> join(baseUrl, "/v1/models")
            }
            val reqBuilder = Request.Builder().url(url).get()
            when (protocol) {
                Protocol.ANTHROPIC -> {
                    reqBuilder.header("x-api-key", apiKey)
                    reqBuilder.header("anthropic-version", "2023-06-01")
                }
                else -> reqBuilder.header("Authorization", "Bearer $apiKey")
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IOException(friendlyHttp(resp.code, body))
                parseModelIds(body, protocol)
            }
        }

    private fun parseModelIds(body: String, protocol: String): List<String> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw IOException("返回内容不是合法 JSON，请检查 Base URL")
        val arr: JsonArray = (root["data"] as? JsonArray)
            ?: (root["models"] as? JsonArray)
            ?: throw IOException("响应中没有 data/models 字段")
        val ids = arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNullSafe()
                ?: obj["name"]?.jsonPrimitive?.contentOrNullSafe()
            val display = obj["display_name"]?.jsonPrimitive?.contentOrNullSafe()
            if (id.isNullOrBlank()) null else (if (display.isNullOrBlank()) id else "$id|$display")
        }
        if (ids.isEmpty()) throw IOException("模型列表为空")
        return ids
    }

    // ---------------------------------------------------------------- 对话流

    fun stream(req: ChatRequest): Flow<StreamEvent> = callbackFlow {
        val bodyJson = when (req.protocol) {
            Protocol.ANTHROPIC -> anthropicBody(req)
            else -> openAiBody(req)
        }
        val url = when (req.protocol) {
            Protocol.ANTHROPIC -> join(req.baseUrl, "/v1/messages")
            else -> join(req.baseUrl, "/v1/chat/completions")
        }

        val rb = Request.Builder()
            .url(url)
            .post(bodyJson.toRequestBody("application/json".toMediaType()))
            .header("Accept", "text/event-stream")

        when (req.protocol) {
            Protocol.ANTHROPIC -> {
                rb.header("x-api-key", req.apiKey)
                rb.header("anthropic-version", "2023-06-01")
            }
            else -> rb.header("Authorization", "Bearer ${req.apiKey}")
        }
        req.extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) rb.header(k, v) }

        var finished = false
        var promptTokens = 0
        var completionTokens = 0

        val listener = object : EventSourceListener() {
            override fun onEvent(es: EventSource, id: String?, type: String?, data: String) {
                if (data.isBlank() || data == "[DONE]") {
                    if (data == "[DONE]") {
                        if (!finished) {
                            finished = true
                            trySend(StreamEvent.Usage(promptTokens, completionTokens))
                            trySend(StreamEvent.Completed)
                        }
                        close()
                    }
                    return
                }
                runCatching {
                    val obj = json.parseToJsonElement(data).jsonObject
                    // 错误事件
                    (obj["error"] as? JsonObject)?.let { err ->
                        val msg = err["message"]?.jsonPrimitive?.contentOrNullSafe() ?: "服务返回错误"
                        if (!finished) {
                            finished = true
                            trySend(StreamEvent.Failed(msg))
                            close()
                        }
                        return
                    }
                    if (req.protocol == Protocol.ANTHROPIC) handleAnthropic(obj) { ev -> trySend(ev) }
                    else handleOpenAi(obj) { ev -> trySend(ev) }

                    // usage 提取
                    (obj["usage"] as? JsonObject)?.let { u ->
                        u["prompt_tokens"]?.jsonPrimitive?.contentOrNullSafe()?.toIntOrNull()?.let { promptTokens = it }
                        u["completion_tokens"]?.jsonPrimitive?.contentOrNullSafe()?.toIntOrNull()?.let { completionTokens = it }
                        u["input_tokens"]?.jsonPrimitive?.contentOrNullSafe()?.toIntOrNull()?.let { promptTokens = it }
                        u["output_tokens"]?.jsonPrimitive?.contentOrNullSafe()?.toIntOrNull()?.let { completionTokens = it }
                    }
                    // 完成信号
                    val done = obj["type"]?.jsonPrimitive?.contentOrNullSafe() == "message_stop" ||
                        (obj["choices"] as? JsonArray)?.any {
                            (it as? JsonObject)?.get("finish_reason")?.jsonPrimitive?.contentOrNullSafe() != null
                        } == true
                    if (done && !finished) {
                        finished = true
                        trySend(StreamEvent.Usage(promptTokens, completionTokens))
                        trySend(StreamEvent.Completed)
                        close()
                    }
                }
            }

            override fun onClosed(es: EventSource) {
                if (!finished) {
                    finished = true
                    trySend(StreamEvent.Usage(promptTokens, completionTokens))
                    trySend(StreamEvent.Completed)
                }
                close()
            }

            override fun onFailure(es: EventSource, t: Throwable?, response: Response?) {
                if (finished) { close(); return }
                finished = true
                val msg = when {
                    response != null -> {
                        val errBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                        friendlyHttp(response.code, errBody)
                    }
                    t is IOException -> "网络连接失败：${t.message ?: "请检查网络或 Base URL"}"
                    else -> t?.message ?: "未知错误"
                }
                trySend(StreamEvent.Failed(msg))
                close()
            }
        }

        val source = EventSources.createFactory(client).newEventSource(rb.build(), listener)
        awaitClose { source.cancel() }
    }.flowOn(Dispatchers.IO)

    // ---------------------------------------------------------------- 协议解析

    private inline fun handleOpenAi(obj: JsonObject, emit: (StreamEvent) -> Unit) {
        val choices = obj["choices"] as? JsonArray ?: return
        for (c in choices) {
            val co = c as? JsonObject ?: continue
            val delta = co["delta"] as? JsonObject ?: co["message"] as? JsonObject
            if (delta != null) {
                delta["content"]?.let { el ->
                    val text = when (el) {
                        is JsonArray -> el.mapNotNull { part ->
                            (part as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNullSafe()
                        }.joinToString("")
                        else -> el.jsonPrimitive.contentOrNullSafe().orEmpty()
                    }
                    if (text.isNotEmpty()) emit(StreamEvent.Delta(text))
                }
                delta["reasoning_content"]?.jsonPrimitive?.contentOrNullSafe()?.let {
                    if (it.isNotEmpty()) emit(StreamEvent.Reasoning(it))
                }
                delta["reasoning"]?.jsonPrimitive?.contentOrNullSafe()?.let {
                    if (it.isNotEmpty()) emit(StreamEvent.Reasoning(it))
                }
            }
        }
    }

    private inline fun handleAnthropic(obj: JsonObject, emit: (StreamEvent) -> Unit) {
        when (obj["type"]?.jsonPrimitive?.contentOrNullSafe()) {
            "content_block_delta" -> {
                val delta = obj["delta"] as? JsonObject ?: return
                when (delta["type"]?.jsonPrimitive?.contentOrNullSafe()) {
                    "text_delta" -> delta["text"]?.jsonPrimitive?.contentOrNullSafe()?.let {
                        if (it.isNotEmpty()) emit(StreamEvent.Delta(it))
                    }
                    "thinking_delta" -> delta["thinking"]?.jsonPrimitive?.contentOrNullSafe()?.let {
                        if (it.isNotEmpty()) emit(StreamEvent.Reasoning(it))
                    }
                }
            }
            "content_block_start" -> {
                val block = obj["content_block"] as? JsonObject ?: return
                if (block["type"]?.jsonPrimitive?.contentOrNullSafe() == "text") {
                    block["text"]?.jsonPrimitive?.contentOrNullSafe()?.let {
                        if (it.isNotEmpty()) emit(StreamEvent.Delta(it))
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- 请求体

    private fun openAiBody(req: ChatRequest): String = buildJsonObject {
        put("model", req.model)
        put("stream", true)
        put("temperature", req.temperature)
        put("top_p", req.topP)
        put("max_tokens", req.maxTokens)
        putJsonObject("stream_options") { put("include_usage", true) }
        putJsonArray("messages") {
            if (req.system.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", req.system)
                })
            }
            req.turns.forEach { t ->
                add(buildJsonObject {
                    put("role", t.role)
                    put("content", t.content)
                })
            }
        }
    }.toString()

    private fun anthropicBody(req: ChatRequest): String = buildJsonObject {
        put("model", req.model)
        put("stream", true)
        put("max_tokens", req.maxTokens)
        put("temperature", req.temperature)
        put("top_p", req.topP)
        if (req.system.isNotBlank()) put("system", req.system)
        putJsonArray("messages") {
            req.turns.filter { it.role != "system" }.forEach { t ->
                add(buildJsonObject {
                    put("role", if (t.role == "assistant") "assistant" else "user")
                    put("content", t.content)
                })
            }
        }
    }.toString()

    // ---------------------------------------------------------------- 工具

    private fun join(base: String, path: String): String {
        var b = base.trim().removeSuffix("/")
        // 用户可能直接贴了完整 endpoint
        if (b.endsWith("/v1/chat/completions")) b = b.removeSuffix("/v1/chat/completions")
        if (b.endsWith("/v1/messages")) b = b.removeSuffix("/v1/messages")
        if (b.endsWith("/v1")) b = b.removeSuffix("/v1")
        return b + path
    }

    private fun friendlyHttp(code: Int, body: String): String {
        val snippet = body.take(300).replace("\n", " ")
        val hint = when (code) {
            401 -> "API Key 无效或已过期"
            403 -> "无访问权限（可能 Key 未开通该模型）"
            404 -> "接口地址不存在，请检查 Base URL 是否包含 /v1"
            413 -> "上下文过长，请缩短对话或换大窗口模型"
            429 -> "请求过于频繁 / 额度不足"
            in 500..599 -> "服务端错误，稍后重试"
            else -> "请求失败"
        }
        return "$hint（HTTP $code）${if (snippet.isNotBlank()) " · $snippet" else ""}"
    }
}

internal fun kotlinx.serialization.json.JsonPrimitive.contentOrNullSafe(): String? =
    if (this is kotlinx.serialization.json.JsonNull) null else content
