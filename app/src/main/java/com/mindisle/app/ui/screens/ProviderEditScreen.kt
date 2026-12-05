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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.data.model.ModelConfig
import com.mindisle.app.data.model.Protocol
import com.mindisle.app.data.model.Provider
import com.mindisle.app.ui.components.HairlineDivider
import com.mindisle.app.ui.components.Pill
import com.mindisle.app.ui.components.SectionLabel
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.util.Tokens
import com.mindisle.app.vm.AppViewModel
import kotlinx.coroutines.launch

/** 模型参数默认值：上下文 1M / 最大输出 64K / 温度 0.8 */
private const val DEFAULT_CONTEXT_WINDOW = 1_000_000
private const val DEFAULT_MAX_OUTPUT = 65_536
private const val DEFAULT_TEMPERATURE = 0.8f

/** 检测结果的有效期：超过 1 小时就要重测 */
private const val ONE_HOUR_MS = 60L * 60L * 1000L

private data class ModelRow(
    val modelId: String,
    val displayName: String,
    var selected: Boolean,
    var contextWindow: Int,
    var maxOutput: Int,
    var temperature: Float,
    var supportsVision: Boolean,
    var exists: Boolean,
    /**
     * 检测结果。null 表示还没测过。
     * 值来自 ModelProbe.Probe：status + message。
     */
    var probeStatus: String? = null,
    var probeMessage: String = "",
) {
    /** 检测通过 */
    val probeOk: Boolean get() = probeStatus == "ok"
    /** 检测失败（不可用或配置错误） */
    val probeFailed: Boolean
        get() = probeStatus != null && probeStatus != "ok" && probeStatus != "testing"
}

