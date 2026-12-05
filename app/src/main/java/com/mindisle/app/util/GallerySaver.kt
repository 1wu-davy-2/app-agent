package com.mindisle.app.util

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 保存图片到系统相册。
 *
 * - Android 10+（Q）用 MediaStore 的 RELATIVE_PATH，**不需要任何存储权限**
 * - Android 9 及以下写公共 Pictures 目录，需 WRITE_EXTERNAL_STORAGE
 *   （本项目 minSdk 26，这部分分支仍保留）
 *
 * 之所以抽成公共工具：查看页、聊天图片气泡、赞赏码三处都要保存，
 * 之前只有赞赏码实现了，其他两处点了没反应。
 */
object GallerySaver {

    /** 从本地文件保存到相册；返回是否成功 */
    suspend fun saveFile(context: Context, filePath: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val f = File(filePath)
                if (!f.exists() || f.length() == 0L) return@runCatching false
                val bmp = BitmapFactory.decodeFile(filePath) ?: return@runCatching false
                val ext = f.extension.lowercase().ifBlank { "png" }
                val ok = saveBitmap(context, bmp, ext)
                // 不手动 recycle：交给 GC，避免与任何在绘制的 painter 冲突
                ok
            }.getOrDefault(false)
        }

    /** 从 Bitmap 保存；ext 决定扩展名与压缩格式（gif 走 PNG 兜底，静帧可接受） */
    suspend fun saveBitmap(context: Context, bmp: Bitmap, ext: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val isJpg = ext.equals("jpg", true) || ext.equals("jpeg", true)
                val suffix = if (isJpg) "jpg" else "png"
                val mime = if (isJpg) "image/jpeg" else "image/png"
                val fmt = if (isJpg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
                val name = "mindisle_${System.currentTimeMillis()}.$suffix"
                writeToGallery(context, bmp, name, mime, fmt)
            }.getOrDefault(false)
        }

    private fun writeToGallery(
        context: Context,
        bmp: Bitmap,
        name: String,
        mime: String,
        fmt: Bitmap.CompressFormat,
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/MindIsle"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
            ) ?: return false
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bmp.compress(fmt, 95, out)
            } ?: return false
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            return true
        }

        // Android 9 及以下
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "MindIsle"
        )
        if (!dir.exists()) dir.mkdirs()
        val f = File(dir, name)
        f.outputStream().use { out -> bmp.compress(fmt, 95, out) }
        android.media.MediaScannerConnection.scanFile(
            context, arrayOf(f.absolutePath), arrayOf(mime), null
        )
        return true
    }
}
