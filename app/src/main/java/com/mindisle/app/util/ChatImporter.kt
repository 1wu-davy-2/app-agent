package com.mindisle.app.util

import com.mindisle.app.data.db.ConversationEntity
import com.mindisle.app.data.db.MessageEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

/**
 * 历史聊天导入。支持：
 * 1. ChatGPT 官方导出 conversations.json（数组，含 mapping 结构）
 * 2. 通用 JSON：{"messages":[{"role":"user","content":"..."}]} 或 [ {...} ]
 * 3. Markdown / 纯文本：「我：xxx」「AI：xxx」/「User: xxx」「Assistant: xxx」
 *
 * 两种用法：
 * - [parse]          解析并生成新会话（设置 → 导入历史聊天）
 * - [parseForAppend] 只解析出消息对，用于追加到当前正在聊的会话
 */
object ChatImporter {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class ImportResult(
        val conversations: List<ConversationEntity>,
        val messages: List<MessageEntity>,
        val summary: String,
    )

    /** 解析出的单个会话 */
    private data class ParsedChat(
        val title: String,
        val pairs: List<Pair<String, String>>,
        val createdAt: Long,
    )

    // ---------------------------------------------------------------- 对外：新建会话

    fun parse(
        raw: String,
        roleId: String,
        roleName: String,
        roleEmoji: String,
        providerId: String,
        modelId: String,
        modelLabel: String,
    ): ImportResult {
        val chats = extract(raw).getOrElse {
            return ImportResult(emptyList(), emptyList(), it.message ?: "解析失败")
        }
        if (chats.isEmpty()) return ImportResult(emptyList(), emptyList(), "没有解析到有效消息")

        val convs = mutableListOf<ConversationEntity>()
        val msgs = mutableListOf<MessageEntity>()

        chats.forEach { chat ->
            val cid = UUID.randomUUID().toString()
            var t = chat.createdAt
            chat.pairs.forEach { (r, c) ->
                msgs.add(
                    MessageEntity(
                        id = UUID.randomUUID().toString(),
                        conversationId = cid,
                        role = r,
                        content = c,
                        createdAt = t,
                        modelLabel = modelLabel,
                    )
                )
                t += 1000
            }
            convs.add(
                ConversationEntity(
                    id = cid,
                    title = chat.title.ifBlank {
                        chat.pairs.firstOrNull()?.second?.take(24) ?: "导入的对话"
                    },
                    roleId = roleId, roleName = roleName, roleEmoji = roleEmoji,
                    providerId = providerId, modelId = modelId, modelLabel = modelLabel,
                    createdAt = chat.createdAt, updatedAt = t,
                    messageCount = chat.pairs.size,
                    lastPreview = chat.pairs.last().second.replace("\n", " ").take(80),
                )
            )
        }

        val summary = "导入 ${convs.size} 个对话，共 ${msgs.size} 条消息"
        return ImportResult(convs, msgs, summary)
    }

    // ---------------------------------------------------------------- 对外：追加到现有会话

    /**
     * 只解析消息对，供「追加到当前对话」使用。
     * 若文件里含多个会话，取消息最多的一支，并在 summary 里说明。
     */
    fun parseForAppend(raw: String): Result<AppendResult> {
        val chats = extract(raw)
            .getOrElse { return Result.failure(IllegalArgumentException(it.message ?: "解析失败")) }
        if (chats.isEmpty()) {
            return Result.failure(IllegalArgumentException("没有解析到有效消息，请检查格式"))
        }
        val picked = chats.maxByOrNull { it.pairs.size }!!
        val note = if (chats.size > 1) {
            "文件含 ${chats.size} 个会话，已取最长的一个（${picked.pairs.size} 条）；如需全部导入请用「设置 → 导入历史聊天」"
        } else {
            ""
        }
        return Result.success(AppendResult(picked.pairs, picked.title, note))
    }

