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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.data.ImagePresets
import com.mindisle.app.data.model.ImageGenRequest
import com.mindisle.app.data.model.ImagePart
import com.mindisle.app.ui.components.Pill
import com.mindisle.app.ui.theme.LocalExtendedColors
import kotlinx.coroutines.launch

/**
 * 生成设置页。
 *
 * 写死的部分：模型 gpt-image-2.6、质量高清、Base URL。
 * 可改的只有：文生图/图生图、提示词、GIF 开关、每帧时长、画布比例。
 * 帧数恒定为 16（中转按次计费，拉满不额外花钱）。
 */
@Composable
fun ImageCreateScreen(
    initialPrompt: String,
    onBack: () -> Unit,
    onSubmit: (ImageGenRequest) -> Unit,
    initialGif: Boolean = false,
    initialSize: String = "4096x2304",
    initialFrameMs: Int = 100,
) {
    val ext = LocalExtendedColors.current
    var prompt by remember { mutableStateOf(initialPrompt) }
    var isGif by remember { mutableStateOf(initialGif) }
    var frameMs by remember { mutableIntStateOf(initialFrameMs) }
    var size by remember { mutableStateOf(initialSize) }
    var textToImage by remember { mutableStateOf(true) }
    var showSizeMenu by remember { mutableStateOf(false) }

    // 图生图的参考图：压缩后的 ImagePart 列表
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val refImages = remember { androidx.compose.runtime.mutableStateListOf<ImagePart>() }
    var pickingRef by remember { mutableStateOf(false) }

    val pickLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pickingRef = true
        scope.launch {
            // 复用现有的压缩逻辑；forReference=true 固定输出 JPEG，
            // 因为部分生图接口不认 WebP
            val r = com.mindisle.app.util.ImageCompressor.compress(context, uri, forReference = true)
            r.onSuccess { part ->
                if (refImages.size < 16) {
                    refImages.add(part)
                } else {
                    android.widget.Toast
                        .makeText(context, "最多 16 张", android.widget.Toast.LENGTH_SHORT)
                        .show()
                }
            }.onFailure { e ->
                android.widget.Toast
                    .makeText(context, e.message ?: "图片读取失败", android.widget.Toast.LENGTH_SHORT)
                    .show()
            }
            pickingRef = false
        }
    }

    // 图生图必须至少有一张参考图，否则没有可「改」的对象
    val canSubmit = prompt.isNotBlank() && (textToImage || refImages.isNotEmpty())

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
    ) {
        // ---------------------------------------------------------- 顶栏
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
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
                    "生成图片",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    "gpt-image-2.6 · 高清 · " + if (isGif) "1K 固定" else "4K",
                    fontSize = 11.sp,
                    color = ext.muted,
                )
            }
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            // ------------------------------------------------------ 文生图 / 图生图
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                SegmentTab(
                    label = "文生图",
                    selected = textToImage,
                    modifier = Modifier.weight(1f),
                ) { textToImage = true }
                SegmentTab(
                    label = "图生图",
                    selected = !textToImage,
                    modifier = Modifier.weight(1f),
                ) { textToImage = false }
            }
            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------------ 参考图（仅图生图）
            if (!textToImage) {
                SectionLabel("参考图", "最多 16 张，单张 ≤10MB")
                Spacer(Modifier.height(7.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, ext.hairline, RoundedCornerShape(12.dp))
                        .padding(10.dp),
                ) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        items(refImages.size) { idx ->
                            RefThumb(
                                part = refImages[idx],
                                onRemove = { refImages.removeAt(idx) },
                            )
                        }
                        if (refImages.size < 16) {
                            item {
                                Box(
                                    Modifier
                                        .size(64.dp)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .border(
                                            1.5.dp,
                                            ext.hairline,
                                            RoundedCornerShape(9.dp),
                                        )
                                        .clickable(enabled = !pickingRef) { pickLauncher.launch("image/*") },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (pickingRef) {
                                        androidx.compose.material3.CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    } else {
                                        Text("+", fontSize = 20.sp, color = ext.muted)
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                    Text(
                        "图生图会让参考图里的主体动起来或按指令修改。" +
                            "GIF 每帧固定 512×512，横竖图会被重新构图，建议先裁成 1:1、主体放中间。",
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        color = ext.muted,
                    )
                }
                Spacer(Modifier.height(14.dp))
            }

            // ------------------------------------------------------ 内置模板
            SectionLabel("内置模板", "点一下填入，可继续改")
            Spacer(Modifier.height(6.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, ext.hairline, RoundedCornerShape(11.dp))
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ImagePresets.grouped().forEach { (cat, list) ->
                    Column {
                        Text(
                            cat,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ext.muted.copy(alpha = 0.9f),
                        )
                        Spacer(Modifier.height(4.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            items(list, key = { it.id }) { p ->
                                val on = prompt.trim() == p.prompt.trim()
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(
                                            if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                                            else MaterialTheme.colorScheme.surfaceVariant
                                        )
                                        .then(
                                            if (on) Modifier.border(
                                                1.dp,
                                                MaterialTheme.colorScheme.primary,
                                                RoundedCornerShape(7.dp)
                                            ) else Modifier
                                        )
                                        .clickable { prompt = p.prompt }
                                        .padding(horizontal = 7.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(p.emoji, fontSize = 11.sp)
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        p.name,
                                        fontSize = 10.5.sp,
                                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (on) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------------ 提示词
            SectionLabel("提示词", "${prompt.length} / 2000")
            Spacer(Modifier.height(7.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, ext.hairline, RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                if (prompt.isEmpty()) {
                    Text(
                        "描述你想要的画面：主体、环境、光线、风格。\n\n例：清晨的木质书桌，一杯冒着热气的咖啡，柔和的侧逆光，写实摄影",
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = ext.muted.copy(alpha = 0.7f),
                    )
                }
                BasicTextField(
                    value = prompt,
                    onValueChange = { prompt = it.take(2000) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp, max = 240.dp),
                )
            }
            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------------ GIF 开关
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        1.dp,
                        if (isGif) ext.success.copy(alpha = 0.45f) else ext.hairline,
                        RoundedCornerShape(12.dp),
                    )
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(width = 42.dp, height = 24.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isGif) ext.success else ext.muted.copy(alpha = 0.25f)
                            )
                            .clickable { isGif = !isGif },
                    ) {
                        Box(
                            Modifier
                                .padding(top = 2.dp, start = if (isGif) 20.dp else 2.dp)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(androidx.compose.ui.graphics.Color.White)
                        )
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "生成 GIF 动图",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            "中转按次计费，帧数拉满不额外花钱",
                            fontSize = 10.5.sp,
                            color = ext.muted,
                        )
                    }
                }

                if (isGif) {
                    Spacer(Modifier.height(11.dp))
                    // 每帧时长预设
                    SectionLabel("每帧时长", "帧数固定 16")
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(FRAME_PRESETS) { (ms, label) ->
                            val on = frameMs == ms
                            Text(
                                label,
                                fontSize = 10.5.sp,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (on) androidx.compose.ui.graphics.Color.White else ext.success,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(
                                        if (on) ext.success else ext.success.copy(alpha = 0.1f)
                                    )
                                    .clickable { frameMs = ms }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                    Text(
                        "一轮约 ${"%.1f".format(16 * frameMs / 1000f)} 秒 · " +
                            "${"%.1f".format(1000f / frameMs)} fps。" +
                            "低于 20ms 浏览器会钳制，所以最短 60ms。",
                        fontSize = 10.sp,
                        lineHeight = 15.sp,
                        color = ext.muted,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------------ 质量 / 规格
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Column(Modifier.weight(1f)) {
                    SectionLabel("质量", "")
                    Spacer(Modifier.height(6.dp))
                    LockedField("高清")
                }
                Column(Modifier.weight(1f)) {
                    SectionLabel("输出规格", "")
                    Spacer(Modifier.height(6.dp))
                    LockedField(if (isGif) "1K · 固定" else "4K")
                }
            }
            Spacer(Modifier.height(14.dp))

            // ------------------------------------------------------ 画布尺寸
            SectionLabel("画布尺寸", if (isGif) "GIF 固定 1K，此项不生效" else "决定图片比例")
            Spacer(Modifier.height(6.dp))
            Box {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(
                            1.dp,
                            if (showSizeMenu) MaterialTheme.colorScheme.primary else ext.hairline,
                            RoundedCornerShape(12.dp),
                        )
                        .clickable(enabled = !isGif) { showSizeMenu = !showSizeMenu }
                        .padding(horizontal = 13.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        ImageGenRequest.SIZE_OPTIONS.firstOrNull { it.first == size }?.second ?: size,
                        fontSize = 13.5.sp,
                        color = if (isGif) ext.muted else MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(size, fontSize = 10.5.sp, color = ext.muted)
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        Icons.Rounded.ExpandMore, null,
                        tint = ext.muted,
                        modifier = Modifier.size(14.dp),
                    )
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = showSizeMenu,
                    onDismissRequest = { showSizeMenu = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    ImageGenRequest.SIZE_OPTIONS.forEach { (value, label) ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(label, fontSize = 13.sp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(value, fontSize = 10.sp, color = ext.muted)
                                }
                            },
                            onClick = { size = value; showSizeMenu = false },
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // ------------------------------------------------------ 提交
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (canSubmit) MaterialTheme.colorScheme.primary
                        else ext.muted.copy(alpha = 0.2f)
                    )
                    .clickable(enabled = canSubmit) {
                        onSubmit(
                            ImageGenRequest(
                                prompt = prompt.trim(),
                                kind = if (isGif) ImageGenRequest.KIND_GIF else ImageGenRequest.KIND_IMAGE,
                                size = if (isGif) "1024x1024" else size,
                                frameCount = 16,
                                frameDurationMs = frameMs,
                                textToImage = textToImage,
                                referenceImages = if (textToImage) emptyList() else refImages.toList(),
                            )
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (isGif) "✦ 生成 GIF 动图" else "✦ 生成图片",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSubmit) MaterialTheme.colorScheme.onPrimary else ext.muted,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                when {
                    !textToImage && refImages.isEmpty() ->
                        "图生图需要先上传至少一张参考图"
                    prompt.isBlank() -> "写一句描述就能生成"
                    else ->
                        "点生成后会挂起为后台任务，你可以继续填下一个或回作品列表。完成后会弹通知。"
                },
                fontSize = 10.5.sp,
                lineHeight = 16.sp,
                color = if (!canSubmit) ext.danger.copy(alpha = 0.85f) else ext.muted,
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 参考图缩略：解码 Base64 显示，右上角可删除 */
@Composable
private fun RefThumb(
    part: ImagePart,
    onRemove: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val bmp = remember(part.base64) {
        runCatching {
            val bytes = android.util.Base64.decode(part.base64, android.util.Base64.NO_WRAP)
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }
    // 不手动 recycle：Compose 的 BitmapPainter 异步绘制，提前回收会闪退
    val painter = bmp?.let {
        androidx.compose.ui.graphics.painter.BitmapPainter(it.asImageBitmap())
    }
    Box(Modifier.size(64.dp)) {
        Box(
            Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (painter != null) {
                androidx.compose.foundation.Image(
                    painter = painter,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text("图", fontSize = 12.sp, color = ext.muted)
            }
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(2.dp)
                .size(17.dp)
                .clip(CircleShape)
                .background(ext.danger)
                .clickable { onRemove() },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "×",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = androidx.compose.ui.graphics.Color.White,
            )
        }
    }
}

private val FRAME_PRESETS = listOf(
    60 to "极快 60ms",
    100 to "顺滑 100ms",
    150 to "舒缓 150ms",
    200 to "慢动作 200ms",
)

@Composable
private fun SectionLabel(title: String, hint: String) {    val ext = LocalExtendedColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = ext.muted,
        )
        Spacer(Modifier.weight(1f))
        if (hint.isNotBlank()) {
            Text(hint, fontSize = 10.sp, color = ext.muted.copy(alpha = 0.8f))
        }
    }
}

@Composable
private fun LockedField(text: String) {
    val ext = LocalExtendedColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, ext.hairline, RoundedCornerShape(12.dp))
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
        Spacer(Modifier.weight(1f))
        Text("🔒", fontSize = 10.sp, color = ext.muted.copy(alpha = 0.5f))
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.SegmentTab(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(9.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.surface
                else androidx.compose.ui.graphics.Color.Transparent
            )
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary
            else LocalExtendedColors.current.muted,
        )
    }
}
