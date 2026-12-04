package com.mindisle.app.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mindisle.app.data.db.ConversationEntity
import com.mindisle.app.data.db.MessageEntity
import com.mindisle.app.data.model.Role
import com.mindisle.app.data.model.Skill
import com.mindisle.app.ui.components.HairlineDivider
import com.mindisle.app.ui.components.MarkdownText
import com.mindisle.app.ui.components.Pill
import com.mindisle.app.ui.components.TypingDots
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.util.Tokens
import com.mindisle.app.vm.AppViewModel
import com.mindisle.app.vm.ChatViewModel
import kotlinx.coroutines.launch

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    vm: AppViewModel,
    convId: String,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val chatVm: ChatViewModel = viewModel(key = "chat_$convId") {
        ChatViewModel(vm.repo, convId)
    }
    val messages by chatVm.messages.collectAsStateWithLifecycle()
    val streaming by chatVm.streaming.collectAsStateWithLifecycle()
    val streamingId by chatVm.streamingId.collectAsStateWithLifecycle()
    val usage by chatVm.usage.collectAsStateWithLifecycle()
    val error by chatVm.error.collectAsStateWithLifecycle()

    var conv by remember { mutableStateOf<ConversationEntity?>(null) }
    LaunchedEffect(convId) {
        vm.repo.conversation(convId).collect { conv = it }
    }

    val role = root.roles.firstOrNull { it.id == conv?.roleId }
    val skillIds = remember(conv?.skillIdsCsv) {
        conv?.skillIdsCsv?.split(",")?.filter { it.isNotBlank() } ?: emptyList()
    }
    val skills = root.skills.filter { it.id in skillIds }

    var input by remember { mutableStateOf("") }
    // 导入到输入框的内容，发送时把来源标签带到消息上
    var pendingSourceLabel by remember { mutableStateOf("") }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showTitleMenu by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var editText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showImportSheet by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // 导出为 .md 文件：先记下待写内容，再弹出系统文件选择器
    var pendingExport by remember { mutableStateOf<Pair<String, String>?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        if (uri != null) {
            pendingExport?.let { (_, text) ->
                val ok = writeMarkdownFile(context, uri, text)
                vm.showToast(if (ok) "已导出 Markdown 文件" else "写入失败")
            }
        }
        pendingExport = null
    }
    fun startExport(request: Pair<String, String>) {
        pendingExport = request
        exportLauncher.launch(request.first)
    }

    // 自动滚动到底：流式时用瞬时滚动避免逐字动画卡顿
    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isNotEmpty()) {
            val target = (messages.size - 1).coerceAtLeast(0)
            if (streaming) listState.scrollToItem(target)
            else listState.animateScrollToItem(target)
        }
    }

    LaunchedEffect(error) {
        error?.let {
            vm.showToast(it)
            chatVm.clearError()
        }
    }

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
                .padding(start = 6.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        conv?.title ?: "对话",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        Icons.Rounded.ExpandMore, "菜单",
                        tint = ext.muted,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { showTitleMenu = true }
                            .padding(4.dp)
                            .size(15.dp),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${conv?.roleEmoji ?: ""} ${conv?.roleName ?: ""}",
                        fontSize = 11.5.sp,
                        color = ext.muted,
                    )
                    if (conv?.modelLabel?.isNotBlank() == true) {
                        Text(" · ", fontSize = 11.5.sp, color = ext.muted)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showModelPicker = true }
                        ) {
                            Text(
                                conv!!.modelLabel,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 120.dp),
                            )
                            Icon(
                                Icons.Rounded.ExpandMore, "切换模型",
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
            Icon(
                Icons.Rounded.Tune, "对话设置",
                tint = ext.muted,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { showSettingsSheet = true }
                    .padding(9.dp)
                    .size(19.dp),
            )
            Icon(
                Icons.Rounded.MoreHoriz, "更多",
                tint = ext.muted,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { showTitleMenu = true }
                    .padding(9.dp)
                    .size(19.dp),
            )
        }
        HairlineDivider()

        // ---------------------------------------------------------- 消息列表
        Box(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(messages, key = { it.id }) { m ->
                    MessageBubble(
                        m = m,
                        roleEmoji = conv?.roleEmoji ?: "💬",
                        isStreaming = streamingId == m.id,
                        onCopy = {
                            scope.launch {
                                // handled inside bubble
                            }
                        },
                        onRegenerate = {
                            chatVm.regenerate(m.id, role, skills, root.settings.streaming)
                        },
                        onEdit = { editTarget = m; editText = m.content },
                        onDelete = { deleteTarget = m },
                    )
                }

                if (streaming && streamingId != null && messages.none { it.id == streamingId && it.content.isNotBlank() }) {
                    item {
                        Row(Modifier.padding(start = 4.dp)) {
                            TypingDots(MaterialTheme.colorScheme.primary, Modifier.padding(8.dp))
                        }
                    }
                }
            }
        }

        // ---------------------------------------------------------- 输入区
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp)
                .padding(bottom = 8.dp, top = 4.dp)
        ) {
            if (root.settings.showTokenMeter && messages.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "上下文 ≈ ${Tokens.format(usage)} tokens",
                        fontSize = 10.sp,
                        color = ext.muted.copy(alpha = 0.75f),
                    )
                    if (skills.isNotEmpty()) {
                        Text(
                            skills.joinToString(" · ") { it.name },
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 200.dp),
                        )
                    }
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(ext.surfaceElevated)
                    .border(1.dp, ext.hairline, RoundedCornerShape(24.dp))
                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    if (input.isEmpty()) {
                        Text(
                            if (streaming) "正在回复…" else "说点什么",
                            style = MaterialTheme.typography.bodyLarge,
                            color = ext.muted.copy(alpha = 0.7f),
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp, max = 140.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                    )
                }
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                streaming -> MaterialTheme.colorScheme.error.copy(alpha = 0.15f)
                                input.isNotBlank() -> MaterialTheme.colorScheme.primary
                                else -> ext.muted.copy(alpha = 0.14f)
                            }
                        )
                        .clickable(enabled = streaming || input.isNotBlank()) {
                            if (streaming) {
                                chatVm.stop()
                            } else {
                                val text = input.trim()
                                if (text.isNotEmpty()) {
                                    input = ""
                                    val label = pendingSourceLabel
                                    pendingSourceLabel = ""
                                    chatVm.send(text, role, skills, root.settings.streaming, { }, label)
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (streaming) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                        if (streaming) "停止" else "发送",
                        tint = when {
                            streaming -> MaterialTheme.colorScheme.error
                            input.isNotBlank() -> MaterialTheme.colorScheme.onPrimary
                            else -> ext.muted
                        },
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------- 标题菜单
    DropdownMenu(
        expanded = showTitleMenu,
        onDismissRequest = { showTitleMenu = false },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        DropdownMenuItem(
            text = { Text("编辑系统提示词") },
            onClick = { showTitleMenu = false; showSettingsSheet = true },
        )
        DropdownMenuItem(
            text = { Text("导入文档内容") },
            onClick = { showTitleMenu = false; showImportSheet = true },
        )
        DropdownMenuItem(
            text = { Text("导出为 Markdown 文件") },
            onClick = {
                showTitleMenu = false
                val text = exportMarkdown(conv, messages)
                val name = (conv?.title ?: "对话")
                    .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    .take(60) + ".md"
                startExport(name to text)
            },
        )
        DropdownMenuItem(
            text = { Text("清空消息") },
            onClick = {
                showTitleMenu = false
                messages.forEach { chatVm.deleteMessage(it.id) }
            },
        )
    }

    // ---------------------------------------------------------- 模型切换
    if (showModelPicker) {
        val providers = root.providers.filter { p -> p.models.any { it.enabled } }
        ModelSwitchSheet(
            providers = providers,
            currentProviderId = conv?.providerId ?: "",
            currentModelId = conv?.modelId ?: "",
            onDismiss = { showModelPicker = false },
            onPick = { prov, m ->
                showModelPicker = false
                vm.updateConversationModel(convId, prov.id, m.id, m.label)
            },
            onManage = { showModelPicker = false; onOpenSettings() },
        )
    }

    // ---------------------------------------------------------- 对话设置面板
    if (showSettingsSheet) {
        ConversationSettingsSheet(
            conv = conv,
            role = role,
            allSkills = root.skills,
            activeSkillIds = skillIds.toSet(),
            onDismiss = { showSettingsSheet = false },
            onSavePrompt = { p -> vm.updateConversationPrompt(convId, p) },
            onToggleSkill = { sid ->
                val cur = skillIds.toMutableList()
                if (sid in cur) cur.remove(sid) else cur.add(sid)
                vm.updateConversationSkills(convId, cur)
            },
            onOpenSettings = { showSettingsSheet = false; onOpenSettings() },
        )
    }

    // ---------------------------------------------------------- 导入文档内容
    if (showImportSheet) {
        ImportToChatSheet(
            onDismiss = { showImportSheet = false },
            onAppend = { raw, sourceLabel, done ->
                done()
                // 不重复入库：把原文放进输入框，用户可直接追加问题后发送
                input = if (input.isBlank()) raw
                        else input.trimEnd() + "\n\n" + raw
                pendingSourceLabel = sourceLabel
                showImportSheet = false
                vm.showToast("内容已放入输入框，补充问题后即可发送")
            },
        )
    }

    // ---------------------------------------------------------- 编辑消息
    editTarget?.let { m ->
        AlertDialog(
            onDismissRequest = { editTarget = null },
            title = { Text("编辑这条消息") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 280.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    chatVm.editMessage(m.id, editText.trim())
                    editTarget = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editTarget = null }) { Text("取消") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }

    deleteTarget?.let { m ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除这条消息？") },
            text = { Text("删除后无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    chatVm.deleteMessage(m.id)
                    deleteTarget = null
                }) { Text("删除", color = ext.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}

// ------------------------------------------------------------------ 消息气泡

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    m: MessageEntity,
    roleEmoji: String,
    isStreaming: Boolean,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val clip = LocalClipboardManager.current
    val isUser = m.role == "user"
    var menu by remember { mutableStateOf(false) }
    var showReasoning by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        if (!isUser) {
            Box(
                Modifier
                    .padding(top = 2.dp)
                    .size(28.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(roleEmoji.ifBlank { "💬" }, fontSize = 13.sp)
            }
            Spacer(Modifier.width(9.dp))
        }

        Column(
            Modifier
                .widthIn(max = 300.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = if (isUser) 18.dp else 5.dp,
                        topEnd = if (isUser) 5.dp else 18.dp,
                        bottomStart = 18.dp,
                        bottomEnd = 18.dp,
                    )
                )
                .background(if (isUser) ext.userBubble else ext.aiBubble)
                .combinedClickableCompat(
                    onClick = {},
                    onLongClick = { menu = true },
                )
                .animateContentSize(tween(160))
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            // 推理过程（可折叠）
            if (m.reasoning.isNotBlank()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black.copy(alpha = 0.04f))
                        .clickable { showReasoning = !showReasoning }
                        .padding(9.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("思考过程", fontSize = 11.sp, color = ext.muted, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.weight(1f))
                        Icon(
                            Icons.Rounded.ExpandMore, null,
                            tint = ext.muted,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (showReasoning) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            m.reasoning,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            color = ext.muted,
                        )
                    }
                }
                Spacer(Modifier.height(7.dp))
            }

            if (m.failed && m.content.isBlank()) {
                Column {
                    Text(
                        m.errorMessage.ifBlank { "生成失败" },
                        style = MaterialTheme.typography.bodySmall,
                        color = ext.danger,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(ext.danger.copy(alpha = 0.1f))
                            .clickable { onRegenerate() }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Refresh, null, tint = ext.danger, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("重试", fontSize = 11.5.sp, color = ext.danger, fontWeight = FontWeight.Medium)
                    }
                }
            } else if (m.content.isBlank() && isStreaming) {
                TypingDots(
                    if (isUser) ext.onUserBubble else MaterialTheme.colorScheme.primary,
                    Modifier.padding(vertical = 3.dp)
                )
            } else {
                if (isUser) {
                    Text(
                        m.content,
                        style = MaterialTheme.typography.bodyLarge,
                        color = ext.onUserBubble,
                    )
                } else {
                    MarkdownText(
                        text = m.content,
                        color = ext.onAiBubble,
                        baseSize = 15,
                    )
                }
                if (m.sourceLabel.isNotBlank()) {
                    Spacer(Modifier.height(7.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.Description, null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                            modifier = Modifier.size(11.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            m.sourceLabel,
                            fontSize = 9.5.sp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 220.dp),
                        )
                    }
                }
                if (m.edited) {
                    Spacer(Modifier.height(4.dp))
                    Text("已编辑", fontSize = 10.sp, color = ext.muted.copy(alpha = 0.7f))
                }
            }
        }

        DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            DropdownMenuItem(
                text = { Text("复制") },
                leadingIcon = { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(17.dp)) },
                onClick = {
                    clip.setText(AnnotatedString(m.content))
                    menu = false
                },
            )
            if (isUser) {
                DropdownMenuItem(
                    text = { Text("编辑") },
                    leadingIcon = { Icon(Icons.Rounded.Edit, null, Modifier.size(17.dp)) },
                    onClick = { menu = false; onEdit() },
                )
            } else {
                DropdownMenuItem(
                    text = { Text("重新生成") },
                    leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(17.dp)) },
                    onClick = { menu = false; onRegenerate() },
                )
            }
            DropdownMenuItem(
                text = { Text("删除", color = ext.danger) },
                leadingIcon = { Icon(Icons.Rounded.Delete, null, Modifier.size(17.dp), tint = ext.danger) },
                onClick = { menu = false; onDelete() },
            )
        }
    }
}

