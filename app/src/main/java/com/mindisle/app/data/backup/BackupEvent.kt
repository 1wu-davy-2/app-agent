package com.mindisle.app.data.backup

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.util.UUID

/**
 * 备份事件：一行一个 JSON 对象（JSONL），只追加不改写。
 *
 * ## 为什么是事件流而不是「最终快照」
 * App 支持编辑、删除、重新生成。如果每次只写最终结果，备份里会留下新旧混杂的
 * 多条内容，且无法区分哪条是「改过的」。用事件流记录每一次变更，
 * 回放即可还原任意时刻的状态，也保留了完整的编辑历史——这正是「不想丢内容」的本意。
 *
 * ## 事件类型
 * - `meta`    会话元信息（首次写入或标题/模型变更时）
 * - `msg`     一条消息落库
 * - `edit`    消息内容被修改
 * - `del`     消息被删除
 * - `att`     一条附件（图片）关联到某条消息
 * - `del_conv` 会话被删除（保留历史，只做标记）
 *
 * ## 区分四类内容的办法
 * 文本与图片描述走 `msg` / `att.prompt`，图片本体走 `att.blob`，
 * 用 `att.kind` 区分「用户上传」与「AI 生成」：
 * - `kind:"user"` 用户在聊天里发的图
 * - `kind:"gen"`  AI 生成或生图页生成的图
 */
object BackupEvent {

    /** 事件 schema 版本，将来改结构时用于兼容旧数据 */
    const val V = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false   // 空字段不写，减小体积
    }

    fun meta(
        convId: String,
        title: String,
        roleName: String,
        roleEmoji: String,
        modelLabel: String,
        createdAt: Long,
        ts: Long,
    ): JsonObject = buildJsonObject {
        put("t", "meta")
        put("eid", newEid())
        put("cid", convId)
        put("title", title)
        put("role", roleName)
        put("emoji", roleEmoji)
        put("model", modelLabel)
        put("createdAt", createdAt)
        put("ts", ts)
    }

    fun msg(
        convId: String,
        msgId: String,
        role: String,
        content: String,
        reasoning: String,
        createdAt: Long,
        modelLabel: String,
        turnId: String,
        ts: Long,
    ): JsonObject = buildJsonObject {
        put("t", "msg")
        put("eid", newEid())
        put("cid", convId)
        put("id", msgId)
        put("r", role)
        put("c", content)
        if (reasoning.isNotBlank()) put("reason", reasoning)
        put("createdAt", createdAt)
        if (modelLabel.isNotBlank()) put("model", modelLabel)
        if (turnId.isNotBlank()) put("turn", turnId)
        put("ts", ts)
    }

    fun edit(msgId: String, content: String, ts: Long): JsonObject = buildJsonObject {
        put("t", "edit")
        put("eid", newEid())
        put("id", msgId)
        put("c", content)
        put("ts", ts)
    }

    fun del(msgId: String, ts: Long): JsonObject = buildJsonObject {
        put("t", "del")
        put("eid", newEid())
        put("id", msgId)
        put("ts", ts)
    }

    /**
     * 附件事件。
     *
     * @param kind `user` 用户上传 / `gen` AI 生成
     * @param blob 内容寻址的 key（sha256 命名），为空表示图片文件已不存在（被清理过）
     * @param prompt 生成图才有的提示词——描述不单独存，跟着图走，避免图与描述不同步
     */
    fun att(
        convId: String,
        msgId: String,
        kind: String,
        blob: String,
        prompt: String,
        width: Int,
        height: Int,
        mime: String,
        sizeBytes: Long,
        ts: Long,
    ): JsonObject = buildJsonObject {
        put("t", "att")
        put("eid", newEid())
        put("cid", convId)
        put("msgId", msgId)
        put("kind", kind)
        if (blob.isNotBlank()) put("blob", blob)
        if (prompt.isNotBlank()) put("prompt", prompt)
        if (width > 0) put("w", width)
        if (height > 0) put("h", height)
        if (mime.isNotBlank()) put("mime", mime)
        if (sizeBytes > 0) put("size", sizeBytes)
        put("ts", ts)
    }

    fun delConv(convId: String, ts: Long): JsonObject = buildJsonObject {
        put("t", "del_conv")
        put("eid", newEid())
        put("cid", convId)
        put("ts", ts)
    }

    /** 序列化成一行（末尾带换行，方便直接拼接追加） */
    fun line(event: JsonObject): String = json.encodeToString(JsonObject.serializer(), event) + "\n"

    private fun newEid(): String = UUID.randomUUID().toString().replace("-", "").take(16)
}

/**
 * 二进制对象的 key 生成：内容寻址。
 *
 * `blobs/{sha前2}/{sha256}.{ext}`
 *
 * 好处：
 * - 同一张图被转发/重复发送，只存一份
 * - 上传天然幂等，重试无副作用
 * - 两台手机各自算出的 sha 相同 → 各自的桶目录下依然只存一份
 */
object BlobKey {

    fun of(bytes: ByteArray, ext: String): String {
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            "%02x".format(it)
        }
        val safeExt = ext.trimStart('.').ifBlank { "bin" }
        return "$sha.$safeExt"
    }

    fun shaOf(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** 完整对象路径（不含设备与前缀，由调用方拼接） */
    fun path(sha: String, ext: String): String {
        val safeExt = ext.trimStart('.').ifBlank { "bin" }
        return "blobs/${sha.take(2)}/$sha.$safeExt"
    }
}

/**
 * 由文件扩展名推 MIME。
 *
 * 备份上传时要给 OSS 带 Content-Type，否则手机端下载预览会变成二进制。
 * 只覆盖备份场景会遇到的几类，其余兜底 application/octet-stream。
 */
internal fun mimeOf(ext: String): String = when (ext.trimStart('.').lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "jsonl", "json" -> "application/json"
    "txt", "md" -> "text/plain"
    else -> "application/octet-stream"
}
