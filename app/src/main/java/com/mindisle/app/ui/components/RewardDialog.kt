package com.mindisle.app.ui.components

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mindisle.app.R
import com.mindisle.app.ui.theme.LocalExtendedColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.graphics.BitmapFactory

/**
 * 打赏提醒弹窗。
 *
 * 只在「完成一轮对话」后由 [com.mindisle.app.vm.AppViewModel.onConversationRoundFinished]
 * 触发，每天最多一次，频率由当天随机阈值控制。
 *
 * 用户可以把赞赏码保存到相册（用微信扫一扫相册里的图即可），或直接关闭。
 */
@Composable
fun RewardDialog(
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onSaveFailed: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rewardBitmap = androidx.compose.runtime.remember {
        BitmapFactory.decodeResource(context.resources, R.drawable.reward_qr).asImageBitmap()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .padding(horizontal = 28.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(MaterialTheme.colorScheme.surface),
        ) {
            // 关闭按钮
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.muted.copy(alpha = 0.10f))
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "关闭",
                        tint = ext.muted,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            Column(
                Modifier.padding(horizontal = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "UP 创作不易",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "如果心屿陪到你了，可以给个支持\n我会继续把它做得更好",
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    color = ext.muted,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))

                // 赞赏码（原图 1046×640：已裁掉底部"的赞赏码"黄条和多余留白）
                Image(
                    bitmap = rewardBitmap,
                    contentDescription = "赞赏码",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1046f / 640f)
                        .clip(RoundedCornerShape(14.dp)),
                )

                Spacer(Modifier.height(10.dp))
                Text(
                    "长按或点下方按钮保存，用微信「扫一扫 → 相册」识别",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = ext.muted.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(14.dp))
            }

            // 操作区
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(ext.muted.copy(alpha = 0.10f))
                        .clickable { onDismiss() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("以后再说", fontSize = 13.sp, color = ext.muted)
                }
                Row(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { saveRewardQr(context) }
                                if (ok) onSaved() else onSaveFailed()
                            }
                        },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "保存图片",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * 把赞赏码写入系统相册。
 * Android 10+ 用 MediaStore（无需权限）；更低版本写到公共 Pictures 目录。
 */
private fun saveRewardQr(context: Context): Boolean = runCatching {
    val name = "mindisle_reward_${System.currentTimeMillis()}.jpg"
    val bmp = BitmapFactory.decodeResource(context.resources, R.drawable.reward_qr)
        ?: return false

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MindIsle")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
        ) ?: return false
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out)
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        true
    } else {
        val dir = java.io.File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "MindIsle"
        )
        if (!dir.exists()) dir.mkdirs()
        val f = java.io.File(dir, name)
        f.outputStream().use { out ->
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out)
        }
        // 通知相册刷新
        android.media.MediaScannerConnection.scanFile(
            context, arrayOf(f.absolutePath), arrayOf("image/jpeg"), null
        )
        true
    }
}.getOrDefault(false)
