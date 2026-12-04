package com.mindisle.app.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.ui.BackConsumed
import com.mindisle.app.ui.LocalBackConsumed
import com.mindisle.app.ui.components.SectionLabel
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.util.ChatImporter
import com.mindisle.app.vm.AppViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ImportScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onImported: (String) -> Unit,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var raw by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var fileName by remember { mutableStateOf<String?>(null) }
    var previewOnly by remember { mutableStateOf(false) }
    val preview = remember(raw) { raw.take(300) }

    // 提示弹窗打开时，返回键先关弹窗，不退页面
    val backConsumed = LocalBackConsumed.current
    val dialogOpen = msg != null
    BackHandler(enabled = dialogOpen) { msg = null }
    LaunchedEffect(dialogOpen) {
        backConsumed.value = BackConsumed("import", dialogOpen)
    }
    DisposableEffect(Unit) {
        onDispose {
            if (backConsumed.value.owner == "import") backConsumed.value = BackConsumed("", false)
        }
    }

    val context = LocalContext.current
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        reading = true
        msg = null
        notice = null
        scope.launch {
            val result = ChatImporter.readTextLimited(context, uri)
            reading = false
            result.onSuccess { loaded ->
                if (loaded.text.isBlank()) {
                    msg = "文件为空或无法读取"
                } else {
                    raw = loaded.text
                    fileName = uri.lastPathSegment?.substringAfterLast('/')
                    previewOnly = loaded.text.length > 2000
                    if (loaded.truncated) {
                        notice = "文件较大，已截取前 ${loaded.text.length} 字符载入"
                    }
                }
            }.onFailure {
                msg = "读取文件失败：${it.message}"
            }
        }
    }

    val provider = root.providers.firstOrNull { it.models.isNotEmpty() }
    val model = provider?.models?.firstOrNull { it.enabled } ?: provider?.models?.firstOrNull()

    fun doImport() {
        if (reading) return
        if (raw.isBlank()) { msg = "请先粘贴或选择文件内容"; return }
        if (provider == null || model == null) {
            msg = "请先在设置里配置至少一个模型，导入的对话需要一个默认模型"
            return
        }
        loading = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    ChatImporter.parse(
                        raw = raw,
                        roleId = "role_companion",
                        roleName = "心屿",
                        roleEmoji = "🌙",
                        providerId = provider.id,
                        modelId = model.id,
                        modelLabel = model.label,
                    )
                }
                if (result.conversations.isEmpty()) {
                    msg = result.summary
                    return@launch
                }
                vm.repo.importConversations(result.conversations, result.messages)
                vm.showToast(result.summary)
                onImported(result.conversations.first().id)
            } catch (e: Exception) {
                msg = "导入失败：${e.message ?: "未知错误"}"
            } finally {
                // 任何路径都复位 loading，避免按钮永久卡住
                loading = false
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        TopBar("导入历史聊天", onBack)

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(14.dp))

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.07f))
                    .padding(14.dp)
            ) {
                Text(
                    "支持三种格式",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(7.dp))
                listOf(
                    "ChatGPT 官方导出" to "设置 → 数据控制 → 导出数据，取 conversations.json",
                    "通用 JSON" to "{\"messages\":[{\"role\":\"user\",\"content\":\"...\"}]}",
                    "纯文本 / Markdown" to "每行以「我：」「AI：」开头即可",
                ).forEach { (t, d) ->
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Box(
                            Modifier
                                .padding(top = 6.dp)
                                .size(4.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f))
                        )
                        Spacer(Modifier.width(9.dp))
                        Column {
                            Text(t, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                            Text(d, fontSize = 11.sp, color = ext.muted, lineHeight = 15.sp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                        .clickable(enabled = !reading && !loading) {
                            filePicker.launch(arrayOf("application/json", "text/plain", "text/markdown", "*/*"))
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "选择文件",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Box(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ext.surfaceElevated)
                        .clickable { msg = "在下方输入框长按即可粘贴" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("或直接粘贴", fontSize = 13.sp, color = ext.muted)
                }
            }

            if (fileName != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "已载入：$fileName",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                )
            }

            Spacer(Modifier.height(16.dp))
            SectionLabel("内容")
            if (raw.isNotEmpty() && previewOnly) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.surfaceElevated)
                        .padding(14.dp)
                ) {
                    Text(
                        "内容已载入（${raw.length} 字符）",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        preview + if (raw.length > 300) "…" else "",
                        fontSize = 12.sp,
                        color = ext.muted,
                        lineHeight = 18.sp,
                        maxLines = 10,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ext.surfaceElevated)
                        .padding(14.dp)
                ) {
                    if (raw.isEmpty()) {
                        Text(
                            "把 conversations.json 的内容，或\n\n我：最近有点累\nAI：听起来是工作的事？\n\n粘贴到这里",
                            fontSize = 12.5.sp,
                            color = ext.muted.copy(alpha = 0.45f),
                            lineHeight = 20.sp,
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
                            notice = when {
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
                        modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 520.dp),
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (raw.isEmpty()) "" else "${raw.length} 字符",
                    fontSize = 10.5.sp,
                    color = ext.muted.copy(alpha = 0.7f),
                    modifier = Modifier.weight(1f),
                )
                if (raw.isNotEmpty()) {
                    Text(
                        "清空",
                        fontSize = 11.5.sp,
                        color = ext.muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { raw = ""; fileName = null; previewOnly = false; notice = null }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            notice?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, fontSize = 10.5.sp, color = ext.danger, lineHeight = 15.sp)
            }

            if (provider == null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "⚠️ 还没有可用模型，导入后的对话需要绑定模型才能继续聊。",
                    fontSize = 11.5.sp,
                    color = ext.danger,
                    lineHeight = 16.sp,
                )
            }

            Spacer(Modifier.height(20.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(
                        if (raw.isNotBlank() && !loading && !reading) MaterialTheme.colorScheme.primary
                        else ext.muted.copy(alpha = 0.18f)
                    )
                    .clickable(enabled = raw.isNotBlank() && !loading && !reading) { doImport() },
                contentAlignment = Alignment.Center,
            ) {
                if (reading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(9.dp))
                        Text("正在读取文件…", color = MaterialTheme.colorScheme.onPrimary, fontSize = 14.sp)
                    }
                } else if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(9.dp))
                        Text("正在解析…", color = MaterialTheme.colorScheme.onPrimary, fontSize = 14.sp)
                    }
                } else {
                    Text(
                        "开始导入",
                        color = if (raw.isNotBlank()) MaterialTheme.colorScheme.onPrimary else ext.muted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                "导入的对话会被标记为普通会话，可以继续接着聊。默认使用「心屿」角色，导入后可在对话设置里改。",
                fontSize = 10.5.sp,
                color = ext.muted.copy(alpha = 0.7f),
                lineHeight = 15.sp,
            )
            Spacer(Modifier.height(40.dp))
        }
    }

    msg?.let {
        AlertDialog(
            onDismissRequest = { msg = null },
            title = { Text("提示") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { msg = null }) { Text("知道了") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}