@Composable
fun ProviderEditScreen(
    vm: AppViewModel,
    providerId: String?,
    onBack: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val existing = remember(providerId, root.providers) {
        root.providers.firstOrNull { it.id == providerId }
    }

    var name by remember(existing?.id) { mutableStateOf(existing?.name ?: "") }
    var protocol by remember(existing?.id) { mutableStateOf(existing?.protocol ?: Protocol.OPENAI) }
    var baseUrl by remember(existing?.id) { mutableStateOf(existing?.baseUrl ?: "") }
    var apiKey by remember(existing?.id) {
        mutableStateOf(existing?.let { vm.decryptKey(it.apiKeyEnc) } ?: "")
    }
    var showKey by remember { mutableStateOf(false) }
    var rows = remember(existing?.id) {
        mutableStateListOf<ModelRow>().apply {
            existing?.models?.forEach {
                add(
                    ModelRow(
                        modelId = it.modelId,
                        displayName = it.displayName,
                        selected = it.enabled,
                        contextWindow = it.contextWindow,
                        maxOutput = it.maxOutputTokens,
                        temperature = it.temperature,
                        supportsVision = it.supportsVision,
                        exists = true,
                    )
                )
            }
        }
    }

    var loading by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var pickerList by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var pickerChecked = remember { mutableStateListOf<String>() }
    var pickerQuery by remember { mutableStateOf("") }
    var dialogMsg by remember { mutableStateOf<String?>(null) }
    var editRowIndex by remember { mutableStateOf<Int?>(null) }
    /** 是否正在批量检测 */
    var testing by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    /**
     * 检测当前启用的模型。
     *
     * @param onlyIds 只测这些 modelId；null 表示测全部已启用的
     */
    fun runTest(onlyIds: List<String>? = null, onDone: (() -> Unit)? = null) {
        if (baseUrl.isBlank()) { dialogMsg = "请先填写 Base URL"; return }
        if (apiKey.isBlank()) { dialogMsg = "请先填写 API Key"; return }
        val targets = rows.filter { it.selected && (onlyIds == null || it.modelId in onlyIds) }
        if (targets.isEmpty()) { dialogMsg = "没有可检测的模型，请先勾选"; return }

        testing = true
        // 先全部置为「检测中」
        targets.forEach { t ->
            val i = rows.indexOfFirst { it.modelId == t.modelId }
            if (i >= 0) rows[i] = rows[i].copy(probeStatus = "testing", probeMessage = "")
        }

        scope.launch {
            vm.probeDraftModels(
                protocol = protocol,
                baseUrl = baseUrl.trim(),
                apiKey = apiKey.trim(),
                modelIds = targets.map { it.modelId },
            ) { mid, probe ->
                val i = rows.indexOfFirst { it.modelId == mid }
                if (i >= 0) {
                    rows[i] = rows[i].copy(
                        probeStatus = probe.status,
                        probeMessage = probe.message,
                    )
                }
            }
            testing = false
            onDone?.invoke()
        }
    }

    /** 真正执行保存（检测通过或无需检测时调用） */
    fun doSave() {
        val finalName = name.ifBlank {
            runCatching { java.net.URI(baseUrl.trim()).host ?: "我的模型" }
                .getOrDefault("我的模型") ?: "我的模型"
        }
        val models = rows.map { r ->
            ModelConfig(
                id = existing?.models?.firstOrNull { it.modelId == r.modelId }?.id
                    ?: java.util.UUID.randomUUID().toString(),
                modelId = r.modelId,
                displayName = r.displayName,
                contextWindow = r.contextWindow,
                maxOutputTokens = r.maxOutput,
                temperature = r.temperature,
                enabled = r.selected,
                supportsVision = r.supportsVision,
            )
        }
        val pid = existing?.id ?: java.util.UUID.randomUUID().toString()
        vm.saveProvider(
            Provider(
                id = pid,
                name = finalName,
                protocol = protocol,
                baseUrl = baseUrl.trim(),
                apiKeyEnc = vm.encryptKey(apiKey.trim()),
                models = models,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                lastFetchedAt = System.currentTimeMillis(),
            )
        )
        // 检测结果只用于本页展示，不写任何持久化状态——
        // 自动把模型标红会在中转偶发 502 时误伤，比不标更烦人。
        vm.showToast("已保存")
        onBack()
    }

    fun doFetch() {
        if (baseUrl.isBlank()) { dialogMsg = "请先填写 Base URL"; return }
        if (apiKey.isBlank()) { dialogMsg = "请先填写 API Key"; return }
        loading = true
        vm.fetchModels(protocol, baseUrl.trim(), apiKey.trim()) { res ->
            loading = false
            res.onSuccess { list ->
                pickerList = list.map { raw ->
                    val parts = raw.split("|", limit = 2)
                    parts[0] to (parts.getOrNull(1) ?: parts[0])
                }.sortedBy { it.first }
                pickerChecked.clear()
                rows.filter { it.exists && it.selected }.forEach { r ->
                    if (pickerList.any { it.first == r.modelId }) pickerChecked.add(r.modelId)
                }
                showPicker = true
            }.onFailure { e ->
                dialogMsg = e.message ?: "获取失败"
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        TopBar(
            if (existing == null) "添加服务商" else "编辑服务商",
            onBack,
            trailing = {
                Text(
                    "保存",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            if (baseUrl.isBlank()) { dialogMsg = "Base URL 不能为空"; return@clickable }
                            if (apiKey.isBlank()) { dialogMsg = "API Key 不能为空"; return@clickable }

                            // 保存前把还没测过的模型先测一遍，避免把「刚填的、
                            // 根本没通」的模型直接存进去。已经测过的不重复测。
                            val enabled = rows.filter { it.selected }
                            if (enabled.isEmpty()) {
                                dialogMsg = "请至少启用一个模型"; return@clickable
                            }
                            val untested = enabled.filter { it.probeStatus == null }
                            if (untested.isNotEmpty()) {
                                dialogMsg = null
                                // 测完自动继续保存
                                runTest(onlyIds = untested.map { it.modelId }) {
                                    doSave()
                                }
                                return@clickable
                            }
                            doSave()
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            },
        )

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(14.dp))

            // 协议
            SectionLabel("协议类型")
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    ProtocolChip(
                        title = "OpenAI 兼容",
                        subtitle = "中转站 / 官方 / 大多数聚合平台",
                        selected = protocol == Protocol.OPENAI,
                        modifier = Modifier.weight(1f),
                    ) { protocol = Protocol.OPENAI }
                    ProtocolChip(
                        title = "Anthropic",
                        subtitle = "Claude 原生 /v1/messages",
                        selected = protocol == Protocol.ANTHROPIC,
                        modifier = Modifier.weight(1f),
                    ) { protocol = Protocol.ANTHROPIC }
                }
                ProtocolChip(
                    title = "OpenAI Responses（grok 等）",
                    subtitle = "OpenAI 原生 /v1/responses",
                    selected = protocol == Protocol.RESPONSES,
                    modifier = Modifier.fillMaxWidth(),
                ) { protocol = Protocol.RESPONSES }
            }

            Spacer(Modifier.height(16.dp))
            SectionLabel("基本信息")
            FieldCard {
                Field(
                    label = "名称",
                    value = name,
                    onChange = { name = it },
                    placeholder = "例如 我的中转站",
                )
                HairlineDivider()
                Field(
                    label = "Base URL",
                    value = baseUrl,
                    onChange = { baseUrl = it },
                    placeholder = if (protocol == Protocol.ANTHROPIC) "https://api.anthropic.com"
                    else "https://api.openai.com",
                    hint = "只填到域名或 /v1 之前都可以，会自动补全路径",
                    keyboardType = KeyboardType.Uri,
                )
                HairlineDivider()
                Field(
                    label = "API Key",
                    value = apiKey,
                    onChange = { apiKey = it },
                    placeholder = "sk-...",
                    secret = !showKey,
                    trailing = {
                        Icon(
                            if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            if (showKey) "隐藏" else "显示",
                            tint = ext.muted,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { showKey = !showKey }
                                .padding(6.dp)
                                .size(17.dp),
                        )
                    },
                )
            }

            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("模型列表", Modifier.weight(1f))
                if (rows.isNotEmpty()) {
                    Text(
                        "${rows.count { it.selected }} / ${rows.size} 已启用",
                        fontSize = 11.sp,
                        color = ext.muted,
                    )
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                    .clickable(enabled = !loading) { doFetch() }
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(9.dp))
                        Text("正在拉取…", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                    } else {
                        Icon(
                            if (rows.isEmpty()) Icons.Rounded.Search else Icons.Rounded.Refresh,
                            null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (rows.isEmpty()) "从服务商拉取模型列表" else "重新拉取模型列表",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            if (rows.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                // 手动检测：不重新拉列表，只测当前已启用的模型连通性
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(ext.surfaceElevated)
                        .clickable(enabled = !testing && !loading) { runTest() }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (testing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.9.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "正在检测…",
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                Icons.Rounded.NetworkCheck, null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                "测试模型可用性",
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            if (rows.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                rows.forEachIndexed { idx, r ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(ext.surfaceElevated)
                            .clickable { editRowIndex = idx }
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(19.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (r.selected) MaterialTheme.colorScheme.primary
                                    else ext.muted.copy(alpha = 0.18f)
                                )
                                .clickable {
                                    rows[idx] = r.copy(selected = !r.selected)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (r.selected) {
                                Icon(
                                    Icons.Rounded.Check, null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                r.displayName.ifBlank { r.modelId },
                                fontSize = 13.sp,
                                color = if (r.selected) MaterialTheme.colorScheme.onSurface else ext.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (r.displayName.isNotBlank() && r.displayName != r.modelId) {
                                Text(
                                    r.modelId,
                                    fontSize = 10.5.sp,
                                    color = ext.muted.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        // 检测状态标记
                        when {
                            r.probeStatus == "testing" -> CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.8.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            r.probeOk -> Icon(
                                Icons.Rounded.CheckCircle, "可用",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(15.dp),
                            )
                            r.probeFailed -> Icon(
                                Icons.Rounded.Error, "不可用",
                                tint = ext.danger,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                Tokens.windowLabel(r.contextWindow),
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                                fontWeight = FontWeight.Medium,
                            )
                            if (r.probeFailed) {
                                Text(
                                    r.probeMessage.ifBlank { "不可用" },
                                    fontSize = 9.sp,
                                    color = ext.danger.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 110.dp),
                                )
                            } else {
                                Text(
                                    "T ${String.format("%.1f", r.temperature)}",
                                    fontSize = 9.5.sp,
                                    color = ext.muted.copy(alpha = 0.7f),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "点任意模型可单独设置上下文窗口与采样参数",
                    fontSize = 11.sp,
                    color = ext.muted.copy(alpha = 0.75f),
                )
            } else {
                Spacer(Modifier.height(10.dp))
                Text(
                    "也可以手动添加模型（不拉取列表）",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            rows.add(
                                ModelRow(
                                    modelId = "",
                                    displayName = "",
                                    selected = true,
                                    contextWindow = DEFAULT_CONTEXT_WINDOW,
                                    maxOutput = DEFAULT_MAX_OUTPUT,
                                    temperature = DEFAULT_TEMPERATURE,
                                    supportsVision = false,
                                    exists = false,
                                )
                            )
                            editRowIndex = rows.lastIndex
                        }
                        .padding(vertical = 6.dp),
                )
            }

            Spacer(Modifier.height(40.dp))
        }
    }

    // -------------------------------------------------------- 模型多选面板
    if (showPicker) {
        ModelPickerSheet(
            list = pickerList,
            checked = pickerChecked,
            query = pickerQuery,
            onQueryChange = { pickerQuery = it },
            onToggle = { id ->
                if (id in pickerChecked) pickerChecked.remove(id) else pickerChecked.add(id)
            },
            onSelectAll = { ids ->
                pickerChecked.clear()
                pickerChecked.addAll(ids)
            },
            onClear = { pickerChecked.clear() },
            onConfirm = {
                val selectedPairs = pickerList.filter { it.first in pickerChecked }
                val existingMap = rows.associateBy { it.modelId }
                rows.clear()
                selectedPairs.forEach { (id, disp) ->
                    val prev = existingMap[id]
                    rows.add(
                        ModelRow(
                            modelId = id,
                            displayName = if (prev != null) prev.displayName else if (disp != id) disp else "",
                            selected = true,
                            contextWindow = prev?.contextWindow ?: guessWindow(id),
                            maxOutput = prev?.maxOutput ?: DEFAULT_MAX_OUTPUT,
                            temperature = prev?.temperature ?: DEFAULT_TEMPERATURE,
                            supportsVision = prev?.supportsVision ?: false,
                            exists = prev != null,
                        )
                    )
                }
                showPicker = false
                // 选完模型自动检测一遍，用户立刻能看到哪些能用
                if (rows.isNotEmpty()) {
                    runTest()
                }
            },
            onDismiss = { showPicker = false },
        )
    }

    // -------------------------------------------------------- 单模型参数
    editRowIndex?.let { idx ->
        val r = rows.getOrNull(idx)
        if (r != null) {
            ModelDetailSheet(
                row = r,
                onDismiss = { editRowIndex = null },
                onSave = { updated ->
                    rows[idx] = updated
                    editRowIndex = null
                },
                onRemove = {
                    rows.removeAt(idx)
                    editRowIndex = null
                },
            )
        }
    }

    dialogMsg?.let { msg ->
        AlertDialog(
            onDismissRequest = { dialogMsg = null },
            title = { Text("提示") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { dialogMsg = null }) { Text("知道了") } },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }
}

@Composable
private fun ProtocolChip(
    title: String,
    subtitle: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else ext.surfaceElevated
            )
            .border(
                if (selected) 1.5.dp else 1.dp,
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else ext.hairline,
                RoundedCornerShape(12.dp)
            )
            .clickable { onClick() }
            .padding(12.dp)
    ) {
        Text(
            title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(2.dp))
        Text(subtitle, fontSize = 10.5.sp, color = ext.muted, lineHeight = 14.sp)
    }
}

@Composable
private fun FieldCard(content: @Composable () -> Unit) {
    val ext = LocalExtendedColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(ext.surfaceElevated)
    ) { content() }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    hint: String? = null,
    secret: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    trailing: @Composable (() -> Unit)? = null,
) {
    val ext = LocalExtendedColors.current
    Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 11.sp, color = ext.muted, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            trailing?.invoke()
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth()) {
            if (value.isEmpty()) {
                Text(placeholder, fontSize = 14.sp, color = ext.muted.copy(alpha = 0.5f))
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (secret) KeyboardType.Password else keyboardType,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (hint != null) {
            Spacer(Modifier.height(3.dp))
            Text(hint, fontSize = 10.5.sp, color = ext.muted.copy(alpha = 0.7f), lineHeight = 14.sp)
        }
    }
}

// ------------------------------------------------------------------ 模型多选

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ModelPickerSheet(
    list: List<Pair<String, String>>,
    checked: List<String>,
    query: String,
    onQueryChange: (String) -> Unit,
    onToggle: (String) -> Unit,
    onSelectAll: (List<String>) -> Unit,
    onClear: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val filtered = remember(list, query) {
        if (query.isBlank()) list
        else list.filter { it.first.contains(query, true) || it.second.contains(query, true) }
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
                .padding(horizontal = 18.dp)
                .padding(bottom = 20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "选择模型",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        "共 ${list.size} 个 · 已选 ${checked.size}",
                        fontSize = 11.5.sp,
                        color = ext.muted,
                    )
                }
                Text(
                    "全选",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .clickable { onSelectAll(filtered.map { it.first }) }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                )
                Text(
                    "清空",
                    fontSize = 12.sp,
                    color = ext.muted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .clickable { onClear() }
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                )
            }

            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(ext.surfaceElevated)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, tint = ext.muted, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("筛选模型", fontSize = 13.sp, color = ext.muted.copy(alpha = 0.6f))
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            androidx.compose.foundation.lazy.LazyColumn(
                Modifier.heightIn(max = 400.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(filtered.size) { i ->
                    val (id, disp) = filtered[i]
                    val on = id in checked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent)
                            .clickable { onToggle(id) }
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(18.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    if (on) MaterialTheme.colorScheme.primary else ext.muted.copy(alpha = 0.18f)
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (on) {
                                Icon(
                                    Icons.Rounded.Check, null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                id,
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (disp != id) {
                                Text(
                                    disp,
                                    fontSize = 10.5.sp,
                                    color = ext.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            Tokens.windowLabel(guessWindow(id)),
                            fontSize = 10.sp,
                            color = ext.muted.copy(alpha = 0.7f),
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primary)
                    .clickable { onConfirm() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (checked.isEmpty()) "确定" else "确定选择 ${checked.size} 个",
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                )
            }
        }
    }
}

// ------------------------------------------------------------------ 单模型参数

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ModelDetailSheet(
    row: ModelRow,
    onDismiss: () -> Unit,
    onSave: (ModelRow) -> Unit,
    onRemove: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var modelId by remember { mutableStateOf(row.modelId) }
    var displayName by remember { mutableStateOf(row.displayName) }
    var contextWindow by remember { mutableStateOf(row.contextWindow) }
    var maxOutput by remember { mutableStateOf(row.maxOutput) }
    var temperature by remember { mutableStateOf(row.temperature) }
    var enabled by remember { mutableStateOf(row.selected) }
    var supportsVision by remember { mutableStateOf(row.supportsVision) }
    var ctxText by remember { mutableStateOf(row.contextWindow.toString()) }
    var outText by remember { mutableStateOf(row.maxOutput.toString()) }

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
                .padding(bottom = 26.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text("模型参数", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(14.dp))

            FieldCard {
                Field(
                    label = "模型 ID",
                    value = modelId,
                    onChange = { modelId = it },
                    placeholder = "gpt-4o / claude-sonnet-4-20250514",
                    hint = "发给服务端的真实模型名",
                )
                HairlineDivider()
                Field(
                    label = "显示名称（可选）",
                    value = displayName,
                    onChange = { displayName = it },
                    placeholder = "留空则显示模型 ID",
                )
            }

            Spacer(Modifier.height(16.dp))
            Text("上下文窗口", fontSize = 11.sp, color = ext.muted, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf(
                    32_000 to "32K",
                    128_000 to "128K",
                    200_000 to "200K",
                    1_000_000 to "1M",
                ).forEach { (v, label) ->
                    val on = contextWindow == v
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                else ext.surfaceElevated
                            )
                            .clickable {
                                contextWindow = v
                                ctxText = v.toString()
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            label,
                            fontSize = 12.sp,
                            color = if (on) MaterialTheme.colorScheme.primary else ext.muted,
                            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            FieldCard {
                Field(
                    label = "自定义 token 数",
                    value = ctxText,
                    onChange = {
                        ctxText = it.filter { c -> c.isDigit() }
                        ctxText.toIntOrNull()?.let { v -> contextWindow = v.coerceAtLeast(1000) }
                    },
                    placeholder = "1000000",
                    keyboardType = KeyboardType.Number,
                )
                HairlineDivider()
                Field(
                    label = "最大输出 tokens",
                    value = outText,
                    onChange = {
                        outText = it.filter { c -> c.isDigit() }
                        outText.toIntOrNull()?.let { v -> maxOutput = v.coerceAtLeast(64) }
                    },
                    placeholder = "65536",
                    keyboardType = KeyboardType.Number,
                )
            }

            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("温度", fontSize = 11.sp, color = ext.muted, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                Text(
                    String.format("%.2f", temperature),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(8.dp))
            // 温度预设：点击一键填入
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf(
                    0.3f to "严谨代码",
                    0.7f to "日常聊天",
                    0.8f to "默认",
                    1.1f to "角色扮演",
                    1.3f to "创意写作",
                ).forEach { (v, label) ->
                    val on = kotlin.math.abs(temperature - v) < 0.01f
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                else ext.surfaceElevated
                            )
                            .clickable { temperature = v }
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                    ) {
                        Text(
                            label,
                            fontSize = 11.sp,
                            color = if (on) MaterialTheme.colorScheme.primary else ext.muted,
                            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Slider(
                value = temperature,
                onValueChange = { temperature = it },
                valueRange = 0f..2f,
                steps = 39,
            )
            Text(
                when {
                    temperature < 0.4f -> "更稳定、更聚焦，适合事实与代码"
                    temperature < 1.0f -> "平衡，日常聊天推荐"
                    temperature < 1.5f -> "更发散，适合创意写作"
                    else -> "很随机，可能不连贯"
                },
                fontSize = 10.5.sp,
                color = ext.muted.copy(alpha = 0.8f),
            )

            Spacer(Modifier.height(14.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(ext.surfaceElevated)
                    .clickable { enabled = !enabled }
                    .padding(horizontal = 13.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("在列表中启用", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .size(19.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (enabled) MaterialTheme.colorScheme.primary else ext.muted.copy(alpha = 0.2f)
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (enabled) {
                        Icon(
                            Icons.Rounded.Check, null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }

            // 多模态开关：勾选后聊天里才允许给该模型附加图片
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(ext.surfaceElevated)
                    .clickable { supportsVision = !supportsVision }
                    .padding(horizontal = 13.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("支持图片输入（多模态）", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .size(19.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(
                            if (supportsVision) MaterialTheme.colorScheme.primary else ext.muted.copy(alpha = 0.2f)
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (supportsVision) {
                        Icon(
                            Icons.Rounded.Check, null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "开启后聊天输入框才允许给该模型附加图片；图片会压缩后以 Base64 内联在请求里，不上传服务器",
                fontSize = 10.5.sp,
                color = ext.muted.copy(alpha = 0.75f),
                lineHeight = 14.sp,
            )

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(ext.danger.copy(alpha = 0.1f))
                        .clickable { onRemove() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("移除", color = ext.danger, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                }
                Box(
                    Modifier
                        .weight(2f)
                        .height(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable {
                            if (modelId.isBlank()) return@clickable
                            onSave(
                                row.copy(
                                    modelId = modelId.trim(),
                                    displayName = displayName.trim(),
                                    contextWindow = contextWindow,
                                    maxOutput = maxOutput,
                                    temperature = temperature,
                                    selected = enabled,
                                    supportsVision = supportsVision,
                                    exists = true,
                                )
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "保存",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/**
 * 新模型的默认上下文窗口统一为 1M。
 * 早期版本按模型名猜 128K/200K，但中转站实际窗口各不相同，
 * 用户普遍希望先按最大窗口配置，再按需调小，因此不再猜测。
 */
@Suppress("UNUSED_PARAMETER")
private fun guessWindow(modelId: String): Int = DEFAULT_CONTEXT_WINDOW
