package com.mindisle.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mindisle.app.audio.VoiceSpec
import com.mindisle.app.audio.Voices
import com.mindisle.app.ui.theme.LocalExtendedColors

/**
 * 音色选择弹层。
 * 点整行 = 选中；点右侧喇叭 = 试听该音色（播打包样音，不联网）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoicePickerSheet(
    selectedId: String,
    previewingId: String?,
    onSelect: (VoiceSpec) -> Unit,
    onPreview: (VoiceSpec) -> Unit,
    onDismiss: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            Column(Modifier.padding(horizontal = 22.dp)) {
                Text(
                    "选择音色",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "点右侧按钮试听，点整行选中。试听音频已内置，不消耗流量。",
                    fontSize = 12.sp,
                    color = ext.muted,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.height(14.dp))

            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.78f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 14.dp, end = 14.dp, bottom = 20.dp
                ),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                items(Voices.all, key = { it.id }) { v ->
                    val selected = v.id == selectedId
                    val previewing = v.id == previewingId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.11f)
                                else ext.surfaceElevated
                            )
                            .border(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                else androidx.compose.ui.graphics.Color.Transparent,
                                RoundedCornerShape(12.dp),
                            )
                            .clickable { onSelect(v) }
                            .padding(start = 13.dp, end = 9.dp, top = 11.dp, bottom = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // 性别标记
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(
                                    if (v.gender == "女")
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)
                                    else ext.muted.copy(alpha = 0.13f)
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                v.gender,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = if (v.gender == "女") MaterialTheme.colorScheme.primary else ext.muted,
                            )
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                v.label,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                v.style,
                                fontSize = 11.sp,
                                color = ext.muted,
                                maxLines = 1,
                            )
                        }
                        // 试听
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(
                                    if (previewing) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                    else ext.muted.copy(alpha = 0.10f)
                                )
                                .clickable { onPreview(v) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (previewing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = if (previewing) "停止试听" else "试听",
                                tint = if (previewing) MaterialTheme.colorScheme.primary else ext.muted,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        if (selected) {
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = "已选中",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
