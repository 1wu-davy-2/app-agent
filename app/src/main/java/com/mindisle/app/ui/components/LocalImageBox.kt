package com.mindisle.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 从本地文件加载图片并按目标宽度采样解码。
 *
 * 不引入 coil / glide：只用 BitmapFactory 的 inSampleSize，
 * 按「显示宽度 × 2（高密度屏）」算采样率，避免 4K 原图整块进内存。
 *
 * ## 为什么不手动 recycle
 *
 * Compose 的 [BitmapPainter] 把 bitmap 交给 RenderNode 做异步绘制，
 * 手动 `recycle()` 会在下一帧绘制时抛
 * `Canvas: trying to use a recycled bitmap` 而闪退。
 * Android 8.0（本项目 minSdk 26）起 bitmap 像素内存已由 GC 管理，
 * 只要不再持有引用就会被回收，**不需要也不应该手动 recycle**。
 */
@Composable
fun LocalImageBox(
    filePath: String,
    modifier: Modifier = Modifier,
    aspectRatio: Float = 0f,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val bmp by produceState<Bitmap?>(initialValue = null, filePath) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val f = File(filePath)
                if (!f.exists() || f.length() == 0L) return@runCatching null
                // 先读边界，算采样率
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(filePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

                val target = 720
                var sample = 1
                val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
                while (longEdge / (sample * 2) >= target) sample *= 2

                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeFile(filePath, opts)
            }.getOrNull()
        }
    }

    val painter = bmp?.let { BitmapPainter(it.asImageBitmap()) }

    Box(
        modifier
            .then(if (aspectRatio > 0f) Modifier.aspectRatio(aspectRatio) else Modifier)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (painter != null) {
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text("载入中", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
