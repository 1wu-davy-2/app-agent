package com.mindisle.app.data.remote

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * 聊天模型可调用的工具声明与解析。
 *
 * 目前只暴露一个工具：[TOOL_GENERATE_IMAGE]。
 * 提示词由 AI 自己组织（它可以先用自身的联网/搜索能力查资料），
 * App 只负责「拿到 prompt → 生图 → 把结果回填」。
 */
object ChatTools {

    const val TOOL_GENERATE_IMAGE = "generate_image"

    /** 单次生图费用（USD），用于额度预检 */
    const val COST_PER_IMAGE_USD = 0.08

    /** 给模型看的工具描述：说清能力边界，避免它乱编参数 */
    private val DESCRIPTION = """
当你判断用户想「看到」某个画面时调用这个工具，例如：
- 用户想看你（AI）的样子、你想象中的场景
- 用户要求画图、配图、生成头像/壁纸
- 用户在聊某个具体意象，一张图能让对话更生动

调用前请先把提示词写好：具体的主体、场景、光线、风格都要交代清楚。
如果用户描述得模糊，你可以结合对话上下文与你的角色设定自行补全细节。

限制：
- 每轮对话最多调用一次，不要连续调用。
- 生成约需 30 秒，调用后请等待结果，不要重复发起。
- 生成结果会作为独立的一条图片消息展示给用户。
    """.trimIndent()

    // ---------------------------------------------------------------- 声明

    /**
     * 工具声明的降级梯度。
     *
     * ## 真正的原因（已查证 DeepSeek 官方 + 腾讯云文档）
     *
     * **模型本身都支持 tools**（DeepSeek V4 / GPT-4o / Claude 全支持），
     * 报错来自两个跟「思考模式」相关的限制：
     *
     * 1. `deepseek-v4-*` 系列**默认开启思考模式**，而思考模式下
     *    `tool_choice` 取 `required` / 指定函数会直接 400。
     *    官方给的解法是显式传 `thinking: {"type":"disabled"}` 关掉思考。
     *
     * 2. 携带 `tools` 的请求，**后续每轮必须完整回传 `reasoning_content`**，
     *    否则 400。这条最隐蔽，也是我们之前漏掉的。
     *
     * 所以真正的修法是：注入 tools 时同时关闭思考模式，并保证回传
     * reasoning_content。下面的格式梯度只是兜底——万一某些中转对结构有额外要求。
     */
    enum class Format(
        val sendToolChoice: Boolean,
        val sendStreamOptions: Boolean,
        /** 是否发送 thinking:disabled 关闭思考模式 */
        val disableThinking: Boolean,
        val shape: Shape,
        val label: String,
    ) {
        /** 标准 OpenAI + 关闭思考（DeepSeek V4 的正确姿势） */
        FULL(true, true, true, Shape.OPENAI_NESTED, "标准+关思考"),
        /** 保留思考模式，去掉 tool_choice */
        THINKING_AUTO(false, true, false, Shape.OPENAI_NESTED, "思考+无 choice"),
        /** 再去掉 stream_options */
        THINKING_NO_STREAM(false, false, false, Shape.OPENAI_NESTED, "思考+极简"),
        /** 顶层 name + parameters，不带 type */
        FLAT_PLAIN(false, false, true, Shape.FLAT_PLAIN, "扁平无 type"),
        /** 顶层 name + parameters + type */
        FLAT_TYPED(false, false, true, Shape.FLAT_TYPED, "扁平带 type"),
        /** Anthropic 原生 input_schema */
        ANTHROPIC_FLAT(false, false, false, Shape.ANTHROPIC_FLAT, "Anthropic 结构");

        fun next(): Format? = when (this) {
            FULL -> THINKING_AUTO
            THINKING_AUTO -> THINKING_NO_STREAM
            THINKING_NO_STREAM -> FLAT_PLAIN
            FLAT_PLAIN -> FLAT_TYPED
            FLAT_TYPED -> ANTHROPIC_FLAT
            ANTHROPIC_FLAT -> null
        }
    }

    enum class Shape { OPENAI_NESTED, FLAT_PLAIN, FLAT_TYPED, ANTHROPIC_FLAT }

