package com.mindisle.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.data.db.ConversationEntity
import com.mindisle.app.data.model.Provider
import com.mindisle.app.data.model.Role
import com.mindisle.app.ui.Screen
import com.mindisle.app.ui.components.EmptyState
import com.mindisle.app.ui.components.HairlineDivider
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 单会话技能挂载上限，与 [com.mindisle.app.data.Seeds.MAX_SKILLS_PER_CONVERSATION] 保持一致 */
private const val MAX_SKILLS = com.mindisle.app.data.Seeds.MAX_SKILLS_PER_CONVERSATION

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    vm: AppViewModel,
    onOpenChat: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val convs by vm.conversations.collectAsStateWithLifecycle()

    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var showRolePicker by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ConversationEntity?>(null) }
    var pendingRename by remember { mutableStateOf<ConversationEntity?>(null) }
    var renameText by remember { mutableStateOf("") }
    // 待删会话的分支数量。异步查库，先按 0 显示，查到再更新文案。
    var pendingDeleteBranches by remember { mutableStateOf(0) }
    LaunchedEffect(pendingDelete?.id) {
        val c = pendingDelete
        pendingDeleteBranches = if (c == null) 0 else vm.branchCountOf(c.id)
    }

    val filtered = remember(convs, query) {
        if (query.isBlank()) convs
        else convs.filter {
            it.title.contains(query, true) || it.lastPreview.contains(query, true) ||
                it.roleName.contains(query, true)
        }
    }
    val pinned = filtered.filter { it.pinned && !it.archived }
    val normal = filtered.filter { !it.pinned && !it.archived }

    val hasProvider = root.providers.any { it.models.isNotEmpty() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {

        // 顶栏
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 22.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "心屿",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    if (convs.isEmpty()) "还没有对话" else "${convs.size} 段对话",
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.muted,
                )
            }
            Icon(
                Icons.Rounded.Search, "搜索",
                tint = ext.muted,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { searching = !searching; if (!searching) query = "" }
                    .padding(9.dp)
                    .size(21.dp),
            )
        }

        if (searching) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ext.surfaceElevated)
                    .padding(horizontal = 13.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, tint = ext.muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(9.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("搜索标题或内容", style = MaterialTheme.typography.bodyMedium, color = ext.muted)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
                if (query.isNotEmpty()) {
                    Icon(
                        Icons.Rounded.Close, "清空",
                        tint = ext.muted,
                        modifier = Modifier.clip(CircleShape).clickable { query = "" }.size(16.dp),
                    )
                }
            }
        }

        if (!hasProvider) {
            ProviderHintCard(onClick = onOpenSettings)
        }

        // 降频提示：连续忽略后自动减少提醒，但必须在 App 内告知并给恢复入口。
        // 绝不用通知去通知用户「通知太多」——那本身就是骚扰。
        if (root.settings.reminderQuieted) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.07f))
                    .clickable { vm.restoreReminderFromQuiet() }
                    .padding(horizontal = 13.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "提醒好像有点多，我先只留晚上那条。",
                    style = MaterialTheme.typography.bodySmall,
                    color = ext.muted,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "恢复",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        Box(Modifier.weight(1f)) {
            if (filtered.isEmpty()) {
                EmptyState(
                    emoji = if (query.isBlank()) "🌱" else "🔍",
                    title = if (query.isBlank()) "还没有开始" else "没有找到",
                    subtitle = if (query.isBlank()) "点右下角，选一个角色，说第一句话"
                    else "换个词试试",
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 96.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (pinned.isNotEmpty()) {
                        item { SectionHeader("置顶") }
                        items(pinned, key = { it.id }) { c ->
                            ConversationRow(
                                c = c,
                                vm = vm,
                                onClick = { onOpenChat(c.id) },
                                onLongClick = { pendingDelete = c },
                                onRename = { pendingRename = c; renameText = c.title },
                            )
                        }
                    }
                    if (normal.isNotEmpty()) {
                        item { SectionHeader(if (pinned.isEmpty()) "最近" else "全部") }
                        items(normal, key = { it.id }) { c ->
                            ConversationRow(
                                c = c,
                                vm = vm,
                                onClick = { onOpenChat(c.id) },
                                onLongClick = { pendingDelete = c },
                                onRename = { pendingRename = c; renameText = c.title },
                            )
                        }
                    }
                }
            }

            ExtendedFloatingActionButton(
                onClick = { showRolePicker = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 20.dp, bottom = 18.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(18.dp),
                elevation = androidx.compose.material3.FloatingActionButtonDefaults.elevation(
                    defaultElevation = 2.dp, pressedElevation = 6.dp
                ),
            ) {
                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(7.dp))
                Text("新对话", fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (showRolePicker) {
        RolePickerSheet(
            vm = vm,
            roles = root.roles,
            providers = root.providers,
            onDismiss = { showRolePicker = false },
            onStart = { role, provider, modelId, modelLabel, skillIds ->
                showRolePicker = false
                vm.startConversation(role, provider, modelId, modelLabel, skillIds) { cid ->
                    onOpenChat(cid)
                }
            },
            onNeedProvider = {
                showRolePicker = false
                onOpenSettings()
            },
        )
    }

    pendingDelete?.let { c ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除这段对话？") },
            text = {
                // 分支不级联删除：用户删父会话往往正是想清掉原始版本、保留分支，
                // 所以这里只提示「会失去来源」，不做任何连带操作。
                Text(
                    buildString {
                        append("「${c.title}」及其 ${c.messageCount} 条消息将被永久删除。")
                        if (pendingDeleteBranches > 0) {
                            append("\n\n该会话有 ${pendingDeleteBranches} 个分支，删除后分支会保留但失去来源。")
                        }
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteConversation(c.id)
                    pendingDelete = null
                }) { Text("删除", color = ext.danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }

    pendingRename?.let { c ->
        AlertDialog(
            onDismissRequest = { pendingRename = null },
            title = { Text("重命名") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameText.isNotBlank()) vm.renameConversation(c.id, renameText.trim())
                    pendingRename = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRename = null }) { Text("取消") }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    val ext = LocalExtendedColors.current
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = ext.muted,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 22.dp, top = 16.dp, bottom = 7.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    c: ConversationEntity,
    vm: AppViewModel,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRename: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    var menu by remember { mutableStateOf(false) }

    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickableCompat(
                onClick = onClick,
                onLongClick = { menu = true },
            )
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(c.roleEmoji.ifBlank { "💬" }, fontSize = 19.sp)
        }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (c.pinned) {
                    Icon(
                        Icons.Rounded.PushPin, null,
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    c.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // 分支标记：用图标而不是 emoji，避免标题里堆一串符号。
                // 放在标题后面、时间前面，扫列表时能看出哪些是派生出来的会话。
                if (c.parentConvId.isNotBlank()) {
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        Icons.AutoMirrored.Rounded.CallSplit, "分支",
                        tint = ext.muted,
                        modifier = Modifier.size(12.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    relativeTime(c.updatedAt),
                    fontSize = 11.sp,
                    color = ext.muted.copy(alpha = 0.8f),
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                c.lastPreview.ifBlank { "${c.roleName} · ${c.messageCount} 条" },
                style = MaterialTheme.typography.bodySmall,
                color = ext.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    androidx.compose.foundation.layout.Box {
        androidx.compose.material3.DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            androidx.compose.material3.DropdownMenuItem(
                text = { Text(if (c.pinned) "取消置顶" else "置顶") },
                onClick = { vm.setPinned(c.id, !c.pinned); menu = false },
            )
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("重命名") },
                onClick = { menu = false; onRename() },
            )
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("归档") },
                onClick = { vm.setArchived(c.id, true); menu = false },
            )
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("删除", color = ext.danger) },
                onClick = { menu = false; onLongClick() },
            )
        }
    }
}

@Composable
private fun ProviderHintCard(onClick: () -> Unit) {
    val ext = LocalExtendedColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.07f))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("⚙️", fontSize = 17.sp)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "先配置一个模型",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "填入 Base URL 和 API Key，拉取模型列表",
                style = MaterialTheme.typography.bodySmall,
                color = ext.muted,
            )
        }
        Text("去配置", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

// ------------------------------------------------------------------ 角色选择

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RolePickerSheet(
    vm: AppViewModel,
    roles: List<Role>,
    providers: List<Provider>,
    onDismiss: () -> Unit,
    onStart: (Role, Provider, String, String, List<String>) -> Unit,
    onNeedProvider: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val root by vm.root.collectAsStateWithLifecycle()

    var selectedRole by remember { mutableStateOf(roles.firstOrNull()) }
    // 优先用「服务商与模型」里钦点的默认模型；没设过才回退到第一个可用模型
    val prefProviderId = root.settings.defaultProviderId
    val prefModelId = root.settings.defaultModelId
    var selectedProvider by remember {
        mutableStateOf(
            providers.firstOrNull { it.id == prefProviderId && it.models.isNotEmpty() }
                ?: providers.firstOrNull { it.models.isNotEmpty() }
                ?: providers.firstOrNull()
        )
    }
    var selectedModelId by remember {
        mutableStateOf(
            selectedProvider?.models
                ?.firstOrNull { it.id == prefModelId && selectedProvider?.id == prefProviderId }
                ?.id
                ?: selectedProvider?.models?.firstOrNull { it.enabled }?.id
                ?: selectedProvider?.models?.firstOrNull()?.id
                ?: ""
        )
    }
    var selectedSkills by remember { mutableStateOf(setOf<String>()) }

    // 默认选中情感导师 / 心屿
    LaunchedEffect(roles) {
        if (selectedRole == null) selectedRole = roles.firstOrNull { it.id == "role_companion" } ?: roles.firstOrNull()
    }

    // 角色自带的推荐技能：只在用户还没手动动过技能时跟随角色变化自动铺上。
    // 一旦用户手动勾/取消过，就不再覆盖他的选择——否则切个角色就把挑选结果清空了。
    val enabledSkillIds = remember(root.skills) {
        root.skills.filter { it.enabled }.map { it.id }.toSet()
    }
    var skillsTouched by remember { mutableStateOf(false) }
    LaunchedEffect(selectedRole?.id, enabledSkillIds) {
        if (!skillsTouched) {
            selectedSkills = com.mindisle.app.data.Seeds
                .defaultSkillsFor(selectedRole?.id, enabledSkillIds)
                .toSet()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 34.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(ext.muted.copy(alpha = 0.35f))
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp)
                // 25 个技能铺成 FlowRow 后会超出屏幕高度，必须可滚动，
                // 否则底部的「开始对话」按钮被裁掉，用户以为面板坏了。
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                "开始新对话",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                "选一个角色，也可以挂载技能强化",
                style = MaterialTheme.typography.bodySmall,
                color = ext.muted,
            )
            Spacer(Modifier.height(16.dp))

            // 角色
            Text("角色", style = MaterialTheme.typography.labelMedium, color = ext.muted, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(9.dp))
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                items(roles.size) { i ->
                    val r = roles[i]
                    val sel = selectedRole?.id == r.id
                    Column(
                        Modifier
                            .width(78.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)
                                else ext.surfaceElevated
                            )
                            .then(
                                if (sel) Modifier.androidBorder(
                                    1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), 14.dp
                                ) else Modifier
                            )
                            .clickable { selectedRole = r }
                            .padding(vertical = 11.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(r.emoji, fontSize = 21.sp)
                        Spacer(Modifier.height(5.dp))
                        Text(
                            r.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))
            // 模型
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("模型", style = MaterialTheme.typography.labelMedium, color = ext.muted, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                if (providers.isEmpty()) {
                    Text(
                        "去配置 →",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onNeedProvider() },
                    )
                }
            }
            Spacer(Modifier.height(9.dp))

            val usable = providers.filter { it.models.isNotEmpty() }
            if (usable.isEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(ext.surfaceElevated)
                        .clickable { onNeedProvider() }
                        .padding(16.dp)
                ) {
                    Text(
                        "还没有可用模型，点这里去配置服务商",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                var modelMenu by remember { mutableStateOf(false) }
                Box {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(ext.surfaceElevated)
                            .clickable { modelMenu = true }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            val p = selectedProvider
                            val m = p?.models?.firstOrNull { it.id == selectedModelId } ?: p?.models?.firstOrNull()
                            Text(
                                m?.label ?: "选择模型",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "${p?.name ?: ""}${if (m != null) " · ${com.mindisle.app.util.Tokens.windowLabel(m.contextWindow)} 上下文" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = ext.muted,
                            )
                        }
                        Text("切换", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    androidx.compose.material3.DropdownMenu(
                        expanded = modelMenu,
                        onDismissRequest = { modelMenu = false },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.heightIn(max = 380.dp),
                    ) {
                        usable.forEach { prov ->
                            prov.models.filter { it.enabled }.forEach { m ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                m.label,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Text(
                                                "${prov.name} · ${com.mindisle.app.util.Tokens.windowLabel(m.contextWindow)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ext.muted,
                                                maxLines = 1,
                                            )
                                        }
                                    },
                                    onClick = {
                                        selectedProvider = prov
                                        selectedModelId = m.id
                                        modelMenu = false
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 技能
            val availableSkills = root.skills.filter { it.enabled }
            if (availableSkills.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("技能", style = MaterialTheme.typography.labelMedium, color = ext.muted, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (selectedSkills.isEmpty()) "可选" else "已选 ${selectedSkills.size}/$MAX_SKILLS"
                        ,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selectedSkills.size >= MAX_SKILLS)
                            ext.danger else MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.weight(1f))
                    if (selectedSkills.isNotEmpty()) {
                        Text(
                            "清空",
                            style = MaterialTheme.typography.labelSmall,
                            color = ext.muted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    skillsTouched = true
                                    selectedSkills = emptySet()
                                }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                }
                Spacer(Modifier.height(9.dp))
                // 冲突对只算一次，勾选变化时重算；不冲突时列表为空，下面的提示条自然不占位
                val conflicts = remember(selectedSkills, root.skills) {
                    com.mindisle.app.data.Seeds.conflictsIn(selectedSkills, availableSkills)
                }
                val conflictedIds = remember(conflicts) {
                    conflicts.flatMap { listOf(it.first.id, it.second.id) }.toSet()
                }
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {                    availableSkills.forEach { s ->
                        val on = s.id in selectedSkills
                        val full = !on && selectedSkills.size >= MAX_SKILLS
                        val clash = on && s.id in conflictedIds
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    when {
                                        on -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                        full -> ext.surfaceElevated.copy(alpha = 0.45f)
                                        else -> ext.surfaceElevated
                                    }
                                )
                                .androidBorder(
                                    if (on) 1.dp else 0.dp,
                                    if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else Color.Transparent,
                                    9.dp
                                )
                                .clickable {
                                    skillsTouched = true
                                    selectedSkills = when {
                                        on -> selectedSkills - s.id
                                        selectedSkills.size >= MAX_SKILLS -> selectedSkills
                                        else -> selectedSkills + s.id
                                    }
                                    if (full) vm.showToast("最多挂载 $MAX_SKILLS 个技能，先取消一个")
                                }
                                .padding(horizontal = 11.dp, vertical = 7.dp)
                        ) {
                            Text(
                                if (clash) "${s.name} ⚠" else s.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = when {
                                    clash -> ext.danger
                                    on -> MaterialTheme.colorScheme.primary
                                    full -> ext.muted.copy(alpha = 0.6f)
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }
                if (conflicts.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    com.mindisle.app.ui.components.SkillConflictNotice(
                        conflicts = conflicts,
                        onKeepOnly = { keepId, dropId ->
                            // 冲突提示是纯本地状态：这里只改 selectedSkills，
                            // 真正写库发生在点「开始对话」时，不需要额外落盘
                            selectedSkills = selectedSkills - dropId
                            skillsTouched = true
                        },
                    )
                }
                Spacer(Modifier.height(7.dp))
                Text(
                    "技能是给模型的额外行为指令，挂太多会互相稀释，建议 $MAX_SKILLS 个以内",
                    style = MaterialTheme.typography.labelSmall,
                    color = ext.muted,
                )
            }

            Spacer(Modifier.height(22.dp))
            val canStart = selectedRole != null && selectedProvider != null && selectedModelId.isNotBlank()
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(
                        if (canStart) MaterialTheme.colorScheme.primary
                        else ext.muted.copy(alpha = 0.18f)
                    )
                    .clickable(enabled = canStart) {
                        val r = selectedRole ?: return@clickable
                        val p = selectedProvider ?: return@clickable
                        val m = p.models.firstOrNull { it.id == selectedModelId } ?: p.models.firstOrNull()
                            ?: return@clickable
                        onStart(r, p, m.id, m.label, selectedSkills.toList())
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (canStart) "开始对话" else "请先配置模型",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (canStart) MaterialTheme.colorScheme.onPrimary else ext.muted,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 工具

fun relativeTime(ts: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - ts
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        isSameDay(ts, now) -> SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(ts))
        isYesterday(ts, now) -> "昨天"
        diff < 7 * 86_400_000L -> "${diff / 86_400_000L} 天前"
        else -> SimpleDateFormat("M月d日", Locale.CHINA).format(Date(ts))
    }
}

private fun isSameDay(a: Long, b: Long): Boolean {
    val ca = Calendar.getInstance().apply { timeInMillis = a }
    val cb = Calendar.getInstance().apply { timeInMillis = b }
    return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
        ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
}

private fun isYesterday(a: Long, b: Long): Boolean {
    val ca = Calendar.getInstance().apply { timeInMillis = a }
    val cb = Calendar.getInstance().apply { timeInMillis = b }
    ca.add(Calendar.DAY_OF_YEAR, 1)
    return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
        ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
}

/** 长按 + 点击组合 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.combinedClickableCompat(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
): Modifier = this.then(
    Modifier.combinedClickable(
        interactionSource = null,
        indication = androidx.compose.foundation.LocalIndication.current,
        onClick = onClick,
        onLongClick = onLongClick,
    )
)

fun Modifier.androidBorder(width: androidx.compose.ui.unit.Dp, color: Color, radius: androidx.compose.ui.unit.Dp): Modifier =
    this.then(
        Modifier.border(width, color, RoundedCornerShape(radius))
    )
