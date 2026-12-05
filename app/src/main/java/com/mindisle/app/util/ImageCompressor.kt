package com.mindisle.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.mindisle.app.data.model.ImagePart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 把相册 / 文件里的图片压成可内联发送的 Base64（不含 data: 前缀）。
 *
 * 编码格式用 **WebP**（就是网页普遍用的那种），比 JPEG 同画质小 25-35%，
 * 手机上 4-5MB 的原图通常能压到 200-500KB，肉眼几乎看不出差别。
 *
 * 策略：
 * 1. 先整体读成 ByteArray（decodeStream 只能顺序读一次，缓存后才能反复采样解码）
 * 2. inSampleSize 采样解码，避免原图直接进内存 OOM
 * 3. 长边限制 1600px（WebP 更省空间，可以比 JPEG 保留更多细节）
 * 4. WebP 质量 90 编码；若体积仍超预算，逐级降质到 60，再逐级缩尺寸
 * 5. 同时产出一张长边 1080px / q80 的预览图，存库用于气泡回显与点击查看
 *
 * 若某次 WebP 编码反而比同画质 JPEG 更大（极少见，通常是本身已高度压缩的图），
 * 自动回退用 JPEG，保证不会因为换格式把体积搞大。
 */
object ImageCompressor {

    private const val MAX_EDGE = 1600              // 发给 AI 的图：长边上限
    private const val MIN_EDGE = 480               // 继续降尺寸时的下限
    private const val MAX_BYTES = 1_500_000        // 单张上限 1.5MB
    private const val START_QUALITY = 90
    private const val MIN_QUALITY = 60
    private const val MAX_ROUNDS = 8               // 兜底，避免极端图片死循环

    /** 预览图：长边 1080px / q80，单张约 80-150KB，存库无压力，点开看也清晰 */
    private const val PREVIEW_EDGE = 1080
    private const val PREVIEW_QUALITY = 80

    /**
     * 压缩图片。
     *
     * @param forReference true 表示这张图要作为「图生图参考图」上传给生图接口，
     *   此时固定输出 JPEG（部分生图接口不认 WebP）。聊天发图传 false 即可，
     *   会自动在 WebP 与 JPEG 里选更小的。
     */
    suspend fun compress(
        context: Context,
        uri: Uri,
        forReference: Boolean = false,
    ): Result<ImagePart> = withContext(Dispatchers.IO) {
        // 当前持有的 bitmap，统一在 finally 里回收，避免中途缩放产生多份大图常驻内存
        var current: Bitmap? = null
        var previewBmp: Bitmap? = null
        try {
            // 1) 一次性读成字节数组
            val raw = readAll(context, uri)

            // 2) 采样解码 + 长边限制
            val decoded = decodeWithInSample(raw, MAX_EDGE)
                ?: throw IllegalArgumentException("图片解码失败，可能格式不受支持或文件已损坏")
            current = scaleDown(decoded, MAX_EDGE).also { scaled ->
                if (scaled !== decoded) decoded.recycle()
            }

            // 3) 先做预览图（在降质降尺寸之前，画质最好）
            previewBmp = scaleDown(current!!, PREVIEW_EDGE)
            val previewB64 = Base64.encodeToString(
                encodeWebp(previewBmp, PREVIEW_QUALITY),
                Base64.NO_WRAP,
            )
            if (previewBmp !== current) previewBmp.recycle()
            previewBmp = null

            // 4) 主图编码：先降质，质量到底后再逐步缩小尺寸，直到落在 1.5MB 内
            var quality = START_QUALITY
            var encoded = if (forReference) encodeForReference(current!!, quality)
                else encodeBest(current!!, quality)
            var rounds = 0
            while (encoded.bytes.size > MAX_BYTES && rounds++ < MAX_ROUNDS) {
                if (quality > MIN_QUALITY) {
                    quality = (quality - 10).coerceAtLeast(MIN_QUALITY)
                } else {
                    val bmp = current!!
                    val w = (bmp.width * 0.82f).roundToInt().coerceAtLeast(MIN_EDGE)
                    val h = (bmp.height * 0.82f).roundToInt().coerceAtLeast(MIN_EDGE)
                    if (w == bmp.width && h == bmp.height) break
                    val smaller = Bitmap.createScaledBitmap(bmp, w, h, true)
                    bmp.recycle()
                    current = smaller
                }
                encoded = if (forReference) encodeForReference(current!!, quality)
                    else encodeBest(current!!, quality)
            }

            // 5) Base64 内联，NO_WRAP 不插入换行
            val b64 = Base64.encodeToString(encoded.bytes, Base64.NO_WRAP)
            Result.success(ImagePart(encoded.mime, b64, previewB64))
        } catch (t: Throwable) {
            // 协程取消要正常向上传递，不要吞成一次「压缩失败」
            if (t is CancellationException) throw t
            Result.failure<ImagePart>(IllegalStateException(friendlyMessage(t), t))
        } finally {
            previewBmp?.takeIf { !it.isRecycled }?.recycle()
            current?.takeIf { !it.isRecycled }?.recycle()
        }
    }

