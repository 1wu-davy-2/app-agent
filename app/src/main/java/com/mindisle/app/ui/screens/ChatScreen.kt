package com.mindisle.app.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ListAlt
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.VolumeUp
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.asImageBitmap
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
import com.mindisle.app.data.model.ImagePart
import com.mindisle.app.data.model.Role
import com.mindisle.app.data.model.Skill
import com.mindisle.app.ui.BackConsumed
import com.mindisle.app.ui.LocalBackConsumed
import com.mindisle.app.ui.components.HairlineDivider
import com.mindisle.app.ui.components.MarkdownText
import com.mindisle.app.ui.components.Pill
import com.mindisle.app.ui.components.TypingDots
import com.mindisle.app.ui.LocalAppViewModel
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.util.ChatImporter
import com.mindisle.app.util.DisplayNames
import com.mindisle.app.util.ImageCompressor
import com.mindisle.app.util.Tokens
import com.mindisle.app.vm.AppViewModel
import com.mindisle.app.vm.ChatViewModel
import kotlinx.coroutines.launch

/** 单会话技能挂载上限，与 [com.mindisle.app.data.Seeds.MAX_SKILLS_PER_CONVERSATION] 保持一致 */
private const val MAX_SKILLS = com.mindisle.app.data.Seeds.MAX_SKILLS_PER_CONVERSATION

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(
    vm: AppViewModel,
    convId: String,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    /** 分叉出新会话后跳到它。由 RootScreen 传入，本页不做导航 */
    onOpenChat: (String) -> Unit = {},
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val chatVm: ChatViewModel = viewModel(key = "chat_$convId") {
        ChatViewModel(
            repo = vm.repo,
            convId = convId,
            imageRepo = vm.imageRepo,
            // 是否真正注入工具由 buildRequest 按 supportsVision 再判一次，
            // 这里只表示「App 具备生图能力」
            imageToolAvailable = true,
            // 记忆写入用同一个仓库：会话级 VM 拿不到 AppViewModel，必须显式传入
            memoryRepo = vm.memoryRepo,
            backup = vm.backup,
        )
    }
    val messages by chatVm.messages.collectAsStateWithLifecycle()
    val streaming by chatVm.streaming.collectAsStateWithLifecycle()
    val streamingId by chatVm.streamingId.collectAsStateWithLifecycle()
    val usage by chatVm.usage.collectAsStateWithLifecycle()
    val error by chatVm.error.collectAsStateWithLifecycle()
    val speakingId by vm.speakingId.collectAsStateWithLifecycle()

    // 记录已自动朗读过的消息，避免重组时重复播报
    var lastAutoSpokenId by remember(convId) { mutableStateOf<String?>(null) }

    // 标记「本页发生过流式」，只有真正聊过一轮才计数，
    // 避免打开历史会话时把最后一条旧消息误判成新一轮
    var streamedHere by remember(convId) { mutableStateOf(false) }
    LaunchedEffect(streaming) {
        if (streaming) streamedHere = true
    }

    // 离开会话页时停播，避免声音跟着用户跑到别的页面
    DisposableEffect(convId) {
        onDispose { vm.stopSpeaking() }
    }

    // 流式结束：自动朗读 + 打赏轮次计数
    LaunchedEffect(streaming, streamingId, messages) {
        if (streaming || streamingId != null) return@LaunchedEffect
        val last = messages.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }
            ?: return@LaunchedEffect
        if (last.id == lastAutoSpokenId) return@LaunchedEffect
        lastAutoSpokenId = last.id

        // 一轮对话完成：累计打赏提醒的轮数（仅本页真实聊过才算）
        if (streamedHere) {
            streamedHere = false
            vm.onConversationRoundFinished()
        }

        if (!root.settings.autoSpeak) return@LaunchedEffect
        if (last.content.length > root.settings.autoSpeakMaxChars) return@LaunchedEffect
        vm.speakMessage(last.id, last.content)
    }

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
    // 导入文档暂存在内存：输入框只显示文件 chip，发送时才作为 user 消息入库
    var pendingDoc by remember { mutableStateOf<Pair<String, String>?>(null) }
    // 待发送图片（Base64 内联），输入框只显示缩略 chip
    var pendingImages by remember { mutableStateOf<List<Pair<String, ImagePart>>>(emptyList()) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var compressing by remember { mutableStateOf(false) }
    var sendingDoc by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showTitleMenu by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var editText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showImportSheet by remember { mutableStateOf(false) }
    var openMenuId by remember { mutableStateOf<String?>(null) }
    var showQuestionNav by remember { mutableStateOf(false) }
    // 输入框里待发送文档的预览
    var previewPendingDoc by remember { mutableStateOf(false) }
    // 分叉确认：整段复制时 forkFromMsgId 为空串，单条分叉时为该消息 id。
    // 用同一个 state 承载两种入口，避免两套几乎一样的对话框。
    var forkFromMsgId by remember { mutableStateOf<String?>(null) }
    // 分叉确认框里的「保留 N 条」——按实际会被复制的条数算（排除占位与空失败消息），
    // 否则对话框说 10 条、进新会话只有 8 条，用户会怀疑丢消息
    val forkKeepCount = remember(forkFromMsgId, messages) {
        val id = forkFromMsgId
        val end = if (id.isNullOrBlank()) messages.lastIndex
        else messages.indexOfFirst { it.id == id }
        if (end < 0) 0 else messages.subList(0, end + 1).count {
            it.imageWorkId != MessageEntity.PAINTING_PLACEHOLDER &&
                !(it.failed && it.content.isBlank())
        }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // 键盘是否弹起：键盘顶起会压缩消息区，需要重新贴底
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val imeVisible = WindowInsets.isImeVisible

    // 导入文档可用的上下文预算：留出余量给追问和历史消息
    val docModel = root.providers.firstOrNull { it.id == conv?.providerId }
        ?.models?.firstOrNull { it.id == conv?.modelId }
    val docBudget = remember(docModel?.contextWindow, docModel?.maxOutputTokens, root.settings.historyBudgetRatio) {
        val ctx = docModel?.contextWindow ?: 32_000
        val base = (ctx * root.settings.historyBudgetRatio).toInt().coerceAtLeast(2000) -
            (docModel?.maxOutputTokens ?: 4096).coerceAtMost(ctx / 4)
        // 不超过模型窗口的 50%，并留出余量给追问和历史消息
        minOf((base.coerceAtLeast(2000) * 0.6).toInt(), (ctx * 0.5).toInt())
            .coerceAtLeast(2000)
    }

    // 返回键优先级：先关闭本页弹层（Sheet / Dialog / Menu），再由 RootScreen 退栈
    val overlayOpen = showSettingsSheet || showTitleMenu || editTarget != null || deleteTarget != null ||
        showModelPicker || showImportSheet || showAttachMenu || openMenuId != null || showQuestionNav ||
        forkFromMsgId != null
    val backConsumed = LocalBackConsumed.current
    BackHandler(enabled = overlayOpen) {
        when {
            forkFromMsgId != null -> forkFromMsgId = null
            showQuestionNav -> showQuestionNav = false
            showAttachMenu -> showAttachMenu = false
            showTitleMenu -> showTitleMenu = false
            showModelPicker -> showModelPicker = false
            showSettingsSheet -> showSettingsSheet = false
            showImportSheet -> showImportSheet = false
            editTarget != null -> editTarget = null
            deleteTarget != null -> deleteTarget = null
            openMenuId != null -> openMenuId = null
        }
    }
    LaunchedEffect(overlayOpen, convId) {
        backConsumed.value = BackConsumed(convId, overlayOpen)
    }
    DisposableEffect(convId) {
        onDispose {
            if (backConsumed.value.owner == convId) backConsumed.value = BackConsumed("", false)
        }
    }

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

    // 图片多选：压缩成 Base64 后再挂到输入框 chip
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            compressing = true
            val added = mutableListOf<Pair<String, ImagePart>>()
            var failed = 0
            uris.take(4).forEach { uri ->
                // 与文档导入同源：查 DISPLAY_NAME，避免出现 document:1000289504 这种 id
                val name = DisplayNames.resolve(context, uri, "图片")
                ImageCompressor.compress(context, uri).onSuccess { part ->
                    added.add(name to part)
                }.onFailure { failed++ }
            }
            compressing = false
            pendingImages = (pendingImages + added).take(4)
            val msg = buildString {
                append("已添加 ${added.size} 张图片")
                if (failed > 0) append("，$failed 张读取失败")
                if (uris.size > 4) append("（单次最多 4 张）")
            }
            vm.showToast(msg)
        }
    }

    // 自动滚动到底：流式时用瞬时滚动避免逐字动画卡顿。
    // 但只在「用户本来就贴着底部」时才跟随——否则用户上滑翻旧消息会被不断拽回来。
    val atBottom by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
                ?: return@derivedStateOf true
            val total = listState.layoutInfo.totalItemsCount
            last.index >= total - 1 && last.offset + last.size <=
                listState.layoutInfo.viewportEndOffset + 80
        }
    }
    LaunchedEffect(messages.size, messages.lastOrNull()?.content?.length) {
        if (messages.isEmpty()) return@LaunchedEffect
        // 用户正在看历史消息时不打扰
        if (!atBottom && !streaming) return@LaunchedEffect
        val target = (messages.size - 1).coerceAtLeast(0)
        if (streaming) listState.scrollToItem(target) else listState.animateScrollToItem(target)
    }

    // 输入框获得焦点 / 键盘弹起后，可视区变矮，需要重新贴底，否则最新消息被键盘顶出屏幕
    LaunchedEffect(imeVisible) {
        if (imeVisible && messages.isNotEmpty()) {
            listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
        }
    }

    LaunchedEffect(error) {
        error?.let {
            vm.showToast(it)
            chatVm.clearError()
        }
    }

    /** 发送：先提交 pendingDoc 为 user 消息，再发用户输入的问题（空输入用默认追问），图片随最后一次请求携带 */
    fun submitMessage() {
        if (streaming || sendingDoc || compressing) return
        val doc = pendingDoc
        val typed = input.trim()
        val images = pendingImages.map { it.second }
        if (doc == null && typed.isEmpty() && images.isEmpty()) return
        val question = typed.ifEmpty {
            when {
                doc != null && images.isNotEmpty() -> "请帮我看看这个文件和图片"
                doc != null -> "请帮我看看这个文件"
                images.isNotEmpty() -> "请帮我看看这张图片"
                else -> return
            }
        }
        if (doc == null) {
            input = ""
            pendingImages = emptyList()
            vm.stopSpeaking()
            chatVm.send(
                question, role, skills, root.settings.streaming, { },
                sourceLabel = "", images = images,
            )
            return
        }
        sendingDoc = true
        chatVm.appendFromText(
            raw = doc.second,
            modelLabel = conv?.modelLabel.orEmpty(),
            sourceLabel = doc.first,
            maxDocTokens = docBudget,
            onDone = { outcome ->
                sendingDoc = false
                if (outcome.count > 0) {
                    pendingDoc = null
                    pendingImages = emptyList()
                    input = ""
                    vm.showToast(
                        if (outcome.truncated) "文档已加入对话，内容已按模型窗口截断"
                        else "文档已加入对话"
                    )
                    chatVm.send(
                        question, role, skills, root.settings.streaming, { },
                        sourceLabel = "", images = images,
                    )
                }
            },
        )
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
                    // 分支标记：让用户一眼知道这条线是从别处复制出来的，
                    // 改它不会影响原来的会话。放标题下方的小字里，不抢标题空间。
                    if (conv?.parentConvId?.isNotBlank() == true) {
                        Icon(
                            Icons.AutoMirrored.Rounded.CallSplit, null,
                            tint = ext.muted,
                            modifier = Modifier.size(11.dp),
                        )
                        Spacer(Modifier.width(3.dp))
                        Text("分支", fontSize = 11.5.sp, color = ext.muted)
                        Text(" · ", fontSize = 11.5.sp, color = ext.muted)
                    }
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
            // 对话设置：包含系统提示词 + 技能开关 + 角色参数。
            // 有启用技能时在图标右上角显示数量，让用户知道这里能改技能。
            Box {
                Icon(
                    Icons.Rounded.Tune, "对话设置",
                    tint = if (skillIds.isEmpty()) ext.muted else MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { showSettingsSheet = true }
                        .padding(9.dp)
                        .size(19.dp),
                )
                if (skillIds.isNotEmpty()) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 4.dp, end = 3.dp)
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            skillIds.size.toString(),
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            }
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
        // 点击空白处清除文本选中态：SelectionContainer 本身不会响应空白点击，
        // 这里用 pointerInput 捕获短按，并通过递增 selResetKey 强制消息区重组，
        // 重组后旧的选区状态被丢弃，视觉上就是取消选中。
        var selResetKey by remember { mutableIntStateOf(0) }
        Box(
            Modifier
                .weight(1f)
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { selResetKey++ })
                }
        ) {
            androidx.compose.runtime.key(selResetKey) {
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
                        isSpeaking = speakingId == m.id,
                        onSpeak = { vm.speakMessage(m.id, m.content) },
                        onCopy = {
                            scope.launch {
                                // handled inside bubble
                            }
                        },
                        onRegenerate = {
                            vm.stopSpeaking()
                            lastAutoSpokenId = null
                            chatVm.regenerate(m.id, role, skills, root.settings.streaming)
                        },
                        onEdit = { editTarget = m; editText = m.content },
                        onDelete = { deleteTarget = m },
                        // 只有真实的对话消息才能当分叉点：system 与「正在画…」占位没有意义。
                        // 正在流式的那条也不行——复制到的只是半句话，
                        // 而且新会话会把「生成到一半」的状态固化下来。
                        canFork = streamingId != m.id &&
                            (m.role == "user" || m.role == "assistant") &&
                            m.imageWorkId != MessageEntity.PAINTING_PLACEHOLDER,
                        onFork = { forkFromMsgId = m.id },
                        menuExpanded = openMenuId == m.id,
                        onMenuChange = { open -> openMenuId = if (open) m.id else null },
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

            // 上滑翻历史时，右下角浮出「回到最新」，点一下贴底
            androidx.compose.animation.AnimatedVisibility(
                visible = !atBottom && messages.isNotEmpty(),
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(140)),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = 14.dp),
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable {
                            scope.launch {
                                listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
                            }
                        }
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.ArrowDownward, null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "回到最新",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            }  // key(selResetKey)

            // 提问导航浮层：把本会话里所有用户提问列成一列，点一下跳到那条消息
            androidx.compose.animation.AnimatedVisibility(
                visible = showQuestionNav,
                enter = fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.94f),
                exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.94f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 10.dp, top = 6.dp),
            ) {
                val questions = remember(messages) {
                    messages.withIndex()
                        .filter { it.value.role == "user" }
                        .map { it.index to it.value }
                }
                Column(
                    Modifier
                        .widthIn(max = 280.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(vertical = 6.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "提问导航",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ext.muted,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${questions.size} 条",
                            fontSize = 10.sp,
                            color = ext.muted.copy(alpha = 0.7f),
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Rounded.Close, "关闭",
                            tint = ext.muted,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { showQuestionNav = false }
                                .padding(5.dp)
                                .size(14.dp),
                        )
                    }
                    if (questions.isEmpty()) {
                        Text(
                            "还没有提问",
                            fontSize = 11.5.sp,
                            color = ext.muted,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        )
                    } else {
                        LazyColumn(
                            Modifier.heightIn(max = 340.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                start = 8.dp, end = 8.dp, bottom = 4.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                        ) {
                            items(questions, key = { it.second.id }) { (index, m) ->
                                val label = m.content.replace("\n", " ").trim()
                                    .ifBlank { m.sourceLabel.ifBlank { "（空消息）" } }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            showQuestionNav = false
                                            scope.launch { listState.animateScrollToItem(index) }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (m.sourceLabel.isNotBlank()) {
                                        Icon(
                                            Icons.Rounded.Description, null,
                                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                            modifier = Modifier.size(12.dp),
                                        )
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text(
                                        label,
                                        fontSize = 11.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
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
            pendingDoc?.let { doc ->
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                RoundedCornerShape(8.dp),
                            )
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                            .clickable(enabled = !sendingDoc) { previewPendingDoc = true }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Description, null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                doc.first.substringBefore(" · ").take(30),
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "查看",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "×",
                                fontSize = 13.sp,
                                color = ext.muted,
                                modifier = Modifier.clickable(enabled = !sendingDoc) { pendingDoc = null },
                            )
                        }
                    }
                    Spacer(Modifier.width(7.dp))
                    Text("发送时一起提交", fontSize = 10.sp, color = ext.muted)
                }
            }
            // 图片附件 chips：缩略图 + 文件名，点击移除
            if (pendingImages.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    pendingImages.forEachIndexed { idx, (name, part) ->
                        Column(
                            Modifier
                                .widthIn(max = 96.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                    RoundedCornerShape(8.dp),
                                )
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                                .clickable(enabled = !sendingDoc) {
                                    pendingImages = pendingImages.toMutableList().also { it.removeAt(idx) }
                                }
                                .padding(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ImageThumb(part.thumbBase64, size = 60)
                            Spacer(Modifier.height(3.dp))
                            Text(
                                name,
                                fontSize = 9.5.sp,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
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
                    .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                // + 号：图片 / 文档（都支持多选）
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !streaming && !compressing) { showAttachMenu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Add, "添加附件",
                        tint = if (streaming || compressing) ext.muted.copy(alpha = 0.4f) else ext.muted,
                        modifier = Modifier.size(21.dp),
                    )
                }
                DropdownMenu(
                    expanded = showAttachMenu,
                    onDismissRequest = { showAttachMenu = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    DropdownMenuItem(
                        text = { Text("图片（可多选）") },
                        leadingIcon = { Icon(Icons.Rounded.Image, null, Modifier.size(18.dp)) },
                        onClick = {
                            showAttachMenu = false
                            if (docModel?.supportsVision != true) {
                                vm.showToast("当前模型未开启图片输入，请到「模型参数」里勾选「支持图片输入」")
                            } else {
                                imagePicker.launch("image/*")
                            }
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("文档（可多选）") },
                        leadingIcon = { Icon(Icons.Rounded.Description, null, Modifier.size(18.dp)) },
                        onClick = { showAttachMenu = false; showImportSheet = true },
                    )
                }
                Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    if (input.isEmpty()) {
                        Text(
                            if (streaming) "正在回复…"
                        else if (pendingDoc != null) "基于这个文件，你想问什么？"
                        else "说点什么",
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
                                input.isNotBlank() || pendingDoc != null -> MaterialTheme.colorScheme.primary
                                else -> ext.muted.copy(alpha = 0.14f)
                            }
                        )
                        .clickable(enabled = streaming || ((input.isNotBlank() || pendingDoc != null) && !sendingDoc)) {
                            if (streaming) {
                                vm.stopSpeaking()
                                chatVm.stop()
                            } else submitMessage()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (streaming) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                        if (streaming) "停止" else "发送",
                        tint = when {
                            streaming -> MaterialTheme.colorScheme.error
                            input.isNotBlank() || pendingDoc != null -> MaterialTheme.colorScheme.onPrimary
                            else -> ext.muted
                        },
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }

    // ---------------------------------------------------------- 待发送文档预览
    if (previewPendingDoc) {
        pendingDoc?.let { doc ->
            com.mindisle.app.ui.components.DocumentPreviewDialog(
                fileName = doc.first.substringBefore(" · "),
                content = doc.second,
                onDismiss = { previewPendingDoc = false },
            )
        }
    }

    // ---------------------------------------------------------- 标题菜单
    // 用 Dialog 而不是 DropdownMenu：DropdownMenu 需要锚点，这里没有，
    // 会默认弹到屏幕左下角。Dialog 居中更符合「设置菜单」的预期。
    if (showTitleMenu) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showTitleMenu = false },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = true
            ),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(vertical = 6.dp)
            ) {
                TitleMenuItem(Icons.Rounded.ListAlt, "提问导航") {
                    showTitleMenu = false; showQuestionNav = true
                }
                TitleMenuItem(Icons.Rounded.Edit, "编辑系统提示词") {
                    showTitleMenu = false; showSettingsSheet = true
                }
                TitleMenuItem(Icons.Rounded.Description, "导入文档内容") {
                    showTitleMenu = false; showImportSheet = true
                }
                // 整会话级别的分叉：空串表示整段复制。
                // 消息数为 0 时没有意义，直接不显示。
                if (messages.isNotEmpty()) {
                    TitleMenuItem(Icons.AutoMirrored.Rounded.CallSplit, "复制为新会话") {
                        showTitleMenu = false; forkFromMsgId = ""
                    }
                }
                TitleMenuItem(Icons.Rounded.Download, "导出为 Markdown 文件") {
                    showTitleMenu = false
                    val text = exportMarkdown(conv, messages)
                    val name = (conv?.title ?: "对话")
                        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                        .take(60) + ".md"
                    startExport(name to text)
                }
                TitleMenuItem(Icons.Rounded.DeleteSweep, "清空消息", danger = true) {
                    showTitleMenu = false
                    messages.forEach { chatVm.deleteMessage(it.id) }
                }
            }
        }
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
            onClearSkills = {
                vm.updateConversationSkills(convId, emptyList())
                vm.showToast("已取消全部技能")
            },
            onLimitReached = {
                vm.showToast("最多挂载 $MAX_SKILLS 个技能，先取消一个")
            },
            onApplyRecommended = {
                val ids = com.mindisle.app.data.Seeds.defaultSkillsFor(
                    role?.id,
                    root.skills.filter { it.enabled }.map { it.id }.toSet(),
                )
                vm.updateConversationSkills(convId, ids)
                vm.showToast("已套用 ${ids.size} 个推荐技能")
            },
            onOpenSettings = { showSettingsSheet = false; onOpenSettings() },
        )
    }

    // ---------------------------------------------------------- 导入文档内容
    if (showImportSheet) {
        ImportToChatSheet(
            onDismiss = { showImportSheet = false },
            onAppend = { raw, sourceLabel, done ->
                // 只暂存到内存，输入框显示文件 chip；发送时再入库并按模型窗口截断
                pendingDoc = sourceLabel to raw
                done(true)
                showImportSheet = false
                vm.showToast("文件已载入，输入问题后发送即可")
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

    // ---------------------------------------------------------- 分叉确认
    // 两个入口共用一个对话框：标题和文案按「整段 / 到某条为止」分叉。
    // 说明里必须写清「之后两边独立」，否则用户会担心改一边会不会影响另一边。
    forkFromMsgId?.let { fromId ->
        val whole = fromId.isBlank()
        val count = forkKeepCount.coerceAtLeast(0)
        AlertDialog(
            onDismissRequest = { forkFromMsgId = null },
            title = { Text(if (whole) "复制为新会话？" else "从这条分叉？") },
            text = {
                Text(
                    if (whole) {
                        "会创建一个包含当前全部 $count 条消息的新会话，之后两边独立发展。"
                    } else {
                        "会保留到这条为止的 $count 条消息，之后在新会话里继续，两边独立发展。"
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = fromId
                    forkFromMsgId = null
                    vm.forkConversation(convId, id) { newId -> onOpenChat(newId) }
                }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { forkFromMsgId = null }) { Text("取消") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}

// ------------------------------------------------------------------ 生图结果气泡

/**
 * AI 生成图片的消息气泡。
 *
 * 两种状态：
 * - `imageWorkId == PAINTING_PLACEHOLDER`：显示「正在画…」占位卡
 * - 其他：显示真实图片，点开可全屏看原图
 */
@Composable
private fun GeneratedImageBubble(
    m: MessageEntity,
    roleEmoji: String,
    onDelete: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val isPainting = m.imageWorkId == ChatViewModel.PAINTING_PLACEHOLDER
    var showPreview by remember { mutableStateOf(false) }

    // 从作品列表里找到这张图
    val works = remember { mutableStateOf<List<com.mindisle.app.data.db.ImageWorkEntity>>(emptyList()) }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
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

        if (isPainting) {
            // 占位卡：转圈 + 提示
            Column(
                Modifier
                    .widthIn(max = 190.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.05f))
                    .border(
                        1.5.dp,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                        RoundedCornerShape(13.dp),
                    )
                    .padding(horizontal = 20.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(9.dp))
                Text(
                    "正在画…",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(2.dp))
                Text("约 30 秒", fontSize = 9.5.sp, color = ext.muted)
            }
        } else {
            // 真实图片：从 image_works 里查路径
            GeneratedImageCard(
                workId = m.imageWorkId,
                onOpen = { showPreview = true },
                onDelete = onDelete,
            )
        }
    }

    if (showPreview && !isPainting) {
        // 复用已有的全屏图片查看（传作品文件路径的 Base64 太重，这里直接用文件预览）
        ImageFilePreviewDialog(
            workId = m.imageWorkId,
            onDismiss = { showPreview = false },
        )
    }
}

/** 图片卡片：加载 image_works 里的文件并展示 */
@Composable
private fun GeneratedImageCard(
    workId: String,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    // 用一个轻量的全局查询：通过 LocalContext 拿不到 VM，改用 CompositionLocal 传
    val vm = LocalAppViewModel.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val works by vm.imageWorks.collectAsStateWithLifecycle(initialValue = emptyList())
    val work = works.firstOrNull { it.id == workId }

    Column(
        Modifier
            .widthIn(max = 200.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, ext.hairline, RoundedCornerShape(13.dp))
            .clickable { onOpen() }
    ) {
        if (work != null) {
            com.mindisle.app.ui.components.LocalImageBox(
                filePath = work.filePath,
                aspectRatio = if (work.width > 0 && work.height > 0)
                    work.width.toFloat() / work.height.toFloat() else 3f / 4f,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                com.mindisle.app.ui.components.Pill(
                    "PNG",
                    color = MaterialTheme.colorScheme.primary,
                    filled = true,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "${work.width}×${work.height}",
                    fontSize = 9.5.sp,
                    color = ext.muted,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "保存",
                    fontSize = 9.5.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .clickable {
                            scope.launch {
                                val ok = com.mindisle.app.util.GallerySaver.saveFile(
                                    context, work.filePath
                                )
                                vm.showToast(
                                    if (ok) "已保存到相册" else "保存失败，请检查相册权限"
                                )
                            }
                        }
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    "删除",
                    fontSize = 9.5.sp,
                    color = ext.danger.copy(alpha = 0.8f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .clickable { onDelete() }
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        } else {
            Box(
                Modifier.fillMaxWidth().height(140.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("图片已删除", fontSize = 11.sp, color = ext.muted)
            }
        }
    }
}

/** 全屏查看生成的原图（按文件路径读，不经过 Base64） */
@Composable
private fun ImageFilePreviewDialog(
    workId: String,
    onDismiss: () -> Unit,
) {
    val vm = LocalAppViewModel.current
    val works by vm.imageWorks.collectAsStateWithLifecycle(initialValue = emptyList())
    val work = works.firstOrNull { it.id == workId }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.96f))
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            if (work != null) {
                com.mindisle.app.ui.components.LocalImageBox(
                    filePath = work.filePath,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Icon(
                Icons.Rounded.Close, "关闭",
                tint = Color.White.copy(alpha = 0.85f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable { onDismiss() }
                    .padding(8.dp)
                    .size(20.dp),
            )
        }
    }
}

// ------------------------------------------------------------------ 消息气泡

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    m: MessageEntity,
    roleEmoji: String,
    isStreaming: Boolean,
    isSpeaking: Boolean,
    onSpeak: () -> Unit,
    onCopy: () -> Unit,
    onRegenerate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    /** 是否提供「从这条分叉」 */
    canFork: Boolean,
    onFork: () -> Unit,
    menuExpanded: Boolean,
    onMenuChange: (Boolean) -> Unit,
) {
    val ext = LocalExtendedColors.current
    val clip = LocalClipboardManager.current
    val isUser = m.role == "user"
    // 导入的文档消息只展示预览，避免 Compose 再次排版几十万字符
    // 只有「导入的文档」才渲染成文件卡片；普通超长文本仍按长消息处理
    val isDocMessage = isUser && m.sourceLabel.isNotBlank()
    val compactDoc = isDocMessage || m.content.length > 2000
    // 思考过程折叠状态：生成中自动展开，结束后自动收起。
    // userTouched 记录用户是否手动点过——点过之后就不再自动干预，尊重用户选择。
    var showReasoning by remember { mutableStateOf(false) }
    var userTouchedReasoning by remember { mutableStateOf(false) }
    LaunchedEffect(isStreaming, m.reasoning.isNotBlank()) {
        if (userTouchedReasoning) return@LaunchedEffect
        showReasoning = isStreaming && m.reasoning.isNotBlank()
    }
    var actionsExpanded by remember { mutableStateOf(false) }
    // 点击预览：文档全屏阅读 / 图片全屏放大
    var previewDoc by remember { mutableStateOf(false) }
    var previewImage by remember { mutableStateOf<String?>(null) }
    // 只有 AI 回复且拿到了用量/耗时才显示底部信息，用户消息保持干净
    val hasMetrics = !isUser && !isStreaming &&
        (m.completionTokens > 0 || m.promptTokens > 0 || m.durationMs > 0)

    // 生图结果消息：单独渲染成图片卡片，不走文字气泡
    if (m.imageWorkId.isNotBlank()) {
        GeneratedImageBubble(
            m = m,
            roleEmoji = roleEmoji,
            onDelete = onDelete,
        )
        return
    }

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
                    onLongClick = { onMenuChange(true) },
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
                        .clickable {
                            userTouchedReasoning = true
                            showReasoning = !showReasoning
                        }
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

            // 图片回显：用户发出的图片以缩略图网格展示在正文上方
            val thumbs = remember(m.imageThumbs) {
                m.imageThumbs.split("\n").map { it.trim() }.filter { it.isNotBlank() }
            }
            if (thumbs.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    thumbs.take(4).forEach { b64 ->
                        ImageThumb(b64, onClick = { previewImage = b64 })
                    }
                }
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
            } else if (isDocMessage) {
                // 文档消息：显示成文件卡片，而不是「标题 + 300 字正文」的长文本块。
                // 正文对用户没有阅读价值（本来就是 AI 读的），只保留文件名 + 体量 + 状态。
                val docName = m.sourceLabel.substringBefore(" · ").ifBlank { "文档" }
                val docFmt = m.sourceLabel.substringAfter(" · ", "").ifBlank {
                    DisplayNames.formatOf(docName)
                }
                val fg = if (isUser) ext.onUserBubble else ext.onAiBubble
                Row(
                    Modifier
                        .widthIn(max = 260.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(fg.copy(alpha = 0.10f))
                        .clickable { previewDoc = true }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.Description, null,
                        tint = fg.copy(alpha = 0.85f),
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(
                            docName,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "$docFmt · ${formatCharCount(m.content.length)} · 点击查看",
                            fontSize = 10.sp,
                            color = fg.copy(alpha = 0.65f),
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        Icons.Rounded.ChevronRight, null,
                        tint = fg.copy(alpha = 0.45f),
                        modifier = Modifier.size(15.dp),
                    )
                }
                // 全屏文档预览
                if (previewDoc) {
                    com.mindisle.app.ui.components.DocumentPreviewDialog(
                        fileName = docName,
                        content = m.content,
                        onDismiss = { previewDoc = false },
                    )
                }
            } else if (compactDoc) {
                // 非文档的超长消息（如粘贴了很长的文本）：保留预览卡片，避免 Compose 排版几十万字符
                Column {
                    Text(
                        "长消息（${m.content.length} 字符）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (isUser) ext.onUserBubble else ext.onAiBubble,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        m.content.take(300) + if (m.content.length > 300) "…" else "",
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = if (isUser) ext.onUserBubble else ext.onAiBubble,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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

            // 底部折叠信息：默认只有一行极淡的「用时 · token」，点开才出现操作按钮，
            // 避免每条消息都挂一排按钮影响阅读观感。用户消息与流式中的消息不显示。
            if (hasMetrics) {
                val dim = if (isUser) {
                    ext.onUserBubble.copy(alpha = 0.55f)
                } else ext.onAiBubble.copy(alpha = 0.55f)
                Spacer(Modifier.height(7.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(dim.copy(alpha = 0.18f))
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(5.dp))
                        .clickable { actionsExpanded = !actionsExpanded }
                        .padding(top = 6.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        formatMetrics(m.durationMs, m.promptTokens, m.completionTokens),
                        fontSize = 9.5.sp,
                        color = dim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.weight(1f))
                    Icon(
                        if (actionsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        null,
                        tint = dim,
                        modifier = Modifier.size(13.dp),
                    )
                }
                if (actionsExpanded) {
                    Spacer(Modifier.height(2.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        MetricAction(Icons.Rounded.ContentCopy, "复制", dim) {
                            clip.setText(AnnotatedString(m.content))
                        }
                        MetricAction(Icons.Rounded.Refresh, "重新生成", dim) { onRegenerate() }
                        MetricAction(Icons.Rounded.Delete, "删除", ext.danger.copy(alpha = 0.9f)) { onDelete() }
                        if (m.content.isNotBlank()) {
                            MetricAction(
                                if (isSpeaking) Icons.Rounded.StopCircle else Icons.Rounded.VolumeUp,
                                if (isSpeaking) "停止" else "语音",
                                if (isSpeaking) MaterialTheme.colorScheme.primary
                                else dim,
                            ) { onSpeak() }
                        }
                    }
                }
            }
        }

        // 图片全屏预览（点缩略图触发）
        previewImage?.let { b64 ->
            com.mindisle.app.ui.components.ImagePreviewDialog(
                base64 = b64,
                onDismiss = { previewImage = null },
            )
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { onMenuChange(false) },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            DropdownMenuItem(
                text = { Text("复制") },
                leadingIcon = { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(17.dp)) },
                onClick = {
                    clip.setText(AnnotatedString(m.content))
                    onMenuChange(false)
                },
            )
            if (isUser && !compactDoc) {
                DropdownMenuItem(
                    text = { Text("编辑") },
                    leadingIcon = { Icon(Icons.Rounded.Edit, null, Modifier.size(17.dp)) },
                    onClick = { onMenuChange(false); onEdit() },
                )
            } else {
                DropdownMenuItem(
                    text = { Text("重新生成") },
                    leadingIcon = { Icon(Icons.Rounded.Refresh, null, Modifier.size(17.dp)) },
                    onClick = { onMenuChange(false); onRegenerate() },
                )
            }
            // 从这条分叉：保留到这条为止的历史，之后在新会话里继续。
            // 生图占位消息（还在画）不提供——分叉时它既没有内容也没有结果，
            // 复制过去只会是一条永远转圈的占位。
            if (canFork) {
                DropdownMenuItem(
                    text = { Text("从这条分叉") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.CallSplit, null, Modifier.size(17.dp)) },
                    onClick = { onMenuChange(false); onFork() },
                )
            }
            DropdownMenuItem(
                text = { Text("删除", color = ext.danger) },
                leadingIcon = { Icon(Icons.Rounded.Delete, null, Modifier.size(17.dp), tint = ext.danger) },
                onClick = { onMenuChange(false); onDelete() },
            )
        }
    }
}

/** 消息底部展开后的小操作按钮，尽量压低视觉重量 */
@Composable
private fun MetricAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(tint.copy(alpha = 0.09f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 10.sp, color = tint, maxLines = 1)
    }
}

private fun formatMetrics(durationMs: Long, promptTokens: Int, completionTokens: Int): String = buildString {
    if (durationMs > 0) {
        append(
            if (durationMs < 1000) "${durationMs}ms"
            else String.format("%.1fs", durationMs / 1000.0)
        )
    }
    val total = promptTokens + completionTokens
    if (total > 0) {
        if (isNotEmpty()) append(" · ")
        append(formatTokens(total)).append(" tokens")
        if (promptTokens > 0 && completionTokens > 0) {
            append("（入 ").append(formatTokens(promptTokens))
                .append(" / 出 ").append(formatTokens(completionTokens)).append("）")
        }
    }
    if (isEmpty()) append("本轮用量")
}

private fun formatTokens(n: Int): String = if (n >= 1000) {
    String.format("%.1fk", n / 1000.0)
} else n.toString()

/** 字符数转人类可读体量：2887 → 2.9k 字符 */
private fun formatCharCount(n: Int): String = if (n >= 1000) {
    String.format("%.1fk 字符", n / 1000.0)
} else "$n 字符"

/**
 * 消息气泡里的图片缩略图。
 * 用原生 BitmapFactory 解码 Base64（不引入图片库），解码结果 remember 缓存，
 * 尺寸固定 68dp 方形、圆角裁切，多张并排不撑破气泡。
 * 传了 [onClick] 就可以点开全屏放大。
 */
@Composable
private fun ImageThumb(
    base64: String,
    size: Int = 68,
    onClick: (() -> Unit)? = null,
) {
    val bmp = remember(base64) {
        runCatching {
            val bytes = android.util.Base64.decode(base64, android.util.Base64.NO_WRAP)
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }
    // 不要手动 recycle：BitmapPainter 交给 RenderNode 异步绘制，
    // 提前回收会在下一帧抛 "trying to use a recycled bitmap" 导致闪退。
    // Android 8.0+ 的 bitmap 像素内存由 GC 管理，失去引用即回收。
    val painter = bmp?.let { androidx.compose.ui.graphics.painter.BitmapPainter(it.asImageBitmap()) }
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.06f))
            .then(
                if (onClick != null) Modifier.clickable { onClick() } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (painter != null) {
            androidx.compose.foundation.Image(
                painter = painter,
                contentDescription = "图片",
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                Icons.Rounded.Image, null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp),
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
    onClearSkills: () -> Unit,
    onLimitReached: () -> Unit,
    onApplyRecommended: () -> Unit,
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
                // 关键：内置技能有 25 个，纵向铺开远超 620dp。
                // 之前这里只有 heightIn 没有 verticalScroll，超出的部分被直接裁掉，
                // 用户只能看到最前面几条技能，后面的和「管理模型与技能」按钮都点不到。
                .verticalScroll(rememberScrollState())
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("技能挂载", style = MaterialTheme.typography.labelMedium, color = ext.muted, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(6.dp))
                Text(
                    "${activeSkillIds.size}/$MAX_SKILLS",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (activeSkillIds.size >= MAX_SKILLS) ext.danger else MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.weight(1f))
                if (activeSkillIds.isNotEmpty()) {
                    Text(
                        "全部取消",
                        style = MaterialTheme.typography.labelSmall,
                        color = ext.muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onClearSkills() }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "技能是追加给模型的行为指令，同时挂太多会互相稀释，建议 $MAX_SKILLS 个以内",
                style = MaterialTheme.typography.labelSmall,
                color = ext.muted,
            )
            // 老会话是在「默认勾选」这个改动之前建的，skillIdsCsv 里可能一个都没有。
            // 不自动改用户数据，给一个一键套用的入口，点一下才写。
            val recommended = remember(role?.id, allSkills) {
                com.mindisle.app.data.Seeds.defaultSkillsFor(
                    role?.id,
                    allSkills.filter { it.enabled }.map { it.id }.toSet(),
                )
            }
            if (recommended.isNotEmpty() && recommended.toSet() != activeSkillIds) {
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                        .clickable { onApplyRecommended() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "套用「${role?.name ?: "当前角色"}」推荐技能（${recommended.size} 个）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            // 冲突检测是纯 UI 层：只读 activeSkillIds，不额外写库
            val conflicts = remember(activeSkillIds, allSkills) {
                com.mindisle.app.data.Seeds.conflictsIn(activeSkillIds, allSkills)
            }
            val conflictedIds = remember(conflicts) {
                conflicts.flatMap { listOf(it.first.id, it.second.id) }.toSet()
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // 已挂载的排前面，避免它们在 25 条里被滚到看不见的位置
                val ordered = remember(allSkills, activeSkillIds) {
                    allSkills.sortedByDescending { it.id in activeSkillIds }
                }
                ordered.forEach { s ->
                    val on = s.id in activeSkillIds
                    val full = !on && activeSkillIds.size >= MAX_SKILLS
                    val clash = on && s.id in conflictedIds
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(11.dp))
                            .background(
                                when {
                                    on -> MaterialTheme.colorScheme.primary.copy(alpha = 0.09f)
                                    full -> ext.surfaceElevated.copy(alpha = 0.5f)
                                    else -> ext.surfaceElevated
                                }
                            )
                            .clickable { if (!full) onToggleSkill(s.id) else onLimitReached() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (clash) "${s.name} ⚠" else s.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = when {
                                        clash -> ext.danger
                                        on -> MaterialTheme.colorScheme.primary
                                        full -> ext.muted.copy(alpha = 0.6f)
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                                )
                                if (s.category.isNotBlank()) {
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        s.category,
                                        fontSize = 10.sp,
                                        color = ext.muted.copy(alpha = 0.75f),
                                    )
                                }
                            }
                            if (s.description.isNotBlank()) {
                                Text(
                                    s.description,
                                    fontSize = 11.sp,
                                    color = if (full) ext.muted.copy(alpha = 0.55f) else ext.muted,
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
                                    when {
                                        on -> MaterialTheme.colorScheme.primary
                                        full -> ext.muted.copy(alpha = 0.1f)
                                        else -> ext.muted.copy(alpha = 0.2f)
                                    }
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

            if (conflicts.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                com.mindisle.app.ui.components.SkillConflictNotice(
                    conflicts = conflicts,
                    onKeepOnly = { _, dropId ->
                        // 走既有回调写库，不新增写入路径
                        onToggleSkill(dropId)
                    },
                )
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

/** 根据文件名生成来源标签，如「聊天记录.json · JSON」；粘贴内容时按内容推断 */
private fun buildSourceLabel(name: String?, raw: String): String {
    if (name.isNullOrBlank()) {
        return if (raw.trimStart().startsWith("{") || raw.trimStart().startsWith("[")) {
            "粘贴内容 · JSON"
        } else "粘贴内容 · 文本"
    }
    val clean = name.substringAfterLast('/').substringBefore('?')
    return "$clean · ${DisplayNames.formatOf(clean)}"
}

// ------------------------------------------------------------------ 导入文档到当前对话

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ImportToChatSheet(
    onDismiss: () -> Unit,
    onAppend: (String, String, (Boolean) -> Unit) -> Unit,
) {
    val ext = LocalExtendedColors.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var raw by remember { mutableStateOf("") }
    var fileName by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    // 长文档只用卡片预览，不让 BasicTextField 渲染几十万字符
    var previewOnly by remember { mutableStateOf(false) }
    val preview = remember(raw) { raw.take(300) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        working = true
        hint = null
        scope.launch {
            val parts = mutableListOf<Pair<String, String>>()
            var failed = 0
            var truncated = false
            uris.forEach { uri ->
                ChatImporter.readTextLimited(context, uri).onSuccess { loaded ->
                    if (loaded.text.isNotBlank()) {
                        // SAF 的 lastPathSegment 是 document id（如 document:1000289504），
                        // 必须查 DISPLAY_NAME 才能拿到用户看到的真实文件名
                        val name = DisplayNames.resolve(context, uri, "文档")
                        parts.add(name to loaded.text)
                        if (loaded.truncated) truncated = true
                    } else failed++
                }.onFailure { failed++ }
            }
            working = false
            if (parts.isEmpty()) {
                hint = "没有读取到有效内容（仅支持 UTF-8 文本）"
                return@launch
            }
            // 单文件时正文不加「【文件：xxx】」前缀——文件名已经作为消息来源标签显示，
            // 正文里再重复一遍既冗余又会被用户当成正文内容。多文件才用分隔符区分。
            raw = if (parts.size == 1) {
                parts.first().second
            } else {
                parts.joinToString("\n\n") { (name, text) -> "【文件：$name】\n$text" }
            }
            fileName = parts.first().first + if (parts.size > 1) " 等 ${parts.size} 份" else ""
            previewOnly = raw.length > 2000
            hint = buildString {
                if (truncated) append("部分文件过长已截取；")
                if (failed > 0) append("$failed 份读取失败；")
                if (isNotEmpty()) append("其余已载入")
            }.ifBlank { null }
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
                "内容会作为一条消息加入对话，AI 可直接读取；导入后只需在输入框补充追问",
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
                        .clickable(enabled = !working) {
                            picker.launch(
                                arrayOf("application/json", "text/plain", "text/markdown", "*/*")
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "选择文件（可多选）",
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

            if (raw.isNotEmpty() && previewOnly) {
                // 大文档卡片：只渲染前 300 字，避免 Compose 排版整篇内容
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ext.surfaceElevated)
                        .padding(12.dp)
                ) {
                    Text(
                        "内容已载入（${raw.length} 字符）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(7.dp))
                    Text(
                        preview + if (raw.length > 300) "…" else "",
                        fontSize = 11.5.sp,
                        color = ext.muted,
                        lineHeight = 17.sp,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "长文档已切换为预览模式；导入时会按模型上下文窗口自动截断",
                        fontSize = 10.5.sp,
                        color = ext.muted.copy(alpha = 0.75f),
                        lineHeight = 15.sp,
                    )
                }
            } else {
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
                        onValueChange = { v ->
                            val tooLong = v.length > ChatImporter.MAX_IMPORT_CHARS
                            val capped = if (tooLong) v.take(ChatImporter.MAX_IMPORT_CHARS) else v
                            val big = capped.length > 2000
                            raw = capped
                            previewOnly = big
                            hint = when {
                                tooLong && big -> "内容超过 50 万字符，已截断并切换为预览卡片"
                                tooLong -> "内容超过 50 万字符，已截断"
                                big -> "内容较长，已切换为预览卡片"
                                else -> null
                            }
                        },
                        textStyle = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 150.dp, max = 300.dp),
                    )
                }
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
                            .clickable { raw = ""; fileName = null; previewOnly = false; hint = null }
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
                        onAppend(raw, buildSourceLabel(fileName, raw)) { ok ->
                            working = false
                            if (!ok) hint = "导入失败，请检查内容格式或稍后重试"
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (working) "正在处理…" else "导入到对话",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (raw.isNotBlank()) MaterialTheme.colorScheme.onPrimary else ext.muted,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 导出

private fun exportMarkdown(    conv: ConversationEntity?,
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
                                    Text(
                                        "当前",
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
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

/** 标题菜单里的一行：图标 + 文字，可选危险色 */
@Composable
private fun TitleMenuItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val tint = if (danger) ext.danger else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 14.sp, color = tint)
    }
}
