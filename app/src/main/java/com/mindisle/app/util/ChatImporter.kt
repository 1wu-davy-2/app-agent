package com.mindisle.app.util

import com.mindisle.app.data.db.ConversationEntity
import com.mindisle.app.data.db.MessageEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

/**
 * 历史聊天导入。支持：
 * 1. ChatGPT 官方导出 conversations.json（数组，含 mapping 结构）
 * 2. 通用 JSON：{"messages":[{"role":"user","content":"..."}]} 或 [ {...} ]
 * 3. Markdown / 纯文本：「我：xxx」「AI：xxx」/「User: xxx」「Assistant: xxx」
 */
object ChatImporter {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class ImportResult(
        val conversations: List<ConversationEntity>,
        val messages: List<MessageEntity>,
        val summary: String,
    )

    fun parse(raw: String, roleId: String, roleName: String, roleEmoji: String,
              providerId: String, modelId: String, modelLabel: String): ImportResult {
        val text = raw.trim()
        if (text.isEmpty()) return ImportResult(emptyList(), emptyList(), "内容为空")

        return when {
            text.startsWith("[") || text.startsWith("{") -> parseJson(text, roleId, roleName, roleEmoji, providerId, modelId, modelLabel)
            else -> parsePlain(text, roleId, roleName, roleEmoji, providerId, modelId, modelLabel)
        }
    }

    // ---------------------------------------------------------------- JSON

    private fun parseJson(text: String, roleId: String, roleName: String, roleEmoji: String,
                          providerId: String, modelId: String, modelLabel: String): ImportResult {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull()
            ?: return ImportResult(emptyList(), emptyList(), "JSON 解析失败，请检查文件格式")

        val convs = mutableListOf<ConversationEntity>()
        val msgs = mutableListOf<MessageEntity>()

        fun emit(title: String, pairs: List<Pair<String, String>>, ts: Long) {
            if (pairs.isEmpty()) return
            val cid = UUID.randomUUID().toString()
            var t = ts
            pairs.forEach { (r, c) ->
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
            val last = pairs.last().second.replace("\n", " ").take(80)
            convs.add(
                ConversationEntity(
                    id = cid,
                    title = title.ifBlank { pairs.firstOrNull()?.second?.take(24) ?: "导入的对话" },
                    roleId = roleId, roleName = roleName, roleEmoji = roleEmoji,
                    providerId = providerId, modelId = modelId, modelLabel = modelLabel,
                    createdAt = ts, updatedAt = t,
                    messageCount = pairs.size, lastPreview = last,
                )
            )
        }

        when (root) {
            is JsonArray -> {
                // ChatGPT 导出：数组，每项含 title + mapping
                root.forEach { el ->
                    val obj = el as? JsonObject ?: return@forEach
                    val title = obj["title"]?.jsonPrimitive?.content ?: "导入的对话"
                    val ts = parseTs(obj["create_time"]) ?: System.currentTimeMillis()
                    val mapping = obj["mapping"] as? JsonObject
                    if (mapping != null) {
                        emit(title, extractChatGpt(mapping), ts)
                    } else {
                        val ms = obj["messages"] as? JsonArray
                        if (ms != null) emit(title, extractGeneric(ms), ts)
                    }
                }
                // 顶层直接是消息数组 [{role,content},...]
                if (convs.isEmpty()) {
                    val pairs = extractGeneric(root)
                    emit("导入的对话", pairs, System.currentTimeMillis())
                }
            }
            is JsonObject -> {
                val title = root["title"]?.jsonPrimitive?.content ?: "导入的对话"
                val mapping = root["mapping"] as? JsonObject
                val arr = root["messages"] as? JsonArray ?: root["conversation"] as? JsonArray
                when {
                    mapping != null -> emit(title, extractChatGpt(mapping), System.currentTimeMillis())
                    arr != null -> emit(title, extractGeneric(arr), System.currentTimeMillis())
                    else -> return ImportResult(emptyList(), emptyList(), "无法识别的 JSON 结构")
                }
            }
            else -> return ImportResult(emptyList(), emptyList(), "无法识别的 JSON 结构")
        }

        val summary = if (convs.isEmpty()) "没有解析到有效消息"
        else "导入 ${convs.size} 个对话，共 ${msgs.size} 条消息"
        return ImportResult(convs, msgs, summary)
    }

    /** ChatGPT 的 mapping 是树，需要按 parent 链回溯出线性对话 */
    private fun extractChatGpt(mapping: JsonObject): List<Pair<String, String>> {
        // 找到叶子节点（没有被引用的节点），沿 parent 回溯最长链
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

        val leaves = nodes.keys.filter { id -> nodes.values.none { (o, _) ->
            (o["parent"] as? JsonPrimitive)?.content == id
        } }
        val best = leaves.map { chainOf(it) }.maxByOrNull { it.size } ?: return emptyList()

        val pairs = mutableListOf<Pair<String, String>>()
        for (id in best) {
            val msg = nodes[id]?.second ?: continue
            val role = msg["author"]?.jsonObjectOrNull()?.get("role")?.jsonPrimitive?.content ?: continue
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
                    is JsonObject -> c["text"]?.jsonPrimitive?.content ?: c["content"]?.jsonPrimitive?.content
                    else -> null
                }
            } ?: o["text"]?.jsonPrimitive?.content ?: return@mapNotNull null
            if (content.isBlank()) return@mapNotNull null
            role to content.trim()
        }

    // ---------------------------------------------------------------- 纯文本

    private val userPrefixes = listOf("我：", "我:", "用户：", "用户:", "User:", "user:", "U:", "Human:")
    private val aiPrefixes = listOf("AI：", "AI:", "助手：", "助手:", "Assistant:", "assistant:", "A:", "GPT:", "ChatGPT:")

    private fun parsePlain(text: String, roleId: String, roleName: String, roleEmoji: String,
                           providerId: String, modelId: String, modelLabel: String): ImportResult {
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

        if (pairs.isEmpty()) return ImportResult(emptyList(), emptyList(), "未识别到「我：/AI：」格式的对话")

        val cid = UUID.randomUUID().toString()
        var t = System.currentTimeMillis()
        val msgs = pairs.map { (r, c) ->
            MessageEntity(
                id = UUID.randomUUID().toString(), conversationId = cid,
                role = r, content = c, createdAt = t, modelLabel = modelLabel,
            ).also { t += 1000 }
        }
        val conv = ConversationEntity(
            id = cid,
            title = pairs.firstOrNull()?.second?.replace("\n", " ")?.take(24) ?: "导入的对话",
            roleId = roleId, roleName = roleName, roleEmoji = roleEmoji,
            providerId = providerId, modelId = modelId, modelLabel = modelLabel,
            createdAt = System.currentTimeMillis(), updatedAt = t,
            messageCount = msgs.size,
            lastPreview = pairs.last().second.replace("\n", " ").take(80),
        )
        return ImportResult(listOf(conv), msgs, "导入 1 个对话，共 ${msgs.size} 条消息")
    }

    private fun parseTs(el: JsonElement?): Long? {
        val s = (el as? JsonPrimitive)?.content ?: return null
        val d = s.toDoubleOrNull() ?: return null
        return (d * 1000).toLong()
    }

    private fun JsonElement.jsonObjectOrNull(): JsonObject? = this as? JsonObject
}