    data class AppendResult(
        val pairs: List<Pair<String, String>>,
        val title: String,
        val note: String = "",
    ) {
        /** 首条是否为 assistant，用于提示 */
        val startsWithAssistant: Boolean get() = pairs.firstOrNull()?.first == "assistant"
    }

    // ---------------------------------------------------------------- 解析核心

    private fun extract(raw: String): Result<List<ParsedChat>> {
        val text = raw.trim()
        if (text.isEmpty()) return Result.failure(IllegalArgumentException("内容为空"))
        return runCatching {
            if (text.startsWith("[") || text.startsWith("{")) parseJsonChats(text)
            else listOf(parsePlainChat(text))
        }
    }

    private fun parseJsonChats(text: String): List<ParsedChat> {
        val root = json.parseToJsonElement(text)
        val out = mutableListOf<ParsedChat>()

        fun add(title: String, pairs: List<Pair<String, String>>, ts: Long) {
            if (pairs.isNotEmpty()) out.add(ParsedChat(title, pairs, ts))
        }

        when (root) {
            is JsonArray -> {
                root.forEach { el ->
                    val obj = el as? JsonObject ?: return@forEach
                    val title = obj["title"]?.jsonPrimitive?.content ?: "导入的对话"
                    val ts = parseTs(obj["create_time"]) ?: System.currentTimeMillis()
                    val mapping = obj["mapping"] as? JsonObject
                    if (mapping != null) {
                        add(title, extractChatGpt(mapping), ts)
                    } else {
                        val ms = obj["messages"] as? JsonArray
                        if (ms != null) add(title, extractGeneric(ms), ts)
                    }
                }
                // 顶层直接是消息数组 [{role,content},...]
                if (out.isEmpty()) {
                    add("导入的对话", extractGeneric(root), System.currentTimeMillis())
                }
            }
            is JsonObject -> {
                val title = root["title"]?.jsonPrimitive?.content ?: "导入的对话"
                val mapping = root["mapping"] as? JsonObject
                val arr = root["messages"] as? JsonArray ?: root["conversation"] as? JsonArray
                when {
                    mapping != null ->
                        add(title, extractChatGpt(mapping), System.currentTimeMillis())
                    arr != null ->
                        add(title, extractGeneric(arr), System.currentTimeMillis())
                    else -> throw IllegalArgumentException("无法识别的 JSON 结构")
                }
            }
            else -> throw IllegalArgumentException("无法识别的 JSON 结构")
        }

        if (out.isEmpty()) throw IllegalArgumentException("JSON 里没有找到 user / assistant 消息")
        return out
    }

