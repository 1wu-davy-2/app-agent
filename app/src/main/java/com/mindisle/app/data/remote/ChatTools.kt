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
 * 目前暴露两个工具：
 * - [TOOL_GENERATE_IMAGE]：生图（执行完要回填结果再请求一轮，让模型说话）
 * - [TOOL_REMEMBER_FACT]：记住关于用户的事（静默落库，不产生需要模型回应的结果）
 *
 * 两者共用同一套 [Format] 降级机制——网关对 tools 结构的要求是按请求整体校验的，
 * 与具体有几个工具无关，所以没必要各写一份。
 */
object ChatTools {

    const val TOOL_GENERATE_IMAGE = "generate_image"

    const val TOOL_REMEMBER_FACT = "remember_fact"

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

    /** 给模型看的记忆工具描述 */
    private val REMEMBER_DESCRIPTION = """
当对话里出现值得长期记住的、关于用户本人的事实时调用这个工具，例如：
- 用户的近况：正在备考/换工作/搬家/生病恢复中
- 重要的人：家人、伴侣、朋友的称呼与关系
- 稳定的偏好：饮食、作息、称呼习惯、讨厌的话题
- 基本情况：年龄、职业、所在城市（用户主动说过才记）

不要记：
- 一次性的情绪或临时安排（「今天有点累」「明天开会」）
- 用户的敏感信息猜测（不要从语气推断，只记他明确说过的）
- 你自己的人设信息（那是系统提示词的事，不需要记）

限制：
- 一句话说清一件事，不超过 60 字，用第三人称陈述（「用户」或他的名字，不要写「你」）。
- 同一件事不要重复记，已经在「关于用户」里出现过的就跳过。
- 这个工具不会产生任何对话气泡，用户不会被打断，所以不要为了记而记。
- 调用之后仍要正常回复用户，不要只调用工具就不说话。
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

        /**
         * 降级链的兜底末档：把 [FULL] 挪到最后再试一次。
         *
         * ## 为什么需要它
         *
         * [next] 链从 `THINKING_AUTO` 起步时（只声明记忆工具的场景，见
         * [com.mindisle.app.data.repo.ChatRepository.buildRequest]），
         * 后续所有档位都是 `disableThinking = false`——也就是说整条链里
         * **没有一档会关闭思考模式**。
         *
         * 而 DeepSeek V4 恰恰有一类网关：带着 tools 且开着思考就直接 400。
         * 此时降级链走完也修不好，只能落到「彻底放弃工具」，
         * 记忆功能整个失效——比「关掉思考但记忆能用」更差。
         *
         * 所以链走完还失败时，用 [FULL]（唯一 `disableThinking = true` 的档）
         * 再试最后一次。只有到这一步才牺牲思考模式，正常情况下不会走到。
         *
         * ## 为什么必须传 [start]
         *
         * 从 [FULL] 起步时（生图场景）第一档就已经关思考了，再兜底回 FULL
         * 等于把整条链重跑一遍——多 6 次无用请求。所以起点是 FULL 时直接返回 null。
         *
         * @param start 本次降级链的起始档位，不是当前档位
         * @return null 表示没有更多可试的档位
         */
        fun fallback(start: Format): Format? = if (start == FULL) null else FULL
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

    /**
     * 按指定档位产出 tools 数组。
     *
     * 两个工具是独立的开关：生图需要多模态模型（tool_result 带图片），
     * 记忆只要模型支持 function calling 就行。所以调用方分别传 includeImage /
     * includeMemory，而不是共用一个「有没有工具」的布尔。
     */
    fun tools(
        format: Format,
        includeImage: Boolean = true,
        includeMemory: Boolean = false,
    ): JsonArray = when (format.shape) {
        Shape.OPENAI_NESTED -> openAiNested(includeImage, includeMemory)
        Shape.FLAT_PLAIN -> flatPlain(includeImage, includeMemory)
        Shape.FLAT_TYPED -> flatTyped(includeImage, includeMemory)
        Shape.ANTHROPIC_FLAT -> anthropicFlat(includeImage, includeMemory)
    }

    /** 组装一个工具声明；各 shape 只负责外面包的那层壳 */
    private fun buildTool(
        shape: Shape,
        name: String,
        description: String,
        schema: JsonObject,
    ): JsonObject = buildJsonObject {
        when (shape) {
            Shape.OPENAI_NESTED -> {
                put("type", "function")
                putJsonObject("function") {
                    put("name", name)
                    put("description", description)
                    put("parameters", schema)
                }
            }
            Shape.FLAT_PLAIN -> {
                put("name", name)
                put("description", description)
                put("parameters", schema)
            }
            Shape.FLAT_TYPED -> {
                put("type", "function")
                put("name", name)
                put("description", description)
                put("parameters", schema)
            }
            Shape.ANTHROPIC_FLAT -> {
                put("name", name)
                put("description", description)
                put("input_schema", schema)
            }
        }
    }

    /** 按开关收集要声明的工具，顺序固定：生图在前，记忆在后 */
    private fun buildAll(
        shape: Shape,
        includeImage: Boolean,
        includeMemory: Boolean,
    ): JsonArray = buildJsonArray {
        if (includeImage) {
            add(buildTool(shape, TOOL_GENERATE_IMAGE, DESCRIPTION, parametersSchema()))
        }
        if (includeMemory) {
            add(buildTool(shape, TOOL_REMEMBER_FACT, REMEMBER_DESCRIPTION, memorySchema()))
        }
    }

    private fun openAiNested(includeImage: Boolean, includeMemory: Boolean): JsonArray =
        buildAll(Shape.OPENAI_NESTED, includeImage, includeMemory)

    private fun flatPlain(includeImage: Boolean, includeMemory: Boolean): JsonArray =
        buildAll(Shape.FLAT_PLAIN, includeImage, includeMemory)

    private fun flatTyped(includeImage: Boolean, includeMemory: Boolean): JsonArray =
        buildAll(Shape.FLAT_TYPED, includeImage, includeMemory)

    private fun anthropicFlat(includeImage: Boolean, includeMemory: Boolean): JsonArray =
        buildAll(Shape.ANTHROPIC_FLAT, includeImage, includeMemory)

    /** 生图工具参数 schema */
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

    /** 记忆工具参数 schema：category 用 enum 约束，避免模型编类别 */
    private fun memorySchema(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("category") {
                put("type", "string")
                put("description", "记忆类别")
                putJsonArray("enum") {
                    add(kotlinx.serialization.json.JsonPrimitive("profile"))
                    add(kotlinx.serialization.json.JsonPrimitive("recent"))
                    add(kotlinx.serialization.json.JsonPrimitive("people"))
                    add(kotlinx.serialization.json.JsonPrimitive("preference"))
                    add(kotlinx.serialization.json.JsonPrimitive("other"))
                }
            }
            putJsonObject("content") {
                put("type", "string")
                put("description", "一句话，不超过 60 字，用第三人称陈述事实")
            }
        }
        putJsonArray("required") {
            add(kotlinx.serialization.json.JsonPrimitive("category"))
            add(kotlinx.serialization.json.JsonPrimitive("content"))
        }
    }

    /** 兼容旧调用点 */
    fun openAiTools(): JsonArray = openAiNested(true, false)

    /** 兼容旧调用点 */
    fun anthropicTools(): JsonArray = anthropicFlat(true, false)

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
        fun prompt(): String? = argString("prompt")

        /** 记忆工具的类别；解析失败回落到 other */
        fun memoryCategory(): String = argString("category").orEmpty()

        /** 记忆工具的内容；解析失败返回 null（调用方据此跳过） */
        fun memoryContent(): String? = argString("content")

        private fun argString(key: String): String? = runCatching {
            val obj = kotlinx.serialization.json.Json
                .parseToJsonElement(arguments).jsonObject
            obj[key]?.jsonPrimitive?.contentOrNull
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