    private data class Encoded(val bytes: ByteArray, val mime: String)

    /**
     * WebP 与 JPEG 各编一次，取体积更小的那个。
     * WebP 对照片通常省 25-35%，但对本身已是高压缩比的图偶尔会更大，
     * 这种时候回退 JPEG 才不会「越压越大」。
     *
     * 注意：聊天发图用这个没问题（模型普遍接受 WebP），
     * 但**图生图的参考图**要更保守——部分生图接口只认 PNG/JPEG，
     * 所以参考图走 [encodeForReference] 固定输出 JPEG。
     */
    private fun encodeBest(bitmap: Bitmap, quality: Int): Encoded {
        val webp = encodeWebp(bitmap, quality)
        val jpeg = encodeJpeg(bitmap, quality)
        return if (webp.size <= jpeg.size) {
            Encoded(webp, "image/webp")
        } else {
            Encoded(jpeg, "image/jpeg")
        }
    }

    /**
     * 专门给「图生图参考图」用的编码：固定 JPEG。
     *
     * 生图接口（含 uuapi 的 /v1/images/edits）对 WebP 的支持并不统一，
     * 有些会直接报 unsupported media type。JPEG 是各家都收的保底格式。
     */
    private fun encodeForReference(bitmap: Bitmap, quality: Int): Encoded =
        Encoded(encodeJpeg(bitmap, quality), "image/jpeg")

    /** 读取 uri 全部字节；openInputStream 为空或读取异常时抛出可读异常 */
    private fun readAll(context: Context, uri: Uri): ByteArray {
        val stream: InputStream? = try {
            context.contentResolver.openInputStream(uri)
        } catch (e: SecurityException) {
            throw IllegalArgumentException("没有读取该图片的权限，请重新选择")
        } catch (e: FileNotFoundException) {
            throw IllegalArgumentException("找不到所选图片，文件可能已被删除")
        } catch (e: Throwable) {
            throw IllegalArgumentException("无法打开所选图片：${e.message ?: "请重新选择"}")
        }
        if (stream == null) throw IllegalArgumentException("无法读取所选图片（openInputStream 为空）")

        val bytes = try {
            stream.use { it.readBytes() }
        } catch (t: Throwable) {
            throw IllegalArgumentException("读取图片失败：${t.message ?: "请重新选择"}")
        }
        if (bytes.isEmpty()) throw IllegalArgumentException("所选图片内容为空")
        return bytes
    }

    /** 先只解码边界算 inSampleSize，再按采样率真正解码，避免大图整块进内存 */
    private fun decodeWithInSample(bytes: ByteArray, targetEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, targetEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    /** 按长边取 2 的幂采样率：采样后长边落在 [targetEdge, 2*targetEdge) 之间 */
    private fun sampleSize(width: Int, height: Int, targetEdge: Int): Int {
        val longEdge = max(width, height)
        var sample = 1
        while (longEdge / (sample * 2) >= targetEdge) sample *= 2
        return sample.coerceAtLeast(1)
    }

    /** 精确把长边压到 maxEdge 以内（inSampleSize 只能取 2 的幂，这里补齐） */
    private fun scaleDown(src: Bitmap, maxEdge: Int): Bitmap {
        val longEdge = max(src.width, src.height)
        if (longEdge <= maxEdge) return src
        val ratio = maxEdge.toFloat() / longEdge.toFloat()
        val w = (src.width * ratio).roundToInt().coerceAtLeast(1)
        val h = (src.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun encodeJpeg(bitmap: Bitmap, quality: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, bos)) {
            throw IllegalStateException("图片压缩失败，请换一张图片试试")
        }
        return bos.toByteArray()
    }

    /**
     * WebP 编码。
     * minSdk 26 起系统原生支持 WebP 编码（Android 4.2+ 就有），这里直接调用；
     * 万一某些机型 ROM 不支持返回空数组，回退到 JPEG 保证不会失败。
     */
    private fun encodeWebp(bitmap: Bitmap, quality: Int): ByteArray {
        val bos = ByteArrayOutputStream()
        val ok = runCatching {
            bitmap.compress(Bitmap.CompressFormat.WEBP, quality, bos)
        }.getOrDefault(false)
        val bytes = bos.toByteArray()
        return if (ok && bytes.isNotEmpty()) bytes else encodeJpeg(bitmap, quality)
    }

    /** 把底层异常统一翻译成用户能看懂的消息 */
    private fun friendlyMessage(t: Throwable): String = when (t) {
        is OutOfMemoryError -> "图片过大，内存不足，请换一张更小的图片"
        is IllegalArgumentException, is IllegalStateException -> t.message ?: "图片处理失败"
        else -> t.message?.let { "图片处理失败：$it" } ?: "图片处理失败，请重试"
    }
}
