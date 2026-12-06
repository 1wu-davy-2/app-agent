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
    /**
     * 与本技能行为指令互斥的技能 id。
     *
     * 双向关系由 [com.mindisle.app.data.Seeds] 保证，读取时任一侧命中即可。
     * 老数据反序列化拿不到这个字段（默认空列表），
     * 所以必须靠 StoreRepo.ensureSkills 在启动时同步，否则冲突检测对老用户失效。
     */
    val conflictsWith: List<String> = emptyList(),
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
    /** 语音朗读音色，默认云希（阳光少年） */
    val voiceId: String = "zh-CN-YunxiNeural",
    /** 语速倍率 0.7–1.5 */
    val voiceSpeed: Float = 1.0f,
    /** 每条 AI 回复自动朗读 */
    val autoSpeak: Boolean = false,
    /** 超过该字数不自动朗读，避免长文一次念很久 */
    val autoSpeakMaxChars: Int = 600,
    /** 打赏提醒开关 */
    val rewardEnabled: Boolean = true,
    /** 本轮阈值：完成这么多轮对话后弹出（每天随机 2–30） */
    val rewardThreshold: Int = 0,
    /** 当天已完成的对话轮数 */
    val rewardRoundCount: Int = 0,
    /** 阈值对应的日期（yyyyMMdd），跨天则重新抽随机数并清零计数 */
    val rewardDateKey: Int = 0,
    /** 是否已弹过（当天只弹一次） */
    val rewardShownToday: Boolean = false,
    /** 生图专用 API Key（密文，与聊天服务商分开） */
    val imageApiKeyEnc: String = "",
    /** 生图中转 Base URL，默认 uuapi */
    val imageBaseUrl: String = "https://uuapi.io/v1",
    /** 上次选过的画布尺寸，下次进来沿用 */
    val imageLastSize: String = "4096x2304",
    /** 上次是否开了 GIF */
    val imageLastGif: Boolean = false,
    /** 上次每帧时长 */
    val imageLastFrameMs: Int = 100,

    // ---------------------------------------------------------------- 备份到 OSS
    //
    // 默认值来自 BuildConfig，也就是构建时从 local.properties / CI Secret 注入的
    // 内置凭证。这样装好就能用，不需要每次手输。
    // 用户在设置页改过的值会覆盖默认值（DataStore 里存了就不再取默认）。

    /** 备份总开关。内置了凭证就默认开启，否则默认关闭等用户配置 */
    val backupEnabled: Boolean = com.mindisle.app.BuildConfig.OSS_BUCKET.isNotBlank(),
    /** 桶名，如 agent-xinyu */
    val backupBucket: String = com.mindisle.app.BuildConfig.OSS_BUCKET,
    /** 地域 ID，如 cn-shanghai。签名必须用它，填错会 403 */
    val backupRegion: String = com.mindisle.app.BuildConfig.OSS_REGION
        .ifBlank { "cn-shanghai" },
    /** Endpoint，如 oss-cn-shanghai.aliyuncs.com（可省略协议头与桶名） */
    val backupEndpoint: String = com.mindisle.app.BuildConfig.OSS_ENDPOINT
        .ifBlank { "oss-cn-shanghai.aliyuncs.com" },
    /** 对象前缀，默认 backup */
    val backupPrefix: String = "backup",
    /**
     * AccessKeyId（明文存，本身不是秘密，仍需配 Secret 才能用）。
     * 留空则运行时用内置凭证（[com.mindisle.app.data.secure.BuiltInSecrets]）。
     */
    val backupAk: String = "",
    /**
     * AccessKeySecret 密文，由 SecretBox 加密后落盘。
     * 内置凭证不写这里——BuildConfig 里本来就是明文，没必要再加密一份。
     * 只有用户在设置页手填的 SK 才会加密存这里，并优先于内置值。
     */
    val backupSkEnc: String = "",
    /** 是否备份图片附件；关闭则只备份文本，最省流量 */
    val backupImages: Boolean = true,
    /**
     * 图片是否仅 WiFi 上传。
     * 默认 false：移动数据和 WiFi 都传，用户不用每次操心。
     * 流量紧张时可以打开。
     */
    val backupImagesWifiOnly: Boolean = false,
    /** 上次连通性测试时间，0 表示从未测过 */
    val backupLastCheckAt: Long = 0,
    /** 上次测试结果，空串表示成功，非空为失败原因（仅本地展示） */
    val backupLastCheckError: String = "",
    /**
     * 历史回填是否已完成。
     *
     * 老用户升级后，库里已有几十上百个会话，这些数据只存在于 Room，
     * 增量逻辑永远碰不到。首次开启备份时要把它们整体补传一遍。
     * 传完置 true；中途被杀则保持 false，下次启动接着补（靠 HEAD 判断已传过的会话）。
     */
    val backupBackfillDone: Boolean = false,

    /**
     * 备份对象路径方案的版本号。
     *
     * 1（或 0，老数据）→ `chats/{convId}.jsonl` + `blobs/xx/sha.ext`
     * 2             → `{标题}_{convId8}/chat.jsonl` + `{标题}_{convId8}/images/sha.ext`
     *
     * 路径一改，老对象就「找不到了」：回填以「新 key 是否存在」为幂等判据，
     * 而 backupBackfillDone 已经是 true，不会重跑——结果新文件夹里只有增量，
     * 历史全缺。所以升级时要把 [backupBackfillDone] 重置一次，
     * 让回填按新路径重新铺一遍（老路径的对象不会被动，用户可自行删除）。
     */
    val backupPathScheme: Int = 1,

    /**
     * 新人引导是否已看完。
     *
     * false 时启动会展示引导；用户看完或主动跳过都置 true，
     * 之后不再自动弹出（设置页仍可重新播放）。
     */
    val onboardingDone: Boolean = false,

    /**
     * 允许模型自动记住关于你的事。
     *
     * 关掉后：不往系统提示词里注入记忆，也不再声明 remember_fact 工具。
     * 已存的记忆不会被删，只是暂时不生效——用户可能只是暂时不想被「盯着」。
     */
    val memoryEnabled: Boolean = true,

    // ---------------------------------------------------------------- 每日提醒
    //
    // 所有字段都必须有默认值：StoreRoot 是整份 JSON 落盘的，
    // 老版本存下的 JSON 里没有这些 key，靠默认值补齐（同 rewardDateKey 的做法），
    // 所以这次加字段不需要任何数据迁移。

    /**
     * 每日提醒总开关。
     *
     * 默认 false 而不是 true：Android 13+ 没授通知权限时打开等于
     * 「开关是开的但永远收不到」——这是最容易让用户以为坏了的状态。
     * 让他主动打开，打开时顺带走一遍权限申请。
     */
    val reminderEnabled: Boolean = false,

    val reminderMorningEnabled: Boolean = true,
    /**
     * 早上提醒时刻，存「当天第几分钟」(0..1439)。
     * 存 Int 不存 "08:30"：不用解析、比较大小直接比、跨时区不歧义。
     */
    val reminderMorningMinute: Int = 8 * 60 + 30,

    val reminderNoonEnabled: Boolean = true,
    /** 中午提醒时刻，默认 12:40 */
    val reminderNoonMinute: Int = 12 * 60 + 40,

    val reminderEveningEnabled: Boolean = true,
    /** 晚上提醒时刻，默认 21:30 */
    val reminderEveningMinute: Int = 21 * 60 + 30,

    /**
     * 当天已发时段的掩码：bit0 早 / bit1 中 / bit2 晚。
     * 用掩码而不是三个 Boolean：一次落盘、不会出现「早发了但晚没重置」的半状态。
     */
    val reminderSentMask: Int = 0,
    /** 掩码对应的日期 yyyyMMdd，跨天清零（同 rewardDateKey 的思路） */
    val reminderDateKey: Int = 0,

    /** 连续被忽略的次数。达到阈值自动降频，避免从「关怀」变成「骚扰」 */
    val reminderIgnoreStreak: Int = 0,
    /** 最近一次成功发出通知的时间戳，用来判断「上一条是不是被忽略了」 */
    val reminderLastSentAt: Long = 0L,
    /** 上次用过的那条文案下标，下次避开它，避免连着两天同一句 */
    val reminderLastCopyIndex: Int = -1,
    /** 用户被自动降频后置 true：只保留晚上一条，直到他重新打开 */
    val reminderQuieted: Boolean = false,
)