    /** ChatGPT 的 mapping 是树，需要按 parent 链回溯出线性对话 */
    private fun extractChatGpt(mapping: JsonObject): List<Pair<String, String>> {
        val nodes = mapping.entries.mapNotNull { (k, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val msg = o["message"] as? JsonObject ?: return@mapNotNull null
            k to (o to msg)
        }.toMap()

        fun chainOf(id: String): List<String> {
            val out = mutableListOf<String>()
            var cur: String? = id
            var guard = 0
            while (cur != null && guard++ < 5000) {
                out.add(cur)
                cur = (nodes[cur]?.first?.get("parent") as? JsonPrimitive)?.content
            }
            return out.reversed()
        }

        val leaves = nodes.keys.filter { id ->
            nodes.values.none { (o, _) -> (o["parent"] as? JsonPrimitive)?.content == id }
        }
        val best = leaves.map { chainOf(it) }.maxByOrNull { it.size } ?: return emptyList()

        val pairs = mutableListOf<Pair<String, String>>()
        for (id in best) {
            val msg = nodes[id]?.second ?: continue
            val role = msg["author"]?.jsonObjectOrNull()?.get("role")?.jsonPrimitive?.content
                ?: continue
            if (role != "user" && role != "assistant") continue
            val content = msg["content"]?.jsonObjectOrNull()
            val text = when (content?.get("content_type")?.jsonPrimitive?.content) {
                "text" -> content["parts"]?.let { p ->
                    (p as? JsonArray)?.joinToString("\n") { part ->
                        (part as? JsonPrimitive)?.content.orEmpty()
                    }
                }
                "code" -> content["text"]?.jsonPrimitive?.content
                else -> null
            } ?: continue
            if (text.isBlank()) continue
            pairs.add(role to text.trim())
        }
        return pairs
    }

    private fun extractGeneric(arr: JsonArray): List<Pair<String, String>> =
        arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val roleRaw = o["role"]?.jsonPrimitive?.content
                ?: o["author"]?.jsonObjectOrNull()?.get("role")?.jsonPrimitive?.content
                ?: return@mapNotNull null
            val role = when (roleRaw.lowercase()) {
                "user", "human", "我" -> "user"
                "assistant", "ai", "bot", "gpt", "model" -> "assistant"
                else -> return@mapNotNull null
            }
            val content = o["content"]?.let { c ->
                when (c) {
                    is JsonPrimitive -> c.content
                    is JsonArray -> c.joinToString("\n") { p ->
                        (p as? JsonObject)?.get("text")?.jsonPrimitive?.content
                            ?: (p as? JsonPrimitive)?.content.orEmpty()
                    }
                    is JsonObject -> c["text"]?.jsonPrimitive?.content
                        ?: c["content"]?.jsonPrimitive?.content
                    else -> null
                }
            } ?: o["text"]?.jsonPrimitive?.content ?: return@mapNotNull null
            if (content.isBlank()) return@mapNotNull null
            role to content.trim()
        }

    // ---------------------------------------------------------------- 纯文本

    private val userPrefixes = listOf(
        "我：", "我:", "用户：", "用户:", "User:", "user:", "U:", "Human:"
    )
    private val aiPrefixes = listOf(
        "AI：", "AI:", "助手：", "助手:", "Assistant:", "assistant:",
        "A:", "GPT:", "ChatGPT:", "Claude:", "模型：", "模型:"
    )

    private fun parsePlainChat(text: String): ParsedChat {
        val pairs = mutableListOf<Pair<String, String>>()
        var curRole: String? = null
        val buf = StringBuilder()

        fun flush() {
            val c = buf.toString().trim()
            if (curRole != null && c.isNotEmpty()) pairs.add(curRole!! to c)
            buf.clear()
        }

        text.lines().forEach { line ->
            val trimmed = line.trim()
            val matched = userPrefixes.firstOrNull { trimmed.startsWith(it) }
                ?: aiPrefixes.firstOrNull { trimmed.startsWith(it) }
            if (matched != null) {
                flush()
                curRole = if (userPrefixes.contains(matched)) "user" else "assistant"
                buf.append(trimmed.removePrefix(matched).trim())
            } else {
                if (buf.isNotEmpty()) buf.append('\n')
                buf.append(line)
            }
        }
        flush()

        if (pairs.isEmpty()) {
            // 兜底：没有角色前缀的整段文字，当作一条 user 消息导入
            val whole = text.trim()
            if (whole.isNotEmpty()) {
                return ParsedChat(
                    title = whole.replace("\n", " ").take(24),
                    pairs = listOf("user" to whole),
                    createdAt = System.currentTimeMillis(),
                )
            }
            throw IllegalArgumentException("未识别到「我：/AI：」格式的对话")
        }

        return ParsedChat(
            title = pairs.first().second.replace("\n", " ").take(24),
            pairs = pairs,
            createdAt = System.currentTimeMillis(),
        )
    }

    private fun parseTs(el: JsonElement?): Long? {
        val s = (el as? JsonPrimitive)?.content ?: return null
        val d = s.toDoubleOrNull() ?: return null
        return (d * 1000).toLong()
    }

    private fun JsonElement.jsonObjectOrNull(): JsonObject? = this as? JsonObject
}
