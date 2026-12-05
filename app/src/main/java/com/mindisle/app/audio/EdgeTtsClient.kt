package com.mindisle.app.audio

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Edge 朗读接口客户端。
 *
 * 说明：这是微软 Edge「大声朗读」所用的 WebSocket 接口，音色与 Azure 神经网络语音
 * 完全一致，但属于**非官方协议**，微软可能随时调整鉴权。因此：
 *  - 所有失败都必须能被上层捕获并降级到系统 TTS
 *  - 令牌算法（Sec-MS-GEC）失效时，症状通常是握手 403
 *
 * 协议要点：
 *  1. 用 SHA256(ticks + TrustedClientToken) 生成 Sec-MS-GEC，ticks 按 5 分钟取整
 *  2. 连上后先发 speech.config（指定输出 mp3 24kHz）
 *  3. 再发 ssml 帧，服务端回若干二进制音频帧
 *  4. 收到 Path:turn.end 文本帧表示结束
 */
class EdgeTtsClient(
    private val client: OkHttpClient = defaultClient(),
) {

    companion object {
        private const val TRUSTED_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
        private const val WSS_URL =
            "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
        private const val ORIGIN = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold"

        /** 与 SecMsGec.SEC_MS_GEC_VERSION 中的版本号保持一致 */
        private const val CHROMIUM_FULL_VERSION = "143.0.3650.75"
        private const val CHROMIUM_MAJOR = "143"

        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/$CHROMIUM_MAJOR.0.0.0 Safari/537.36 " +
                "Edg/$CHROMIUM_MAJOR.0.0.0"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        /** 随机 MUID，服务端会校验 Cookie 存在 */
        private fun muid(): String {
            val bytes = ByteArray(16)
            java.security.SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
        }
    }

    /**
     * 合成一段文本，返回 mp3 字节。
     * [voice] 传完整 voice 名，如 zh-CN-YunxiNeural。
     * [rate] 形如 "+16%" / "-10%"；[pitch] 形如 "-3Hz"。
     */
    suspend fun synthesize(
        text: String,
        voice: String,
        rate: String = "+0%",
        pitch: String = "+0Hz",
        volume: String = "+0%",
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching { synthesizeBlocking(text, voice, rate, pitch, volume) }
    }

    private fun synthesizeBlocking(
        text: String,
        voice: String,
        rate: String,
        pitch: String,
        volume: String,
    ): ByteArray {
        if (text.isBlank()) throw IOException("待合成文本为空")

        val connectionId = UUID.randomUUID().toString().replace("-", "")
        val url = "$WSS_URL?TrustedClientToken=$TRUSTED_TOKEN" +
            "&ConnectionId=$connectionId" +
            "&Sec-MS-GEC=${SecMsGec.generate()}" +
            "&Sec-MS-GEC-Version=${SecMsGec.SEC_MS_GEC_VERSION}"

        val req = Request.Builder()
            .url(url)
            .header("Origin", ORIGIN)
            .header("User-Agent", USER_AGENT)
            .header("Pragma", "no-cache")
            .header("Cache-Control", "no-cache")
            .header("Accept-Encoding", "gzip, deflate, br, zstd")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Cookie", "muid=${muid()};")
            .build()

        val audio = ByteArrayOutputStream()
        val done = CountDownLatch(1)
        val failed = AtomicBoolean(false)
        var error: String? = null

        val listener = object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: okhttp3.Response) {
                ws.send(configFrame())
                ws.send(ssmlFrame(text, voice, rate, pitch, volume))
            }

            override fun onMessage(ws: WebSocket, text: String) {
                // 结束标记形如：X-RequestId:xxx\r\nPath:turn.end
                if (text.contains("Path:turn.end")) {
                    done.countDown()
                    ws.close(1000, null)
                }
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                // 二进制帧带 2 字节长度头 + \r\n 分隔的头部，后面才是音频
                val data = bytes.toByteArray()
                val headerEnd = indexOfHeaderEnd(data)
                if (headerEnd < 0) {
                    audio.write(data)
                } else {
                    val bodyStart = headerEnd + 4
                    if (bodyStart < data.size) audio.write(data, bodyStart, data.size - bodyStart)
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: okhttp3.Response?) {
                error = when {
                    response?.code == 403 -> "Edge 接口拒绝访问（403），可能是鉴权算法已变更"
                    response != null -> "连接失败（HTTP ${response.code}）"
                    else -> t.message ?: "网络错误"
                }
                failed.set(true)
                done.countDown()
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                done.countDown()
            }
        }

        val ws = client.newWebSocket(req, listener)
        try {
            if (!done.await(60, TimeUnit.SECONDS)) {
                ws.cancel()
                throw IOException("合成超时")
            }
        } catch (e: InterruptedException) {
            ws.cancel()
            throw IOException("合成被中断")
        }
        ws.cancel()

        if (failed.get()) throw IOException(error ?: "合成失败")
        val out = audio.toByteArray()
        if (out.isEmpty()) throw IOException("未收到音频数据")
        return out
    }

    /** 二进制帧头结束位置（找 \r\n\r\n） */
    private fun indexOfHeaderEnd(b: ByteArray): Int {
        for (i in 0 until b.size - 3) {
            if (b[i] == 13.toByte() && b[i + 1] == 10.toByte() &&
                b[i + 2] == 13.toByte() && b[i + 3] == 10.toByte()
            ) return i
        }
        return -1
    }

    private fun ts(): String {
        val fmt = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    private fun configFrame(): String =
        "X-Timestamp:${ts()}\r\n" +
            "Content-Type:application/json; charset=utf-8\r\n" +
            "Path:speech.config\r\n\r\n" +
            """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""

    private fun ssmlFrame(
        text: String,
        voice: String,
        rate: String,
        pitch: String,
        volume: String,
    ): String {
        val reqId = UUID.randomUUID().toString().replace("-", "")
        val lang = voice.substringBefore("-Neural").let {
            // zh-CN / zh-HK / zh-TW
            it
        }
        val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='$lang'>" +
            "<voice name='$voice'>" +
            "<prosody rate='$rate' pitch='$pitch' volume='$volume'>" +
            escapeXml(text) +
            "</prosody></voice></speak>"
        return "X-RequestId:$reqId\r\n" +
            "Content-Type:application/ssml+xml\r\n" +
            "X-Timestamp:${ts()}Z\r\n" +
            "Path:ssml\r\n\r\n" +
            ssml
    }

    private fun escapeXml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("'", "&apos;")
        .replace("\"", "&quot;")
}
