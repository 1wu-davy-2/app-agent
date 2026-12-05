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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.data.db.ImageTaskEntity
import com.mindisle.app.data.db.ImageWorkEntity
import com.mindisle.app.ui.components.EmptyState
import com.mindisle.app.ui.components.HairlineDivider
import com.mindisle.app.ui.components.Pill
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel

/**
 * 生成页 = 作品列表（首页）。
 *
 * 布局：标题栏（含任务按钮 + 设置）→ 任务条 → 双列作品 → 悬浮「生成图片」。
 */
@Composable
fun ImageGalleryScreen(
    vm: AppViewModel,
    onCreate: () -> Unit,
    onOpenWork: (String) -> Unit,
    onOpenApiKey: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val works by vm.imageWorks.collectAsStateWithLifecycle(initialValue = emptyList())
    val tasks by vm.imageTasks.collectAsStateWithLifecycle(initialValue = emptyList())
    var showTaskPanel by remember { mutableStateOf(false) }

    val activeTasks = tasks.filter { it.status == "pending" || it.status == "running" }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // ---------------------------------------------------------- 标题栏
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "我的作品",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    if (works.isEmpty()) "还没有生成过图片"
                    else "共 ${works.size} 张 · 本地保存",
                    fontSize = 11.sp,
                    color = ext.muted,
                )
            }
            // 任务按钮：有任务时显示数字徽标
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (showTaskPanel) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                        else androidx.compose.ui.graphics.Color.Transparent
                    )
                    .clickable { showTaskPanel = !showTaskPanel },
                contentAlignment = Alignment.Center,
            ) {
                if (activeTasks.isEmpty()) {
                    Text("☰", fontSize = 15.sp, color = ext.muted)
                } else {
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(ext.danger),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            activeTasks.size.toString(),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = androidx.compose.ui.graphics.Color.White,
                        )
                    }
                }
            }
            Spacer(Modifier.width(2.dp))
            Icon(
                Icons.Rounded.Settings, "生图设置",
                tint = ext.muted,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onOpenApiKey() }
                    .padding(8.dp)
                    .size(19.dp),
            )
        }
        HairlineDivider()

        // ---------------------------------------------------------- 任务面板
        if (showTaskPanel) {
            TaskPanel(
                tasks = activeTasks,
                onCancel = { vm.cancelImageTask(it) },
                onClose = { showTaskPanel = false },
            )
        }

        // ---------------------------------------------------------- 作品列表
        Box(Modifier.weight(1f)) {
            if (works.isEmpty()) {
                EmptyState(
                    emoji = "🎨",
                    title = "还没有作品",
                    subtitle = "点右下角「生成图片」\n写一句描述就能出图",
                )
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 14.dp, end = 14.dp, top = 10.dp, bottom = 96.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    items(works.chunked(2), key = { row -> row.joinToString("|") { it.id } }) { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            row.forEach { w ->
                                WorkCard(
                                    work = w,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onOpenWork(w.id) },
                                )
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            // 悬浮生成按钮
            Row(
                Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 16.dp, bottom = 18.dp)
                    .clip(RoundedCornerShape(23.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable { onCreate() }
                    .padding(horizontal = 17.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Add, null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "生成图片",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

/** 作品卡：图片缩略 + 提示词摘要 */
@Composable
private fun WorkCard(
    work: ImageWorkEntity,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val isGif = work.kind == "gif"
    // 瀑布流：按真实宽高算比例，没有就按 3:4
    val ratio = if (work.width > 0 && work.height > 0) {
        work.width.toFloat() / work.height.toFloat()
    } else 3f / 4f

    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, ext.hairline, RoundedCornerShape(12.dp))
            .clickable { onClick() }
    ) {
        com.mindisle.app.ui.components.LocalImageBox(
            filePath = work.filePath,
            aspectRatio = ratio,
            modifier = Modifier.fillMaxWidth(),
        )
        Column(Modifier.padding(8.dp)) {
            Text(
                work.prompt.replace("\n", " "),
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(
                    if (isGif) "GIF" else "PNG",
                    color = if (isGif) ext.success else MaterialTheme.colorScheme.primary,
                    filled = true,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    if (isGif) "${work.frameCount} 帧 · ${"%.1f".format(work.frameCount * work.frameDurationMs / 1000f)}s"
                    else formatSize(work.sizeBytes),
                    fontSize = 9.5.sp,
                    color = ext.muted,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024f / 1024f)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

/** 任务列表面板 */
@Composable
private fun TaskPanel(
    tasks: List<ImageTaskEntity>,
    onCancel: (String) -> Unit,
    onClose: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.07f))
            .padding(11.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "生成任务",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "${tasks.size} 个进行中",
                fontSize = 10.sp,
                color = ext.muted,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "收起",
                fontSize = 10.5.sp,
                color = ext.muted,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onClose() }
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
        if (tasks.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("暂无任务", fontSize = 11.sp, color = ext.muted)
        } else {
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                tasks.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                t.prompt.replace("\n", " "),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (t.kind == "gif") "GIF · ${t.frameCount} 帧" else "静态图",
                                fontSize = 9.5.sp,
                                color = ext.muted,
                            )
                        }
                        Text(
                            "${t.progress}%",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "取消",
                            fontSize = 10.sp,
                            color = ext.danger.copy(alpha = 0.85f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .clickable { onCancel(t.id) }
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