// ------------------------------------------------------------------ 对话设置

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ConversationSettingsSheet(
    conv: ConversationEntity?,
    role: Role?,
    allSkills: List<Skill>,
    activeSkillIds: Set<String>,
    onDismiss: () -> Unit,
    onSavePrompt: (String) -> Unit,
    onToggleSkill: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var prompt by remember(conv?.id) {
        mutableStateOf(conv?.systemPrompt?.ifBlank { role?.systemPrompt.orEmpty() } ?: "")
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
                .padding(bottom = 30.dp)
                .heightIn(max = 620.dp)
        ) {
            Text("对话设置", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(16.dp))

            Text("系统提示词", style = MaterialTheme.typography.labelMedium, color = ext.muted, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(ext.surfaceElevated)
                    .padding(13.dp)
            ) {
                if (prompt.isEmpty()) {
                    Text("留空则使用角色自带提示词", style = MaterialTheme.typography.bodySmall, color = ext.muted)
                }
                BasicTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurface, lineHeight = 19.sp
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp, max = 200.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallButton("保存提示词") { onSavePrompt(prompt) }
                SmallButton("恢复角色默认") {
                    prompt = role?.systemPrompt.orEmpty()
                    onSavePrompt("")
                }
            }

            Spacer(Modifier.height(20.dp))
            Text("技能挂载", style = MaterialTheme.typography.labelMedium, color = ext.muted, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                allSkills.forEach { s ->
                    val on = s.id in activeSkillIds
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.09f) else ext.surfaceElevated)
                            .clickable { onToggleSkill(s.id) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                s.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                            )
                            if (s.description.isNotBlank()) {
                                Text(
                                    s.description,
                                    fontSize = 11.sp,
                                    color = ext.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Box(
                            Modifier
                                .size(19.dp)
                                .clip(CircleShape)
                                .background(
                                    if (on) MaterialTheme.colorScheme.primary
                                    else ext.muted.copy(alpha = 0.2f)
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (on) {
                                Text("✓", fontSize = 11.sp, color = MaterialTheme.colorScheme.onPrimary)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            SmallButton("管理模型与技能") { onOpenSettings() }
        }
    }
}

@Composable
private fun SmallButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    }
}

/** 根据文件名推断导入来源标签，如「聊天记录.json · JSON」 */
private fun importSourceLabel(name: String?, raw: String): String {
    if (name.isNullOrBlank()) {
        return if (raw.trimStart().startsWith("{") || raw.trimStart().startsWith("[")) "粘贴内容 · JSON" else "粘贴内容 · 文本"
    }
    val clean = name.substringAfterLast('/').substringBefore('?')
    val ext = clean.substringAfterLast('.', "").lowercase()
    val fmt = when (ext) {
        "json" -> "JSON"
        "md", "markdown" -> "Markdown"
        "txt" -> "文本"
        "csv" -> "CSV"
        "log" -> "日志"
        else -> if (ext.isBlank()) "文件" else ext.uppercase()
    }
    return "$clean · $fmt"
}

// ------------------------------------------------------------------ 导入文档到当前对话

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ImportToChatSheet(
    onDismiss: () -> Unit,
    onAppend: (String, String, () -> Unit) -> Unit,
) {
    val ext = LocalExtendedColors.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var raw by remember { mutableStateOf("") }
    var fileName by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val text = context.contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            }.orEmpty()
            if (text.isBlank()) {
                hint = "文件为空或无法读取（仅支持 UTF-8 文本）"
            } else {
                raw = text
                fileName = uri.lastPathSegment?.substringAfterLast('/')
                hint = null
            }
        }.onFailure {
            hint = "读取失败：${it.message}"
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
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .imePadding()
        ) {
            Text(
                "导入文档内容",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                "内容会放进输入框，你可在后面补充问题，发送后 AI 即可基于它回复",
                fontSize = 11.5.sp,
                color = ext.muted,
            )

            Spacer(Modifier.height(14.dp))

            // 支持格式说明
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.06f))
                    .padding(11.dp)
            ) {
                Text(
                    "可用格式",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(5.dp))
                listOf(
                    "「我：」/「AI：」逐行标记的纯文本",
                    "通用 JSON：{\"messages\":[{\"role\":\"user\",\"content\":\"…\"}]}",
                    "ChatGPT 导出的 conversations.json",
                    "无格式的整段文档 → 作为一条消息导入",
                ).forEach { t ->
                    Text("· $t", fontSize = 10.5.sp, color = ext.muted, lineHeight = 16.sp)
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                        .clickable {
                            picker.launch(
                                arrayOf("application/json", "text/plain", "text/markdown", "*/*")
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "选择文件",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(ext.surfaceElevated)
                        .clickable { hint = "在下方输入框长按即可粘贴" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("或粘贴文本", fontSize = 12.5.sp, color = ext.muted)
                }
            }

            if (fileName != null) {
                Spacer(Modifier.height(7.dp))
                Text(
                    "已载入：$fileName",
                    fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                )
            }

            Spacer(Modifier.height(12.dp))

            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ext.surfaceElevated)
                    .padding(12.dp)
            ) {
                if (raw.isEmpty()) {
                    Text(
                        "我：最近有点累\nAI：听起来是工作的事？\n\n或直接粘贴一整段文档",
                        fontSize = 11.5.sp,
                        color = ext.muted.copy(alpha = 0.45f),
                        lineHeight = 18.sp,
                    )
                }
                BasicTextField(
                    value = raw,
                    onValueChange = { raw = it; hint = null },
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp, max = 300.dp),
                )
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (raw.isEmpty()) "" else "${raw.length} 字符",
                    fontSize = 10.5.sp,
                    color = ext.muted.copy(alpha = 0.7f),
                    modifier = Modifier.weight(1f),
                )
                if (raw.isNotEmpty()) {
                    Text(
                        "清空",
                        fontSize = 11.sp,
                        color = ext.muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { raw = ""; fileName = null }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            hint?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, fontSize = 11.sp, color = ext.danger, lineHeight = 16.sp)
            }

            Spacer(Modifier.height(14.dp))

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (raw.isNotBlank() && !working) MaterialTheme.colorScheme.primary
                        else ext.muted.copy(alpha = 0.18f)
                    )
                    .clickable(enabled = raw.isNotBlank() && !working) {
                        working = true
                        onAppend(raw, importSourceLabel(fileName, raw)) { working = false }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (working) "正在处理…" else "放入输入框",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (raw.isNotBlank()) MaterialTheme.colorScheme.onPrimary else ext.muted,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 导出

private fun exportMarkdown(
    conv: ConversationEntity?,
    messages: List<MessageEntity>,
): String {
    val sb = StringBuilder()
    sb.appendLine("# ${conv?.title ?: "对话"}")
    sb.appendLine()
    sb.appendLine("- 角色：${conv?.roleName ?: ""}")
    sb.appendLine("- 模型：${conv?.modelLabel ?: ""}")
    sb.appendLine("- 时间：${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date())}")
    sb.appendLine()
    sb.appendLine("---")
    sb.appendLine()
    messages.forEach { m ->
        sb.appendLine(if (m.role == "user") "**我：**" else "**${conv?.roleName ?: "AI"}：**")
        sb.appendLine()
        sb.appendLine(m.content)
        sb.appendLine()
    }
    return sb.toString()
}

/**
 * 把 Markdown 文本写入系统文件选择器指定的位置。
 * 返回是否成功写入。
 */
private fun writeMarkdownFile(
    context: android.content.Context,
    uri: android.net.Uri,
    text: String,
): Boolean = runCatching {
    context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
        out.write(text.toByteArray(Charsets.UTF_8))
        out.flush()
    } ?: return false
    true
}.getOrDefault(false)