    /**
     * 按协议选默认结构。这是**正确做法**，降级只是兜底。
     *
     * 查证各厂商文档后的结论：
     * - **OpenAI / DeepSeek / Qwen / Kimi 的 `/v1/chat/completions`**：
     *   tools 是 `{type:"function", function:{name, description, parameters}}`（嵌套）
     * - **xAI Grok / OpenAI 的 `/v1/responses`**：
     *   tools 是 `{type:"function", name, description, parameters}`（**扁平**，
     *   三个字段直接铺在 tool 对象上）。这是最容易被忽略的差异——
     *   把嵌套格式发给 responses 端点，网关会报 `tools.name is invalid or missing`。
     * - **Anthropic `/v1/messages`**：`{name, description, input_schema}`（无 type）
     */
    fun defaultFormatFor(protocol: String): Format = when (protocol) {
        "anthropic" -> Format.ANTHROPIC_FLAT
        // Responses 端点必须扁平，这是 Grok / OpenAI Responses 的规范
        "responses" -> Format.FLAT_TYPED
        // chat/completions 用标准嵌套
        else -> Format.FULL
    }

    /** 按指定档位产出 tools 数组 */
    fun tools(format: Format): JsonArray = when (format.shape) {
        Shape.OPENAI_NESTED -> openAiNested()
        Shape.FLAT_PLAIN -> flatPlain()
        Shape.FLAT_TYPED -> flatTyped()
        Shape.ANTHROPIC_FLAT -> anthropicFlat()
    }

