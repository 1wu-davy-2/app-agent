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
 * 策略：先整体读成 ByteArray（decodeStream 只能顺序读一次，缓存后才能反复采样解码）
 * → BitmapFactory.Options.inSampleSize 采样解码，避免原图直接进内存导致 OOM
 * → 长边限制 1280px → JPEG 质量 80 → 若仍超过 1.5MB 继续降质 / 降尺寸。
 * 全过程在 Dispatchers.IO，任何异常都转成带可读消息的 Result.failure。
 */
object ImageCompressor {

    private const val MAX_EDGE = 1280              // 长边上限（px）
    private const val MIN_EDGE = 320               // 继续降尺寸时的下限
    private const val MAX_BYTES = 1_500_000        // 1.5MB
    private const val START_QUALITY = 80
    private const val MIN_QUALITY = 40
    private const val MAX_ROUNDS = 10              // 兜底，避免极端图片死循环

    /** 回显缩略图：长边 240px / q70，单张约 10-20KB，存库无压力 */
    private const val THUMB_EDGE = 240
    private const val THUMB_QUALITY = 70

    suspend fun compress(
        context: Context,
        uri: Uri,
    ): Result<ImagePart> = withContext(Dispatchers.IO) {
        // 当前持有的 bitmap，统一在 finally 里回收，避免中途缩放产生多份大图常驻内存
        var current: Bitmap? = null
        var thumbBmp: Bitmap? = null
        try {
            // 1) 一次性读成字节数组
            val raw = readAll(context, uri)

            // 2) 采样解码 + 长边限制
            val decoded = decodeWithInSample(raw, MAX_EDGE)
                ?: throw IllegalArgumentException("图片解码失败，可能格式不受支持或文件已损坏")
            current = scaleDown(decoded, MAX_EDGE).also { scaled ->
                if (scaled !== decoded) decoded.recycle()
            }

            // 3) 先做一张小缩略图（在降质降尺寸之前，画质最好）
            thumbBmp = scaleDown(current!!, THUMB_EDGE)
            val thumbB64 = Base64.encodeToString(
                encodeJpeg(thumbBmp, THUMB_QUALITY),
                Base64.NO_WRAP,
            )
            if (thumbBmp !== current) thumbBmp.recycle()
            thumbBmp = null

            // 4) JPEG 压缩：先降质，质量到底后再逐步缩小尺寸，直到落在 1.5MB 内
            var quality = START_QUALITY
            var jpeg = encodeJpeg(current!!, quality)
            var rounds = 0
            while (jpeg.size > MAX_BYTES && rounds++ < MAX_ROUNDS) {
                if (quality > MIN_QUALITY) {
                    quality = (quality - 15).coerceAtLeast(MIN_QUALITY)
                } else {
                    val bmp = current!!
                    val w = (bmp.width * 0.8f).roundToInt().coerceAtLeast(MIN_EDGE)
                    val h = (bmp.height * 0.8f).roundToInt().coerceAtLeast(MIN_EDGE)
                    if (w == bmp.width && h == bmp.height) break
                    val smaller = Bitmap.createScaledBitmap(bmp, w, h, true)
                    bmp.recycle()
                    current = smaller
                }
                jpeg = encodeJpeg(current!!, quality)
            }

            // 5) Base64 内联，NO_WRAP 不插入换行
            val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
            Result.success(ImagePart("image/jpeg", b64, thumbB64))
        } catch (t: Throwable) {
            // 协程取消要正常向上传递，不要吞成一次「压缩失败」
            if (t is CancellationException) throw t
            Result.failure<ImagePart>(IllegalStateException(friendlyMessage(t), t))
        } finally {
            thumbBmp?.takeIf { !it.isRecycled }?.recycle()
            current?.takeIf { !it.isRecycled }?.recycle()
        }
    }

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

    /** 把底层异常统一翻译成用户能看懂的消息 */
    private fun friendlyMessage(t: Throwable): String = when (t) {
        is OutOfMemoryError -> "图片过大，内存不足，请换一张更小的图片"
        is IllegalArgumentException, is IllegalStateException -> t.message ?: "图片处理失败"
        else -> t.message?.let { "图片处理失败：$it" } ?: "图片处理失败，请重试"
    }
}
