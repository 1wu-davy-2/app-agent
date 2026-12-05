package com.mindisle.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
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
import com.mindisle.app.data.model.Provider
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
    // 正在选择默认模型的服务商（弹 BottomSheet）
    var defaultPickerProviderId by remember { mutableStateOf<String?>(null) }

    val defaultProviderId = root.settings.defaultProviderId
    val defaultModelId = root.settings.defaultModelId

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
                // 顶部「当前默认模型」卡片：一眼看到现在用的是谁，点一下就能换
                item {
                    val dp = root.providers.firstOrNull { it.id == defaultProviderId }
                    val dm = dp?.models?.firstOrNull { it.id == defaultModelId }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                            .clickable {
                                // 已设默认就换模型，没设就选第一个有模型的服务商
                                defaultPickerProviderId = dp?.id
                                    ?: root.providers.firstOrNull { it.models.isNotEmpty() }?.id
                            }
                            .padding(14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "当前默认模型",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                if (dm != null) "更换" else "去设置",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                            )
                            Icon(
                                Icons.Rounded.ChevronRight, null,
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        if (dp != null && dm != null) {
                            Text(
                                dm.label,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "${dp.name} · " + com.mindisle.app.util.Tokens.windowLabel(dm.contextWindow),
                                fontSize = 10.5.sp,
                                color = ext.muted,
                            )
                        } else {
                            Text(
                                "还没设置，新建对话时每次都要手动选模型",
                                fontSize = 12.sp,
                                color = ext.muted,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                }

                items(root.providers, key = { it.id }) { p ->
                    val isDefaultProvider = p.id == defaultProviderId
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
                                if (isDefaultProvider) {
                                    Spacer(Modifier.width(5.dp))
                                    Pill("默认", color = ext.success, filled = true)
                                }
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
                                if (p.models.isNotEmpty()) {
                                    Text(
                                        if (isDefaultProvider) "改默认模型" else "设为默认",
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable { defaultPickerProviderId = p.id }
                                            .padding(horizontal = 7.dp, vertical = 3.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                }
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
                                        val isDefaultModel =
                                            isDefaultProvider && m.id == defaultModelId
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
                                            if (isDefaultModel) {
                                                Pill("默认", color = ext.success, filled = true)
                                                Spacer(Modifier.width(5.dp))
                                            }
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

    // 选择默认模型：设好后新建对话自动带上，不用每次手动切
    defaultPickerProviderId?.let { pid ->
        val provider = root.providers.firstOrNull { it.id == pid }
        if (provider != null) {
            DefaultModelSheet(
                provider = provider,
                currentModelId = if (pid == defaultProviderId) defaultModelId else "",
                onDismiss = { defaultPickerProviderId = null },
                onPick = { model ->
                    vm.updateSettings {
                        it.copy(defaultProviderId = provider.id, defaultModelId = model.id)
                    }
                    vm.showToast("默认模型已设为「${model.label}」")
                    defaultPickerProviderId = null
                },
                onClear = {
                    vm.updateSettings { it.copy(defaultProviderId = "", defaultModelId = "") }
                    vm.showToast("已取消默认模型")
                    defaultPickerProviderId = null
                },
            )
        }
    }
}

/** 默认模型选择面板：列出该服务商下所有已启用模型 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun DefaultModelSheet(
    provider: Provider,
    currentModelId: String,
    onDismiss: () -> Unit,
    onPick: (com.mindisle.app.data.model.ModelConfig) -> Unit,
    onClear: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)

    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState())
                .heightIn(max = 560.dp)
        ) {
            Text(
                "默认模型",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "新建对话时自动使用这个模型，不用每次手动切换。当前服务商：${provider.name}",
                fontSize = 11.5.sp,
                color = ext.muted,
                lineHeight = 16.sp,
            )
            Spacer(Modifier.height(14.dp))

            provider.models.forEach { m ->
                val selected = m.id == currentModelId
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                            else ext.surfaceElevated
                        )
                        .clickable { onPick(m) }
                        .padding(horizontal = 13.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                m.label,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!m.enabled) {
                                Spacer(Modifier.width(5.dp))
                                Pill("已停用", color = ext.muted, filled = true)
                            }
                            if (m.supportsVision) {
                                Spacer(Modifier.width(5.dp))
                                Pill("多模态", color = MaterialTheme.colorScheme.primary, filled = true)
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            com.mindisle.app.util.Tokens.windowLabel(m.contextWindow) +
                                " · T " + String.format("%.1f", m.temperature),
                            fontSize = 10.5.sp,
                            color = ext.muted,
                        )
                    }
                    if (selected) {
                        Icon(
                            Icons.Rounded.Check, null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            if (currentModelId.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "取消默认模型",
                    fontSize = 12.sp,
                    color = ext.danger.copy(alpha = 0.85f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onClear() }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }
    }
}
