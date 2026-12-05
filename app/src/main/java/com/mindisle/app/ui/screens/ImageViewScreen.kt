package com.mindisle.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.data.db.ImageWorkEntity
import com.mindisle.app.ui.components.HairlineDivider
import com.mindisle.app.ui.components.LocalImageBox
import com.mindisle.app.ui.components.Pill
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel
import kotlinx.coroutines.launch

/** 单张作品查看：大图 + 提示词 + 保存 / 重新编辑 */
@Composable
fun ImageViewScreen(
    vm: AppViewModel,
    workId: String,
    onBack: () -> Unit,
    onReEdit: (String) -> Unit,
) {
    val ext = LocalExtendedColors.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val works by vm.imageWorks.collectAsStateWithLifecycle(initialValue = emptyList())
    val work = works.firstOrNull { it.id == workId }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack, "返回",
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onBack() }
                    .padding(10.dp)
                    .size(21.dp),
            )
            Spacer(Modifier.width(2.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "查看",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                if (work != null) {
                    Text(
                        (if (work.kind == "gif") "GIF" else "PNG") +
                            " · ${work.width}×${work.height}",
                        fontSize = 11.sp,
                        color = ext.muted,
                    )
                }
            }
            Icon(
                Icons.Rounded.Delete, "删除",
                tint = ext.danger.copy(alpha = 0.8f),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { confirmDelete = true }
                    .padding(9.dp)
                    .size(19.dp),
            )
        }
        HairlineDivider()

        if (work == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("作品不存在或已删除", fontSize = 12.sp, color = ext.muted)
            }
            return@Column
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            LocalImageBox(
                filePath = work.filePath,
                aspectRatio = if (work.width > 0 && work.height > 0)
                    work.width.toFloat() / work.height.toFloat() else 3f / 4f,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, ext.hairline, RoundedCornerShape(12.dp)),
            )

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(
                    if (work.kind == "gif") "GIF" else "PNG",
                    color = if (work.kind == "gif") ext.success else MaterialTheme.colorScheme.primary,
                    filled = true,
                )
                Spacer(Modifier.width(6.dp))
                if (work.kind == "gif") {
                    Text(
                        "${work.frameCount} 帧 · ${"%.1f".format(work.frameCount * work.frameDurationMs / 1000f)}s",
                        fontSize = 10.5.sp,
                        color = ext.muted,
                    )
                } else {
                    Text(
                        formatBytes(work.sizeBytes),
                        fontSize = 10.5.sp,
                        color = ext.muted,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    if (work.textToImage) "文生图" else "图生图",
                    fontSize = 10.sp,
                    color = ext.muted.copy(alpha = 0.75f),
                )
            }

            Spacer(Modifier.height(14.dp))
            Text(
                "提示词",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = ext.muted,
            )
            Spacer(Modifier.height(7.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, ext.hairline, RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Text(
                    work.prompt,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(16.dp))

            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, ext.hairline, RoundedCornerShape(12.dp))
                    .clickable {
                        scope.launch {
                            val ok = com.mindisle.app.util.GallerySaver.saveFile(
                                context, work.filePath
                            )
                            vm.showToast(
                                if (ok) "已保存到相册 · Pictures/MindIsle"
                                else "保存失败，请检查相册权限"
                            )
                        }
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("⬇ 保存到相册", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable { onReEdit(work.prompt) },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Edit, null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "重新编辑生成",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmDelete) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这张作品？") },
            text = { Text("本地文件也会一起删除，无法恢复。") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    vm.deleteImageWork(workId)
                    confirmDelete = false
                    onBack()
                }) { Text("删除", color = ext.danger) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmDelete = false }) {
                    Text("取消")
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024f / 1024f)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

/**
 * 生图 API Key 设置页。
 * 模型与 Base URL 都写死，这里只让用户填 Key，必要时可改 Base URL。
 */
@Composable
fun ImageApiKeyScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val settings = vm.root.collectAsStateWithLifecycle().value.settings
    var key by remember { mutableStateOf(vm.imageApiKeyPlain()) }
    var baseUrl by remember { mutableStateOf(settings.imageBaseUrl) }
    var showKey by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack, "返回",
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onBack() }
                    .padding(10.dp)
                    .size(21.dp),
            )
            Spacer(Modifier.width(2.dp))
            Text(
                "生图服务设置",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        HairlineDivider()

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 16.dp)
        ) {
            Text(
                "生成图片走独立中转，与聊天服务商分开配置。模型固定 gpt-image-2.6。",
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
                color = ext.muted,
            )
            Spacer(Modifier.height(16.dp))

            Text("API Key", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = ext.muted)
            Spacer(Modifier.height(7.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = key,
                    onValueChange = { key = it.trim() },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.5.sp,
                    ),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(
                        MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.weight(1f),
                    visualTransformation = if (showKey) {
                        androidx.compose.ui.text.input.VisualTransformation.None
                    } else {
                        androidx.compose.ui.text.input.PasswordVisualTransformation()
                    },
                    decorationBox = { inner ->
                        Box {
                            if (key.isEmpty()) {
                                Text("sk-...", fontSize = 12.5.sp, color = ext.muted.copy(alpha = 0.6f))
                            }
                            inner()
                        }
                    },
                )
                Text(
                    if (showKey) "🙈" else "👁",
                    fontSize = 14.sp,
                    color = ext.muted,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { showKey = !showKey }
                        .padding(4.dp),
                )
            }
            Spacer(Modifier.height(7.dp))
            Text(
                "Key 用 Android Keystore 加密后存本机，不上传任何地方。",
                fontSize = 10.sp,
                lineHeight = 15.sp,
                color = ext.muted.copy(alpha = 0.85f),
            )

            Spacer(Modifier.height(16.dp))
            Text("Base URL", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = ext.muted)
            Spacer(Modifier.height(7.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it.trim() },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.5.sp,
                    ),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(
                        MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "默认 https://uuapi.io/v1 。注意实测 uuapi.cc 域名不通，请用 .io。",
                fontSize = 10.sp,
                lineHeight = 15.sp,
                color = ext.muted.copy(alpha = 0.85f),
            )

            Spacer(Modifier.height(20.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable {
                        vm.saveImageApiKey(key, baseUrl)
                        onBack()
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "保存",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(
                "提醒：帧数固定 16、质量高清、GIF 固定 1K，这些都不用在这里配。",
                fontSize = 10.sp,
                lineHeight = 15.sp,
                color = ext.muted.copy(alpha = 0.75f),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
