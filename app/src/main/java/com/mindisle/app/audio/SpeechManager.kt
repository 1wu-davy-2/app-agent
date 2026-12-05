package com.mindisle.app.audio

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** 一次朗读的运行时配置，由调用方按当前设置组装 */
data class SpeechConfig(
    val voice: String = Voices.DEFAULT_ID,
    /** 语速倍率，1.0 = 正常 */
    val speed: Float = 1.0f,
    val cacheEnabled: Boolean = true,
)

/**
 * 语音调度器：分句 → 合成 → 串行播放。
 *
 * 设计要点：
 *  - **串行**：同一时刻只有一个合成请求在飞、一个片段在播。Edge 接口并发会 429，
 *    并发播放会让句子乱序。
 *  - **可打断**：[cancel] 立刻停播、清空队列、丢弃在途请求。发新消息、重新生成、
 *    点停止都必须先调它，否则新旧语音会重叠。
 *  - **失败降级**：某句合成失败只跳过该句，不中断整条链；上层可据 [onError] 提示。
 *  - **缓存**：按 音色+语速+文本 的 SHA-256 前 8 字节命名，重复内容不重复花钱。
 */
class SpeechManager(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {

    private val appContext = context.applicationContext
    private val client = EdgeTtsClient()
    private val player = VoicePlayer(appContext)
    private val splitter = SentenceSplitter()
    private val cacheDir = File(appContext.cacheDir, "tts").apply { mkdirs() }

    private var queue: Channel<String>? = null
    private var worker: Job? = null

    /** 正在朗读的消息 id，UI 据此显示"停止"图标 */
    @Volatile
    var activeMessageId: String? = null
        private set

    /** 每合成一句回调一次，用于 UI 高亮当前句（可选） */
    var onSentence: ((String) -> Unit)? = null

    /** 出错回调，参数是给用户看的中文提示 */
    var onError: ((String) -> Unit)? = null

    /** 全部播完回调 */
    var onFinished: (() -> Unit)? = null

    /** 开始一次流式朗读（AI 边生成边说话） */
    fun startStreaming(messageId: String, config: SpeechConfig) {
        cancel()
        activeMessageId = messageId
        splitter.reset()
        val ch = Channel<String>(Channel.UNLIMITED)
        queue = ch
        worker = scope.launch { consume(ch, config) }
    }

    /** 喂入增量文本 */
    fun feed(delta: String) {
        val ch = queue ?: return
        splitter.feed(delta).forEach { ch.trySend(it) }
    }

    /** 流结束 */
    fun finishStreaming() {
        val ch = queue ?: return
        splitter.flush().forEach { ch.trySend(it) }
        ch.close()
        queue = null
    }

    /**
     * 朗读一段完整文本（点气泡上的喇叭时用）。
     * 内部同样走分句 + 串行播放，只是文本一次给全。
     */
    fun speak(messageId: String, text: String, config: SpeechConfig) {
        cancel()
        activeMessageId = messageId
        splitter.reset()
        val ch = Channel<String>(Channel.UNLIMITED)
        queue = ch
        splitter.feed(text).forEach { ch.trySend(it) }
        splitter.flush().forEach { ch.trySend(it) }
        ch.close()
        queue = null
        worker = scope.launch { consume(ch, config) }
    }

    /** 试听音色：直接播打包在 res/raw 的样音，不消耗接口 */
    fun previewVoice(resId: Int) {
        cancel()
        worker = scope.launch {
            runCatching { player.playRaw(resId) }
            activeMessageId = null
        }
    }

    /** 打断：停播 + 清空 + 丢弃在途请求 */
    fun cancel() {
        queue?.close()
        queue = null
        worker?.cancel()
        worker = null
        player.stop()
        activeMessageId = null
        splitter.reset()
    }

    fun release() {
        cancel()
        player.stop()
    }

    val isSpeaking: Boolean get() = activeMessageId != null

    // ------------------------------------------------------------ 内部

    private suspend fun consume(ch: Channel<String>, config: SpeechConfig) {
        var played = false
        try {
            for (sentence in ch) {
                val file = cacheFile(config, sentence)
                if (!file.exists() || file.length() == 0L) {
                    val res = client.synthesize(
                        text = sentence,
                        voice = config.voice,
                        rate = rateOf(config.speed),
                        pitch = "+0Hz",
                    )
                    res.onFailure { e ->
                        onError?.callSafely(e.message ?: "语音合成失败")
                        // 跳过这句，继续下一句，不让整条链卡死
                        return@onFailure
                    }
                    val bytes = res.getOrNull() ?: continue
                    withContext(Dispatchers.IO) {
                        runCatching { file.writeBytes(bytes) }
                    }
                }
                if (file.length() == 0L) continue
                onSentence?.callSafely(sentence)
                played = true
                player.play(file)
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            // 正常打断，不报错
        } finally {
            if (played) runCatching { onFinished?.invoke() }
            activeMessageId = null
        }
    }

    private fun cacheFile(config: SpeechConfig, text: String): File {
        if (!config.cacheEnabled) {
            return File.createTempFile("tts_", ".mp3", cacheDir)
        }
        val key = "${config.voice}|${config.speed}|$text"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray())
            .take(8)
            .joinToString("") { "%02x".format(it) }
        return File(cacheDir, "$digest.mp3")
    }

    /** 1.0 → "+0%"，1.16 → "+16%"，0.9 → "-10%" */
    private fun rateOf(speed: Float): String {
        val pct = ((speed - 1f) * 100).toInt().coerceIn(-50, 100)
        return if (pct >= 0) "+$pct%" else "$pct%"
    }

    private inline fun ((String) -> Unit).callSafely(v: String) {
        runCatching { this(v) }
    }
}