@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ModelSwitchSheet(
    providers: List<com.mindisle.app.data.model.Provider>,
    currentProviderId: String,
    currentModelId: String,
    onDismiss: () -> Unit,
    onPick: (com.mindisle.app.data.model.Provider, com.mindisle.app.data.model.ModelConfig) -> Unit,
    onManage: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp)
                .heightIn(max = 560.dp)
        ) {
            Text("切换模型", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(3.dp))
            Text(
                "只影响接下来的回复，已有消息不变",
                fontSize = 11.5.sp,
                color = ext.muted,
            )
            Spacer(Modifier.height(12.dp))

            if (providers.isEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ext.surfaceElevated)
                        .clickable { onManage() }
                        .padding(16.dp)
                ) {
                    Text(
                        "没有可用模型，点此去配置",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                androidx.compose.foundation.lazy.LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    providers.forEach { prov ->
                        item(key = "prov_${prov.id}") {
                            Text(
                                prov.name,
                                fontSize = 10.5.sp,
                                color = ext.muted,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
                            )
                        }
                        items(prov.models.filter { it.enabled }, key = { "m_${prov.id}_${it.id}" }) { m ->
                            val on = prov.id == currentProviderId && m.id == currentModelId
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(
                                        if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)
                                        else ext.surfaceElevated
                                    )
                                    .clickable { onPick(prov, m) }
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        m.label,
                                        fontSize = 13.sp,
                                        color = if (on) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurface,
                                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${Tokens.windowLabel(m.contextWindow)} · T ${String.format("%.1f", m.temperature)}",
                                        fontSize = 10.5.sp,
                                        color = ext.muted,
                                    )
                                }
                                if (on) {
                                    Text("当前", fontSize = 10.5.sp, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ext.surfaceElevated)
                    .clickable { onManage() },
                contentAlignment = Alignment.Center,
            ) {
                Text("管理模型配置", fontSize = 12.5.sp, color = ext.muted)
            }
        }
    }
}
