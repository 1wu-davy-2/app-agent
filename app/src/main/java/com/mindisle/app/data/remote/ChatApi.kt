package com.mindisle.app.data.remote

import com.mindisle.app.data.model.ChatRequest
import com.mindisle.app.data.model.ChatTurn
import com.mindisle.app.data.model.ImagePart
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
import kotlinx.serialization.json.JsonPrimitive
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
            // 三种协议都通过 /v1/models 拉取模型列表
            val url = join(baseUrl, "/v1/models")
            val reqBuilder = Request.Builder().url(url).get()
            when (protocol) {
                Protocol.ANTHROPIC -> {
                    reqBuilder.header("x-api-key", apiKey)
                    reqBuilder.header("anthropic-version", "2023-06-01")
                }
                // OPENAI / RESPONSES 均用 Bearer 认证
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
            Protocol.RESPONSES -> responsesBody(req)
            else -> openAiBody(req)
        }
        val url = when (req.protocol) {
            Protocol.ANTHROPIC -> join(req.baseUrl, "/v1/messages")
            Protocol.RESPONSES -> join(req.baseUrl, "/v1/responses")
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
            // OPENAI / RESPONSES 都使用 Bearer
            else -> rb.header("Authorization", "Bearer ${req.apiKey}")
        }
        req.extraHeaders.forEach { (k, v) -> if (k.isNotBlank()) rb.header(k, v) }

        var finished = false
        var promptTokens = 0
        var completionTokens = 0
        // 工具调用累积器：分片到达，流结束统一发出
        val toolAcc = ChatTools.Accumulator()
        // 流结束时把累积到的工具调用一次性发出（空则不发）
        val emitToolCalls = {
            if (!toolAcc.isEmpty()) {
                val calls = toolAcc.finish()
                if (calls.isNotEmpty()) trySend(StreamEvent.ToolCalls(calls))
            }
        }

        val listener = object : EventSourceListener() {
            override fun onEvent(es: EventSource, id: String?, type: String?, data: String) {
                if (data.isBlank()) return
                if (data == "[DONE]") {
                    if (!finished) {
                        finished = true
                        emitToolCalls()
                        trySend(StreamEvent.Usage(promptTokens, completionTokens))
                        trySend(StreamEvent.Completed)
                    }
                    close()
                    return
                }
                runCatching {
                    val obj = json.parseToJsonElement(data).jsonObject
                    // 少数中转站把事件名放在 SSE 的 event 字段，JSON 内未必带 type
                    val eventType = obj["type"]?.jsonPrimitive?.contentOrNullSafe() ?: type

                    // 错误事件：error / response.failed（error 可能在 response 嵌套里）
                    val errMsg = errorMessage(obj)
                    if (errMsg != null || eventType == "error" || eventType == "response.failed") {
                        if (!finished) {
                            finished = true
                            trySend(StreamEvent.Failed(errMsg ?: "服务返回错误"))
                        }
                        close()
                        return
                    }

                    // 工具调用分片：先累积，不立刻发出
                    runCatching {
                        when (req.protocol) {
                            Protocol.ANTHROPIC -> accumulateAnthropicTool(obj, toolAcc)
                            Protocol.RESPONSES -> accumulateResponsesTool(obj, eventType, toolAcc)
                            else -> (obj["choices"] as? JsonArray)?.forEach { c ->
                                (c as? JsonObject)?.let { co ->
                                    (co["delta"] as? JsonObject)?.let { toolAcc.addOpenAiDelta(it) }
                                }
                            }
                        }
                    }

                    when (req.protocol) {
                        Protocol.ANTHROPIC -> handleAnthropic(obj) { ev -> trySend(ev) }
                        Protocol.RESPONSES -> handleResponses(obj, eventType) { ev -> trySend(ev) }
                        else -> handleOpenAi(obj) { ev -> trySend(ev) }
                    }

                    // usage 提取：Responses API 放在 response.usage 里
                    val usageObj = (obj["usage"] as? JsonObject)
                        ?: (obj["response"] as? JsonObject)?.get("usage") as? JsonObject
                    usageObj?.let { u ->
                        u["prompt_tokens"]?.jsonPrimitive?.contentOrNullSafe()?.toIntOrNull()?.let { promptTokens = it }
                        u["completion_tokens"]?.jsonPrimitive?.contentOrNullSafe()?.toIntOrNull()?.let { completionTokens = it }
                        u["input_tokens"]?.jsonPrimitive?.contentOrNullSafe()?.toIntOrNull()?.let { promptTokens = it }
                        u["output_tokens"]?.jsonPrimitive?.contentOrNullSafe()?.toIntOrNull()?.let { completionTokens = it }
                    }

                    // 完成信号：Responses API 用 response.completed
                    val done = eventType == "message_stop" ||
                        eventType == "response.completed" ||
                        (obj["choices"] as? JsonArray)?.any {
                            (it as? JsonObject)?.get("finish_reason")?.jsonPrimitive?.contentOrNullSafe() != null
                        } == true
                    if (done && !finished) {
                        finished = true
                        emitToolCalls()
                        trySend(StreamEvent.Usage(promptTokens, completionTokens))
                        trySend(StreamEvent.Completed)
                        close()
                    }
                }
            }

            override fun onClosed(es: EventSource) {
                if (!finished) {
                    finished = true
                    emitToolCalls()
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

    // ---------------------------------------------------------------- 工具累积

    /** Anthropic: content_block_start(tool_use) + input_json_delta */
    private fun accumulateAnthropicTool(obj: JsonObject, acc: ChatTools.Accumulator) {
        when (obj["type"]?.jsonPrimitive?.contentOrNullSafe()) {
            "content_block_start" -> {
                val block = obj["content_block"] as? JsonObject ?: return
                if (block["type"]?.jsonPrimitive?.contentOrNullSafe() != "tool_use") return
                val id = block["id"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
                val name = block["name"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
                val input = block["input"] as? JsonObject
                acc.startAnthropicBlock(id, name, input)
            }
            "content_block_delta" -> {
                val delta = obj["delta"] as? JsonObject ?: return
                if (delta["type"]?.jsonPrimitive?.contentOrNullSafe() != "input_json_delta") return
                val partial = delta["partial_json"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
                val idx = obj["index"]?.jsonPrimitive?.contentOrNullSafe()?.toIntOrNull() ?: 0
                acc.appendAnthropicJson(idx, partial)
            }
        }
    }

    /** Responses API: function_call_arguments.delta */
    private fun accumulateResponsesTool(
        obj: JsonObject,
        eventType: String?,
        acc: ChatTools.Accumulator,
    ) {
        when (eventType) {
            "response.output_item.added" -> {
                val item = obj["item"] as? JsonObject ?: return
                if (item["type"]?.jsonPrimitive?.contentOrNullSafe() != "function_call") return
                val id = item["id"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
                val name = item["name"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
                acc.appendResponsesDelta(id, name, "")
            }
            "response.function_call_arguments.delta" -> {
                val id = obj["item_id"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
                val partial = obj["delta"]?.jsonPrimitive?.contentOrNullSafe().orEmpty()
                acc.appendResponsesDelta(id, null, partial)
            }
        }
    }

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

    /** Responses API 流式事件：文本走 delta，推理走 reasoning delta */
    private inline fun handleResponses(
        obj: JsonObject,
        eventType: String?,
        emit: (StreamEvent) -> Unit,
    ) {
        when (eventType) {
            "response.output_text.delta" -> {
                obj["delta"]?.jsonPrimitive?.contentOrNullSafe()?.let {
                    if (it.isNotEmpty()) emit(StreamEvent.Delta(it))
                }
            }
            "response.reasoning_summary_text.delta", "response.reasoning.delta", "response.reasoning_text.delta" -> {
                obj["delta"]?.jsonPrimitive?.contentOrNullSafe()?.let {
                    if (it.isNotEmpty()) emit(StreamEvent.Reasoning(it))
                }
            }
        }
    }

    // ---------------------------------------------------------------- 请求体

    /**
     * 图片只附加到「最后一条 user 消息」上，历史消息一律保持纯文本字符串。
     * req.images 为空时下面三个函数产出与原来完全一致（纯字符串 content）。
     */

    /** OpenAI chat/completions 的图文数组：text + image_url(data URI) */
    private fun openAiVisionContent(text: String, images: List<ImagePart>): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("type", "text")
            put("text", text)
        })
        images.forEach { img ->
            add(buildJsonObject {
                put("type", "image_url")
                putJsonObject("image_url") {
                    put("url", "data:${img.mimeType};base64,${img.base64}")
                }
            })
        }
    }

    /** Responses API 的图文数组：input_text + input_image */
    private fun responsesVisionContent(text: String, images: List<ImagePart>): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("type", "input_text")
            put("text", text)
        })
        images.forEach { img ->
            add(buildJsonObject {
                put("type", "input_image")
                put("image_url", "data:${img.mimeType};base64,${img.base64}")
            })
        }
    }

    /** Anthropic 的图文数组：text + image(base64 source) */
    private fun anthropicVisionContent(text: String, images: List<ImagePart>): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("type", "text")
            put("text", text)
        })
        images.forEach { img ->
            add(buildJsonObject {
                put("type", "image")
                putJsonObject("source") {
                    put("type", "base64")
                    put("media_type", img.mimeType)
                    put("data", img.base64)
                }
            })
        }
    }

    private fun openAiBody(req: ChatRequest): String = buildJsonObject {
        val fmt = req.toolFormat
        put("model", req.model)
        put("stream", true)
        put("temperature", req.temperature)
        put("top_p", req.topP)
        put("max_tokens", req.maxTokens)
        // stream_options 在部分网关与 tools 冲突，按档位决定是否发送
        if (!req.anyToolEnabled || fmt.sendStreamOptions) {
            putJsonObject("stream_options") { put("include_usage", true) }
        }
        // 注入工具声明：生图 + 记忆，两者独立开关
        if (req.anyToolEnabled) {
            put("tools", ChatTools.tools(fmt, req.enableImageTool, req.enableMemoryTool))
            // tool_choice 很多网关「接受 tools 但拒绝 tool_choice」，按档位决定
            if (fmt.sendToolChoice) put("tool_choice", "auto")
            // DeepSeek V4 默认开思考模式，思考模式下 tool_choice 会 400，
            // 官方解法是显式关闭思考模式
            if (fmt.disableThinking) {
                putJsonObject("thinking") { put("type", "disabled") }
            }
        }
        putJsonArray("messages") {
            if (req.system.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", req.system)
                })
            }
            val lastUser = if (req.images.isEmpty()) -1
            else req.turns.indexOfLast { it.role == "user" }
            req.turns.forEachIndexed { i, t ->
                add(buildJsonObject {
                    put("role", t.role)
                    if (i == lastUser) put("content", openAiVisionContent(t.content, req.images))
                    else put("content", t.content)
                    // 带 tools 时必须回传 reasoning_content，否则 DeepSeek 返回 400。
                    // 不带 tools 时传了会被忽略，所以只在启用工具时发送。
                    if (req.anyToolEnabled && t.role == "assistant" &&
                        t.reasoningContent.isNotBlank()
                    ) {
                        put("reasoning_content", t.reasoningContent)
                    }
                })
            }
        }
    }.toString()

    /** Responses API：system 放进 instructions，history 的 user/assistant content 直接用字符串 */
    private fun responsesBody(req: ChatRequest): String = buildJsonObject {
        put("model", req.model)
        put("stream", true)
        putJsonArray("input") {
            val roleOf: (ChatTurn) -> String = { if (it.role == "assistant") "assistant" else "user" }
            val lastUser = if (req.images.isEmpty()) -1
            else req.turns.indexOfLast { roleOf(it) == "user" }
            req.turns.forEachIndexed { i, t ->
                add(buildJsonObject {
                    put("role", roleOf(t))
                    if (i == lastUser) put("content", responsesVisionContent(t.content, req.images))
                    else put("content", t.content)
                    if (req.anyToolEnabled && t.role == "assistant" &&
                        t.reasoningContent.isNotBlank()
                    ) {
                        put("reasoning_content", t.reasoningContent)
                    }
                })
            }
        }
        if (req.system.isNotBlank()) put("instructions", req.system)
        put("max_output_tokens", req.maxTokens)
        put("temperature", req.temperature)
        put("top_p", req.topP)
        if (req.anyToolEnabled) {
            put("tools", ChatTools.tools(req.toolFormat, req.enableImageTool, req.enableMemoryTool))
            if (req.toolFormat.sendToolChoice) put("tool_choice", "auto")
        }
    }.toString()

    private fun anthropicBody(req: ChatRequest): String = buildJsonObject {
        put("model", req.model)
        put("stream", true)
        put("max_tokens", req.maxTokens)
        put("temperature", req.temperature)
        put("top_p", req.topP)
        if (req.system.isNotBlank()) put("system", req.system)
        if (req.anyToolEnabled) {
            put("tools", ChatTools.tools(req.toolFormat, req.enableImageTool, req.enableMemoryTool))
            if (req.toolFormat.sendToolChoice) {
                putJsonObject("tool_choice") { put("type", "auto") }
            }
        }
        putJsonArray("messages") {
            val turns = req.turns.filter { it.role != "system" }
            val roleOf: (ChatTurn) -> String = { if (it.role == "assistant") "assistant" else "user" }
            val lastUser = if (req.images.isEmpty()) -1
            else turns.indexOfLast { roleOf(it) == "user" }
            turns.forEachIndexed { i, t ->
                add(buildJsonObject {
                    put("role", roleOf(t))
                    if (i == lastUser) {
                        put("content", anthropicVisionContent(t.content, req.images))
                    } else if (req.anyToolEnabled && t.role == "assistant" &&
                        t.reasoningContent.isNotBlank()
                    ) {
                        // Anthropic 的思维链是 content 数组里的 thinking 块，
                        // 不能像 OpenAI 那样平铺成 reasoning_content
                        put("content", buildJsonArray {
                            add(buildJsonObject {
                                put("type", "thinking")
                                put("thinking", t.reasoningContent)
                            })
                            add(buildJsonObject {
                                put("type", "text")
                                put("text", t.content)
                            })
                        })
                    } else {
                        put("content", t.content)
                    }
                })
            }
        }
    }.toString()

    // ---------------------------------------------------------------- 工具

    /** 兼容 error / response.failed：error 可能在顶层，也可能嵌在 response 里 */
    private fun errorMessage(obj: JsonObject): String? {
        val errEl = obj["error"] ?: (obj["response"] as? JsonObject)?.get("error")
        val fromError = when (errEl) {
            is JsonObject -> errEl["message"]?.jsonPrimitive?.contentOrNullSafe()
                ?: errEl["code"]?.jsonPrimitive?.contentOrNullSafe()
            is JsonPrimitive -> errEl.contentOrNullSafe()
            else -> null
        }
        return (fromError ?: obj["message"]?.jsonPrimitive?.contentOrNullSafe())
            ?.takeIf { it.isNotBlank() }
    }

    private fun join(base: String, path: String): String {
        var b = base.trim().removeSuffix("/")
        // 用户可能直接贴了完整 endpoint
        if (b.endsWith("/v1/chat/completions")) b = b.removeSuffix("/v1/chat/completions")
        if (b.endsWith("/v1/responses")) b = b.removeSuffix("/v1/responses")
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