@Serializable
data class StoreRoot(
    val providers: List<Provider> = emptyList(),
    val roles: List<Role> = emptyList(),
    val skills: List<Skill> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val version: Int = 1,
)

/**
 * 备份配置的「生效值」：设置页填过就用填的，没填过回落构建时内置的值。
 *
 * 为什么需要它：`AppSettings` 的默认值只在**反序列化缺字段时**生效。
 * 如果用户之前的版本已经把空串存进了 DataStore，光靠默认值永远拿不到内置凭证。
 * 所有读取备份配置的地方都统一走这里，避免各处判断不一致。
 */
val AppSettings.effectiveBackupBucket: String
    get() = backupBucket.ifBlank { com.mindisle.app.BuildConfig.OSS_BUCKET }

val AppSettings.effectiveBackupRegion: String
    get() = backupRegion.ifBlank { com.mindisle.app.BuildConfig.OSS_REGION }
        .ifBlank { "cn-shanghai" }

val AppSettings.effectiveBackupEndpoint: String
    get() = backupEndpoint.ifBlank { com.mindisle.app.BuildConfig.OSS_ENDPOINT }
        .ifBlank { "oss-cn-shanghai.aliyuncs.com" }

val AppSettings.effectiveBackupAk: String
    get() = backupAk.ifBlank {
        // 内置凭证以密文形式存在 BuildConfig，运行时才解密
        com.mindisle.app.data.secure.BuiltInSecrets.accessKeyId
    }