    /** 标准 OpenAI：function 包一层 */
    private fun openAiNested(): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("type", "function")
            putJsonObject("function") {
                put("name", TOOL_GENERATE_IMAGE)
                put("description", DESCRIPTION)
                put("parameters", parametersSchema())
            }
        })
    }

    /** 扁平且不带 type：{name, description, parameters} */
    private fun flatPlain(): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("name", TOOL_GENERATE_IMAGE)
            put("description", DESCRIPTION)
            put("parameters", parametersSchema())
        })
    }

    /** 扁平但带 type：{type, name, description, parameters} */
    private fun flatTyped(): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("type", "function")
            put("name", TOOL_GENERATE_IMAGE)
            put("description", DESCRIPTION)
            put("parameters", parametersSchema())
        })
    }

    /** Anthropic 原生：input_schema 而不是 parameters */
    private fun anthropicFlat(): JsonArray = buildJsonArray {
        add(buildJsonObject {
            put("name", TOOL_GENERATE_IMAGE)
            put("description", DESCRIPTION)
            put("input_schema", parametersSchema())
        })
    }

    /** 参数 schema，各种结构共用 */
    private fun parametersSchema(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("prompt") {
                put("type", "string")
                put("description", "完整的中文画面描述：主体、场景、光线、风格、构图")
            }
        }
        putJsonArray("required") { add(kotlinx.serialization.json.JsonPrimitive("prompt")) }
    }

    /** 兼容旧调用点 */
    fun openAiTools(): JsonArray = openAiNested()

    /** 兼容旧调用点 */
    fun anthropicTools(): JsonArray = anthropicFlat()

    /**
     * 判断一条错误是否值得「换个档位重试」。
     *
     * 覆盖两类：tools 结构类错误（400002）、以及网关通用校验失败（400001）。
     * 但要排除鉴权、额度、网络、上下文超长这些「换格式也没用」的错误。
     */
    fun isToolFormatError(message: String): Boolean {
        val m = message.lowercase()

        // 这些错误跟 tools 格式无关，重试没意义
        val unrelated = listOf(
            "api key", "api_key", "unauthorized", "额度", "余额",
            "timeout", "超时", "网络连接失败", "上下文过长",
            "model_not_found", "模型不存在",
        )
        if (unrelated.any { it in m }) return false

        // 400001：网关通用校验失败——只要请求里带了 tools 就值得换档试
        if ("400001" in m || "internal maas component" in m || "read body failed" in m) return true

        // 400002 / tools.name 类
        val mentionsTools = "tools" in m || "tool" in m
        val mentionsName = "name" in m
        val formatHint = "invalid" in m || "missing" in m || "deserialize" in m ||
            "400002" in m || "schema" in m || "packy_invalid" in m
        return mentionsTools && mentionsName && formatHint
    }

    // ---------------------------------------------------------------- 解析

    /** 流式过程中累积的一个工具调用 */
    data class ToolCall(
        val id: String,
        val name: String,
        /** 分片拼好的 JSON 参数字符串 */
        val arguments: String,
    ) {
        /** 取出 prompt 字段；解析失败返回 null */
        fun prompt(): String? = runCatching {
            val obj = kotlinx.serialization.json.Json
                .parseToJsonElement(arguments).jsonObject
            obj["prompt"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /**
     * 按 index 累积 tool_calls 分片（OpenAI / Responses 共用）。
     *
     * 分片规则：同一个 index 会收到多次 delta，`id` 和 `name` 只在第一片出现，
     * `arguments` 需要逐片字符串拼接。
     */
    class Accumulator {
        private val map = LinkedHashMap<Int, MutableCall>()

        private data class MutableCall(
            var id: String = "",
            var name: String = "",
            val args: StringBuilder = StringBuilder(),
        )

        fun addOpenAiDelta(delta: JsonObject) {
            val arr = delta["tool_calls"] as? JsonArray ?: return
            arr.forEach { el ->
                val o = el as? JsonObject ?: return@forEach
                val idx = o["index"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                val c = map.getOrPut(idx) { MutableCall() }
                o["id"]?.jsonPrimitive?.contentOrNull?.let { if (it.isNotBlank()) c.id = it }
                (o["function"] as? JsonObject)?.let { fn ->
                    fn["name"]?.jsonPrimitive?.contentOrNull?.let {
                        if (it.isNotBlank()) c.name = it
                    }
                    fn["arguments"]?.jsonPrimitive?.contentOrNull?.let { c.args.append(it) }
                }
            }
        }

        /** Anthropic: content_block_start 里的 tool_use 块 */
        fun startAnthropicBlock(id: String, name: String, initialInput: JsonObject?) {
            val idx = map.size
            val c = map.getOrPut(idx) { MutableCall() }
            c.id = id
            c.name = name
            // 少数情况 input 一次给全
            if (initialInput != null && initialInput.isNotEmpty()) {
                c.args.append(initialInput.toString())
            }
        }

        /** Anthropic: input_json_delta 分片 */
        fun appendAnthropicJson(index: Int, partial: String) {
            map.getOrPut(index) { MutableCall() }.args.append(partial)
        }

        /** Responses API: response.function_call_arguments.delta */
        fun appendResponsesDelta(itemId: String, name: String?, partial: String) {
            val existing = map.entries.firstOrNull { it.value.id == itemId }
            val c = existing?.value ?: run {
                val idx = map.size
                map.getOrPut(idx) { MutableCall() }.also {
                    it.id = itemId
                    if (!name.isNullOrBlank()) it.name = name
                }
            }
            c.args.append(partial)
        }

        /** 收尾：只保留有 name 的完整调用 */
        fun finish(): List<ToolCall> = map.values
            .filter { it.name.isNotBlank() }
            .map { ToolCall(it.id.ifBlank { "call_${it.name}" }, it.name, it.args.toString()) }

        fun isEmpty(): Boolean = map.isEmpty()
    }

    /** 把工具执行结果拼成 OpenAI 协议要求的 assistant.tool_calls 消息 */
    fun assistantToolCallsMessage(calls: List<ToolCall>): JsonObject = buildJsonObject {
        put("role", "assistant")
        put("content", kotlinx.serialization.json.JsonNull)
        putJsonArray("tool_calls") {
            calls.forEach { c ->
                add(buildJsonObject {
                    put("id", c.id)
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", c.name)
                        put("arguments", c.arguments.ifBlank { "{}" })
                    }
                })
            }
        }
    }

    /** 工具结果消息（OpenAI / Responses） */
    fun toolResultMessage(callId: String, content: String): JsonObject = buildJsonObject {
        put("role", "tool")
        put("tool_call_id", callId)
        put("content", content)
    }

    /** Anthropic 的 tool_result 块（放在 user 消息里） */
    fun anthropicToolResultBlock(callId: String, content: String): JsonObject = buildJsonObject {
        put("type", "tool_result")
        put("tool_use_id", callId)
        put("content", content)
    }
}
