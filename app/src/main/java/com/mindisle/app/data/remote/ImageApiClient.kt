package com.mindisle.app.data.remote

import android.util.Base64
import com.mindisle.app.data.model.ImageGenRequest
import com.mindisle.app.data.model.ImageGenResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * 生图 API 客户端（uuapi 中转，OpenAI Images 协议）。
 *
 * ## 实测结论（2026-12-05，用真实 Key 跑通）
 * - 端点：`POST /v1/images/generations`
 * - 静态图返回 `data[0].url`，**GIF 返回 `data[0].b64_json`** —— 两者必须都兼容。
 * - `url` 有效期 30 天，拿到要立刻下载存本地。
 * - GIF 实际出图被上游压到约 324×294，传 1024x1024 无效。
 * - `quality: "high"` 被接受。
 * - `frame_count` 2–16、`frame_duration_ms` 20–2000（按 10ms 取整）。
 */
class ImageApiClient(
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        // 生图慢，GIF 尤其慢，给足 5 分钟
        .readTimeout(300, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    /**
     * 发起一次生成。成功时返回图片字节与元信息（已下载完，调用方直接落盘）。
     */
    suspend fun generate(
        baseUrl: String,
        apiKey: String,
        req: ImageGenRequest,
    ): Result<ImageGenResult> = withContext(Dispatchers.IO) {
        runCatching {
            // 图生图走 /v1/images/edits，文生图走 /v1/images/generations
            val isEdit = !req.textToImage && req.referenceImages.isNotEmpty()
            val url = if (isEdit) buildEditEndpoint(baseUrl) else buildEndpoint(baseUrl)
            val body = buildBody(req).toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())

            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()

            client.newCall(request).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(httpError(resp.code, text))
                }
                parseResult(text)
            }
        }
    }

    /** 图生图端点：/v1/images/edits */
    private fun buildEditEndpoint(baseUrl: String): String {
        val b = baseUrl.trim().trimEnd('/')
        return when {
            b.endsWith("/images/edits") -> b
            b.endsWith("/images/generations") -> b.removeSuffix("/generations") + "/edits"
            b.endsWith("/v1") -> "$b/images/edits"
            else -> "$b/v1/images/edits"
        }
    }

    // ---------------------------------------------------------------- 请求体

    private fun buildBody(req: ImageGenRequest): JsonObject = buildJsonObject {
        val isEdit = !req.textToImage && req.referenceImages.isNotEmpty()

        put("model", MODEL_ID)
        put("prompt", req.prompt)
        put("quality", "high")
        put("n", 1)

        if (req.kind == ImageGenRequest.KIND_GIF) {
            // GIF 专用：格式 + 帧数 + 每帧时长
            put("output_format", "gif")
            put("frame_count", req.frameCount.coerceIn(2, 16))
            // 按 10ms 取整，夹在 20–2000
            put("frame_duration_ms", roundTo10(req.frameDurationMs))
            // GIF 每帧固定正方形，比例参数不生效
            put("size", "1024x1024")
        } else {
            put("size", req.size)
        }

        // 文档里 generations 与 edits 都支持 response_format，统一带上，
        // 避免上游默认返回 b64 时白等一次大体积响应
        if (req.kind != ImageGenRequest.KIND_GIF) {
            put("response_format", "url")
        }

        // 图生图：参考图以 Base64 data URI 放进 images 数组
        if (isEdit) {
            putJsonArray("images") {
                req.referenceImages.take(16).forEach { ref ->
                    add(buildJsonObject {
                        put("image_url", "data:${ref.mimeType};base64,${ref.base64}")
                    })
                }
            }
        }
    }

    private fun roundTo10(ms: Int): Int {
        val rounded = (ms / 10) * 10
        return rounded.coerceIn(20, 2000)
    }

    // ---------------------------------------------------------------- 响应解析

    /**
     * 响应可能带 url，也可能带 b64_json，实测两种都会出现，所以都要处理。
     */
    private suspend fun parseResult(text: String): ImageGenResult {
        val root = json.parseToJsonElement(text).jsonObject
        val data = root["data"]?.jsonArray
            ?: throw IllegalStateException("返回里没有 data 字段：${text.take(200)}")
        val first = data.firstOrNull()?.jsonObject
            ?: throw IllegalStateException("返回的 data 为空")

        val b64 = first["b64_json"]?.jsonPrimitive?.contentOrNull
        val url = first["url"]?.jsonPrimitive?.contentOrNull
        val w = first["width"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        val h = first["height"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        val fmt = first["format"]?.jsonPrimitive?.contentOrNull.orEmpty()

        val bytes = when {
            !b64.isNullOrBlank() -> Base64.decode(b64, Base64.DEFAULT)
            !url.isNullOrBlank() -> download(url)
            else -> throw IllegalStateException("返回里既没有 url 也没有 b64_json")
        }
        if (bytes.isEmpty()) throw IllegalStateException("图片内容为空")

        return ImageGenResult(
            bytes = bytes,
            width = w,
            height = h,
            // 用文件头兜底判断真实格式，不盲信 format 字段
            mimeType = sniffMime(bytes, fmt),
        )
    }

    private fun download(url: String): ByteArray {
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("下载生成结果失败（HTTP ${resp.code}）")
            return resp.body?.bytes() ?: throw IllegalStateException("下载生成结果为空")
        }
    }

    /** 用魔数判断真实格式：GIF / PNG / JPEG / WEBP */
    private fun sniffMime(bytes: ByteArray, hint: String): String {
        if (bytes.size >= 6) {
            val gif = bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte()
            if (gif) return "image/gif"
            val png = bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()
            if (png) return "image/png"
            val jpg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
            if (jpg) return "image/jpeg"
            if (bytes.size >= 12) {
                val riff = String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF"
                val webp = String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
                if (riff && webp) return "image/webp"
            }
        }
        return when (hint.lowercase()) {
            "gif" -> "image/gif"
            "jpeg", "jpg" -> "image/jpeg"
            "webp" -> "image/webp"
            else -> "image/png"
        }
    }

    /** 把 HTTP 错误翻成用户能看懂的话 */
    private fun httpError(code: Int, body: String): String {
        val apiMsg = runCatching {
            val o = json.parseToJsonElement(body).jsonObject
            o["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                ?: o["message"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()

        val head = when (code) {
            401 -> "API Key 无效或已过期"
            403 -> "该 Key 没有生图权限（或模型未定价）"
            404 -> "接口不存在，检查 Base URL 或该分组不支持生图"
            413 -> "请求体过大（参考图太多或太大）"
            429 -> "请求太频繁或额度不足"
            in 500..599 -> "上游服务异常，稍后重试"
            else -> "生成失败（HTTP $code）"
        }
        return if (apiMsg.isNullOrBlank()) head else "$head：$apiMsg"
    }

    /** 容错用户把完整端点粘进 Base URL 的情况 */
    private fun buildEndpoint(baseUrl: String): String {
        val b = baseUrl.trim().trimEnd('/')
        return when {
            b.endsWith("/images/generations") -> b
            b.endsWith("/v1") -> "$b/images/generations"
            else -> "$b/v1/images/generations"
        }
    }

    companion object {
        /** 模型写死，UI 上不暴露选择 */
        const val MODEL_ID = "gpt-image-2.6"
        /** 默认中转地址 */
        const val DEFAULT_BASE_URL = "https://uuapi.io/v1"
    }
}