/** 构建时是否注入了内置凭证 */
val AppSettings.hasBuiltInBackupCredentials: Boolean
    get() = com.mindisle.app.data.secure.BuiltInSecrets.hasCredentials

/** 一条待发送给模型的消息 */
/**
 * 一轮对话消息。
 *
 * [reasoningContent] 只在「请求携带 tools」时才需要回传：
 * DeepSeek 官方要求带 tools 的请求必须把历史轮次的 reasoning_content 完整回传，
 * 否则返回 400。不带 tools 时传了也会被忽略，所以默认空串。
 */
data class ChatTurn(
    val role: String,
    val content: String,
    val reasoningContent: String = "",
)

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
    /** 是否注入生图工具声明；模型不支持 tool calling 或多模态时置 false */
    val enableImageTool: Boolean = false,
    /**
     * 是否注入「记住关于用户的事」工具声明。
     *
     * 与 [enableImageTool] 分开，因为门槛不同：生图要模型支持图片输入，
     * 记忆只要支持 function calling。用户关掉记忆开关时这里为 false。
     */
    val enableMemoryTool: Boolean = false,
    /** 工具声明的档位，网关不认时逐级降级重试 */
    val toolFormat: com.mindisle.app.data.remote.ChatTools.Format =
        com.mindisle.app.data.remote.ChatTools.Format.FULL,
) {
    /**
     * 只要声明了任意工具，就触发 DeepSeek 的两条硬性要求：
     * 关思考模式、回传 reasoning_content。传了 tools 却不做这两件事会 400。
     */
    val anyToolEnabled: Boolean get() = enableImageTool || enableMemoryTool
}

sealed interface StreamEvent {
    data class Delta(val text: String) : StreamEvent
    data class Reasoning(val text: String) : StreamEvent
    data class Usage(val promptTokens: Int, val completionTokens: Int) : StreamEvent
    data object Completed : StreamEvent
    data class Failed(val message: String, val retryable: Boolean = true) : StreamEvent
    /** 模型请求调用工具（本轮流结束时统一发出） */
    data class ToolCalls(val calls: List<com.mindisle.app.data.remote.ChatTools.ToolCall>) : StreamEvent
}

// ------------------------------------------------------------------ 生图

/** 一次生图请求的参数 */
data class ImageGenRequest(
    val prompt: String,
    /** [KIND_IMAGE] 静态图 / [KIND_GIF] 动图 */
    val kind: String,
    /** 静态图用，如 4096x2304；GIF 内部会强制 1024x1024 */
    val size: String,
    val frameCount: Int = 16,
    val frameDurationMs: Int = 100,
    /** false 表示图生图 */
    val textToImage: Boolean = true,
    val referenceImages: List<ImagePart> = emptyList(),
) {
    companion object {
        const val KIND_IMAGE = "image"
        const val KIND_GIF = "gif"

        /** 4K 档画布尺寸，宽高均为 16 的倍数 */
        val SIZE_OPTIONS: List<Pair<String, String>> = listOf(
            "4096x2304" to "16:9 · 横版",
            "2304x4096" to "9:16 · 竖版",
            "4096x3072" to "4:3 · 横版",
            "3072x4096" to "3:4 · 竖版",
            "4096x4096" to "1:1 · 方形",
            "4096x1728" to "21:9 · 宽银幕",
        )
    }
}

/** 生图结果：已下载好的字节 + 元信息 */
data class ImageGenResult(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val mimeType: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ImageGenResult) return false
        return bytes.contentEquals(other.bytes) && width == other.width &&
            height == other.height && mimeType == other.mimeType
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + mimeType.hashCode()
        return result
    }
}
