package com.mindisle.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val roleId: String,
    val roleName: String,
    val roleEmoji: String,
    val providerId: String,
    val modelId: String,
    val modelLabel: String,
    val skillIdsCsv: String = "",
    val systemPrompt: String = "",
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val messageCount: Int = 0,
    val lastPreview: String = "",
)

@Entity(
    tableName = "messages",
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    /** user | assistant | system */
    val role: String,
    val content: String,
    val reasoning: String = "",
    val createdAt: Long,
    val modelLabel: String = "",
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    /** 失败标记，用于气泡上展示重试 */
    val failed: Boolean = false,
    val errorMessage: String = "",
    /** 被用户手动编辑过 */
    val edited: Boolean = false,
    /** 导入内容的来源标签，如「聊天记录.json · JSON」 */
    val sourceLabel: String = "",
    /** 本轮 AI 回复耗时（毫秒），用户消息与占位为 0 */
    val durationMs: Long = 0,
    /**
     * 随消息一起发出的图片缩略图（Base64，多张用换行分隔）。
     * 只存缩略图用于气泡回显，原图不落库，避免几十 MB 的 Base64 撑爆 Room。
     */
    val imageThumbs: String = "",
    /**
     * 若这条消息是「AI 生成图片」的结果，指向 image_works 的 id。
     * 非空时气泡渲染成图片卡片，而不是文字。
     */
    val imageWorkId: String = "",
    /**
     * 同一轮对话的标识。方案 A 下 AI 的文字消息与图片消息共用一个 turnId，
     * 渲染时视觉上连在一起，删除/重生成也按 turn 处理。
     */
    val turnId: String = "",
) {
    companion object {
        /**
         * 「正在画…」占位标记。
         *
         * 放在实体类上而不是 ViewModel 里，是因为仓储层、备份层、UI 层都要判断它。
         * 如果某次生图被中断（进程被杀），这条占位消息会永久留在库里，
         * 界面上永远转圈，所以启动时要专门清理一遍。
         */
        const val PAINTING_PLACEHOLDER = "__painting__"
    }
}
