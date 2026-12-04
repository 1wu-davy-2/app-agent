package com.mindisle.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.mindisle.app.data.model.Protocol
import com.mindisle.app.ui.components.EmptyState
import com.mindisle.app.ui.components.HairlineDivider
import com.mindisle.app.ui.components.Pill
import com.mindisle.app.ui.components.SurfaceCard
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel

@Composable
fun ProvidersScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onEdit: (String?) -> Unit,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    var deleteTarget by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("服务商与模型", onBack, trailing = {
            Icon(
                Icons.Rounded.Add, "添加",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onEdit(null) }
                    .padding(9.dp)
                    .size(21.dp),
            )
        })

        if (root.providers.isEmpty()) {
            EmptyState(
                emoji = "🔌",
                title = "还没有服务商",
                subtitle = "添加一个 OpenAI 兼容或 Anthropic 服务商\n填入 Base URL 与 API Key 即可拉取模型",
                action = {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable { onEdit(null) }
                            .padding(horizontal = 20.dp, vertical = 11.dp)
                    ) {
                        Text(
                            "添加服务商",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.5.sp,
                        )
                    }
                },
            )
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp, end = 16.dp, top = 14.dp, bottom = 40.dp
                ),
                verticalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                items(root.providers, key = { it.id }) { p ->
                    SurfaceCard(onClick = { onEdit(p.id) }) {
                        Column(Modifier.padding(15.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(p.name, style = MaterialTheme.typography.titleLarge)
                                Spacer(Modifier.width(8.dp))
                                Pill(
                                    when (p.protocol) {
                                        Protocol.ANTHROPIC -> "Anthropic"
                                        Protocol.RESPONSES -> "Responses"
                                        else -> "OpenAI"
                                    },
                                    color = MaterialTheme.colorScheme.primary,
                                    filled = true,
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    "${p.models.size} 模型",
                                    fontSize = 11.5.sp,
                                    color = ext.muted,
                                )
                            }
                            Spacer(Modifier.height(5.dp))
                            Text(
                                p.baseUrl,
                                fontSize = 11.5.sp,
                                color = ext.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(3.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Key ${vm.maskKey(p.apiKeyEnc)}",
                                    fontSize = 11.sp,
                                    color = ext.muted.copy(alpha = 0.85f),
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    "删除",
                                    fontSize = 11.5.sp,
                                    color = ext.danger.copy(alpha = 0.85f),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { deleteTarget = p.id }
                                        .padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                            if (p.models.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                HairlineDivider()
                                Spacer(Modifier.height(9.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    p.models.take(4).forEach { m ->
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Box(
                                                Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (m.enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                                                        else ext.muted.copy(alpha = 0.3f)
                                                    )
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                m.label,
                                                fontSize = 12.sp,
                                                color = if (m.enabled) MaterialTheme.colorScheme.onSurface
                                                else ext.muted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                com.mindisle.app.util.Tokens.windowLabel(m.contextWindow),
                                                fontSize = 10.5.sp,
                                                color = ext.muted,
                                            )
                                        }
                                    }
                                    if (p.models.size > 4) {
                                        Text(
                                            "还有 ${p.models.size - 4} 个…",
                                            fontSize = 11.sp,
                                            color = ext.muted.copy(alpha = 0.7f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    deleteTarget?.let { id ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除这个服务商？") },
            text = { Text("相关模型配置与 API Key 都会被移除，已有对话不受影响但无法继续回复。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteProvider(id)
                    deleteTarget = null
                }) { Text("删除", color = ext.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}
