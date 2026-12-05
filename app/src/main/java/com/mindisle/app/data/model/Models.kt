package com.mindisle.app.data.model

import kotlinx.serialization.Serializable
import java.util.UUID

/** 协议类型：OpenAI 兼容 / OpenAI Responses API / Anthropic 原生 */
object Protocol {
    const val OPENAI = "openai"
    const val RESPONSES = "responses"
    const val ANTHROPIC = "anthropic"
}

@Serializable
data class ModelConfig(
    val id: String = UUID.randomUUID().toString(),
    /** 真实 model 名称，如 gpt-4o / claude-sonnet-4-20250514 */
    val modelId: String,
    val displayName: String = "",
    /** 上下文窗口，默认 1M 大窗口 */
    val contextWindow: Int = 1_000_000,
    val maxOutputTokens: Int = 65_536,
    val temperature: Float = 0.8f,
    val topP: Float = 0.95f,
    val enabled: Boolean = true,
    val supportsVision: Boolean = false,
    val note: String = "",
) {
    val label: String get() = displayName.ifBlank { modelId }
    val key: String get() = "$modelId"
}

@Serializable
data class Provider(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val protocol: String = Protocol.OPENAI,
    val baseUrl: String,
    /** 密文，落盘前由 SecretBox 加密 */
    val apiKeyEnc: String = "",
    val models: List<ModelConfig> = emptyList(),
    val extraHeaders: Map<String, String> = emptyMap(),
    val createdAt: Long = System.currentTimeMillis(),
    val lastFetchedAt: Long = 0L,
) {
    fun modelById(id: String): ModelConfig? = models.firstOrNull { it.id == id }
}

@Serializable
data class Role(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val emoji: String = "💬",
    val description: String = "",
    val systemPrompt: String = "",
    val greeting: String = "",
    val temperature: Float? = null,
    val builtIn: Boolean = false,
    val accentIndex: Int = 0,
)

@Serializable
data class Skill(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val category: String = "通用",
    val triggers: List<String> = emptyList(),
    val prompt: String,
    val enabled: Boolean = true,
    val builtIn: Boolean = false,
    val order: Int = 0,
)

@Serializable
data class AppSettings(
    val themeMode: String = "system",       // system | light | dark
    val accent: String = "violet",          // violet | teal | amber | rose
    val fontScale: Float = 1.0f,
    val streaming: Boolean = true,
    val autoTitle: Boolean = true,
    val sendOnEnter: Boolean = false,
    val historyBudgetRatio: Float = 0.55f,
    val defaultProviderId: String = "",
    val defaultModelId: String = "",
    val defaultRoleId: String = "role_companion",
    val haptics: Boolean = true,
    val showTokenMeter: Boolean = true,
    val keepScreenOnWhileStreaming: Boolean = true,
)

@Serializable
data class StoreRoot(
    val providers: List<Provider> = emptyList(),
    val roles: List<Role> = emptyList(),
    val skills: List<Skill> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val version: Int = 1,
)

/** 一条待发送给模型的消息 */
data class ChatTurn(val role: String, val content: String)

/**
 * 一张待发送的图片：base64 不含 data: 前缀。
 * [thumbBase64] 是同一张图的预览副本（长边 1080px / WebP q80），
 * 仅用于气泡回显与点击放大查看——不把原图存库，避免几十 MB 的 Base64 撑爆 Room。
 */
data class ImagePart(
    val mimeType: String,
    val base64: String,
    val thumbBase64: String = "",
)

data class ChatRequest(
    val protocol: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val system: String,
    val turns: List<ChatTurn>,
    val temperature: Float,
    val topP: Float,
    val maxTokens: Int,
    val extraHeaders: Map<String, String> = emptyMap(),
    /** 随最后一条 user 消息一起内联发送的图片（Base64，不上传服务器） */
    val images: List<ImagePart> = emptyList(),
)

sealed interface StreamEvent {
    data class Delta(val text: String) : StreamEvent
    data class Reasoning(val text: String) : StreamEvent
    data class Usage(val promptTokens: Int, val completionTokens: Int) : StreamEvent
    data object Completed : StreamEvent
    data class Failed(val message: String, val retryable: Boolean = true) : StreamEvent
}
