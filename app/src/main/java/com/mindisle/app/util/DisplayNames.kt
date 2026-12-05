package com.mindisle.app.util

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns

/**
 * 从 SAF（Storage Access Framework）uri 解析真实文件名。
 *
 * 坑：很多文件提供方（系统文件管理器、下载、微信、云盘）返回的 uri 形如
 * `content://com.android.providers.downloads.documents/document/1000289504`，
 * 此时 `uri.lastPathSegment` 是 `document:1000289504` 或纯数字 id，不是文件名。
 * 正确做法是查 [OpenableColumns.DISPLAY_NAME]。
 */
object DisplayNames {

    /** 取显示名；拿不到时逐级回退，最后用 [fallback] */
    fun resolve(context: Context, uri: Uri, fallback: String = "文件"): String {
        // 1) 首选：内容提供方给出的 DISPLAY_NAME（就是用户在文件管理器里看到的那个名字）
        val fromProvider = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull()
        if (!fromProvider.isNullOrBlank()) return fromProvider

        // 2) 回退：从 path 里剥出最后一段，并去掉 `document:` 这类前缀
        val seg = uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.substringAfterLast(':')
            ?.substringBefore('?')
            ?.trim()

        // 3) 再回退：scheme 形如 file:///storage/emulated/0/a/b.md
        val fromPath = uri.path
            ?.substringAfterLast('/')
            ?.substringBefore('?')
            ?.trim()

        return sequenceOf(seg, fromPath)
            .filterNotNull()
            .firstOrNull { it.isNotBlank() && it != "document" && it != "raw" }
            ?: fallback
    }

    /** 按扩展名推断用于展示的格式名，如 md → Markdown */
    fun formatOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "json" -> "JSON"
            "md", "markdown" -> "Markdown"
            "txt" -> "文本"
            "csv" -> "CSV"
            "log" -> "日志"
            "pdf" -> "PDF"
            "doc", "docx" -> "Word"
            "png" -> "PNG"
            "jpg", "jpeg" -> "JPEG"
            "webp" -> "WebP"
            "gif" -> "GIF"
            else -> if (ext.isBlank()) "文件" else ext.uppercase()
        }
    }
}
