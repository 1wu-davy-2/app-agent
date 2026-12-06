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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.BuildConfig
import com.mindisle.app.ui.components.HairlineDivider
import com.mindisle.app.ui.components.SectionLabel
import com.mindisle.app.ui.components.SettingRow
import com.mindisle.app.ui.components.SurfaceCard
import com.mindisle.app.ui.theme.Accent
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel

/**
 * 是否在设置页展示「备份」整个区块（主开关 + 状态点 + 操作项）。
 *
 * 备份已调通并在后台自动运行（启动 + 回前台扫描同步），
 * 用户要求整块隐藏，界面更干净。
 *
 * 代价是看不到备份状态了——以后要排查备份问题，
 * 把这里改成 true 就能恢复完整 UI。
 */
private const val SHOW_BACKUP_UI = false

@Composable
fun SettingsScreen(
    vm: AppViewModel,
    onBack: (() -> Unit)? = null,
    onOpenProviders: () -> Unit,
    onOpenRoles: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenReminder: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val root by vm.root.collectAsStateWithLifecycle()
    val checkingUpdate by vm.checkingUpdate.collectAsStateWithLifecycle()
    val memories by vm.memories.collectAsStateWithLifecycle()
    val s = root.settings
    var showVoicePicker by remember { mutableStateOf(false) }
    val previewingVoiceId by vm.previewingVoiceId.collectAsStateWithLifecycle()

    if (showVoicePicker) {
        com.mindisle.app.ui.components.VoicePickerSheet(
            selectedId = s.voiceId,
            previewingId = previewingVoiceId,
            onSelect = { v ->
                vm.updateSettings { it.copy(voiceId = v.id) }
                showVoicePicker = false
                vm.previewVoice(v.id)
            },
            onPreview = { v -> vm.previewVoice(v.id) },
            onDismiss = {
                vm.stopSpeaking()
                showVoicePicker = false
            },
        )
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("设置", onBack, large = onBack == null)

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 40.dp),
        ) {
            item {
                SectionLabel("模型")
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column {
                        SettingRow(
                            title = "服务商与模型",
                            subtitle = buildString {
                                val p = root.providers.size
                                val m = root.providers.sumOf { it.models.size }
                                append(if (p == 0) "未配置，点此添加" else "$p 个服务商 · $m 个模型")
                            },
                            icon = Icons.Rounded.SmartToy,
                            onClick = onOpenProviders,
                            trailing = { Chevron() },
                        )
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "上下文用量提示",
                            subtitle = "在输入框上方显示当前 token 估算",
                            icon = Icons.Rounded.AutoAwesome,
                            trailing = {
                                Switch(
                                    checked = s.showTokenMeter,
                                    onCheckedChange = { v -> vm.updateSettings { it.copy(showTokenMeter = v) } },
                                    colors = switchColors(),
                                )
                            },
                        )
                    }
                }
            }

            item {
                SectionLabel("对话")
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column {
                        SettingRow(
                            title = "角色",
                            subtitle = "${root.roles.size} 个角色，可自定义提示词与开场白",
                            icon = Icons.Rounded.Person,
                            onClick = onOpenRoles,
                            trailing = { Chevron() },
                        )
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "技能",
                            subtitle = "${root.skills.count { it.enabled }} 个已启用 · ${root.skills.size} 个总计",
                            icon = Icons.Rounded.AutoAwesome,
                            onClick = onOpenSkills,
                            trailing = { Chevron() },
                        )
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "导入历史聊天",
                            subtitle = "ChatGPT 导出文件 / JSON / Markdown",
                            icon = Icons.Rounded.Download,
                            onClick = onOpenImport,
                            trailing = { Chevron() },
                        )
                        HairlineDivider(indent = 61)
                        // 记忆开关放这里而不是「关于」：它是对话能力的开关，
                        // 用户找它的时候心理上就在「角色 / 技能」这一类
                        SettingRow(
                            title = "记住关于我的事",
                            subtitle = if (s.memoryEnabled) {
                                val on = memories.count { it.enabled }
                                "已记 $on 条 · AI 会在合适时机自动记下，可随时查看修改"
                            } else {
                                "已关闭，AI 不会记住任何新东西，也不会用到已有记忆"
                            },
                            icon = Icons.Rounded.Psychology,
                            trailing = {
                                Switch(
                                    checked = s.memoryEnabled,
                                    onCheckedChange = { v ->
                                        vm.updateSettings { it.copy(memoryEnabled = v) }
                                    },
                                    colors = switchColors(),
                                )
                            },
                        )
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "查看记忆",
                            subtitle = if (memories.isEmpty()) "还没有记忆"
                            else "${memories.size} 条记录，可编辑或删除",
                            icon = Icons.AutoMirrored.Rounded.MenuBook,
                            onClick = onOpenMemory,
                            trailing = { Chevron() },
                        )
                    }
                }
            }

            item {
                SectionLabel("外观")
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column {
                        SettingRow(
                            title = "主题",
                            subtitle = when (s.themeMode) {
                                "light" -> "浅色"
                                "dark" -> "深色"
                                else -> "跟随系统"
                            },
                            icon = Icons.Rounded.DarkMode,
                        )
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("system" to "跟随", "light" to "浅色", "dark" to "深色").forEach { (k, label) ->
                                val on = s.themeMode == k
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                            else ext.surfaceElevated
                                        )
                                        .clickable { vm.updateSettings { it.copy(themeMode = k) } },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        label,
                                        fontSize = 12.5.sp,
                                        color = if (on) MaterialTheme.colorScheme.primary else ext.muted,
                                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "强调色",
                            icon = Icons.Rounded.ColorLens,
                        )
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Accent.entries.forEach { a ->
                                val on = s.accent == a.key
                                val pal = com.mindisle.app.ui.theme.accentPalette(a, false)
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(
                                        Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(pal.primary)
                                            .then(
                                                if (on) Modifier.border(
                                                    2.5.dp,
                                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                                                    CircleShape
                                                ) else Modifier
                                            )
                                            .clickable { vm.updateSettings { it.copy(accent = a.key) } },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (on) Text("✓", fontSize = 15.sp, color = pal.onPrimary)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(a.label, fontSize = 10.sp, color = ext.muted)
                                }
                            }
                        }
                    }
                }
            }

            item {
                SectionLabel("语音朗读")
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column {
                        SettingRow(
                            title = "音色",
                            subtitle = buildString {
                                val v = com.mindisle.app.audio.Voices.byId(s.voiceId)
                                append("${v.label} · ${v.style}")
                            },
                            icon = Icons.Rounded.RecordVoiceOver,
                            onClick = { showVoicePicker = true },
                            trailing = { Chevron() },
                        )
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "语速",
                            subtitle = when {
                                s.voiceSpeed < 0.95f -> "偏慢 · ${(s.voiceSpeed * 100).toInt()}%"
                                s.voiceSpeed > 1.05f -> "偏快 · ${(s.voiceSpeed * 100).toInt()}%"
                                else -> "正常 · 100%"
                            },
                        )
                        androidx.compose.material3.Slider(
                            value = s.voiceSpeed,
                            onValueChange = { v -> vm.updateSettings { it.copy(voiceSpeed = v) } },
                            valueRange = 0.7f..1.5f,
                            steps = 7,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                        )
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("0.7×", fontSize = 10.sp, color = ext.muted)
                            Text("1.0×", fontSize = 10.sp, color = ext.muted)
                            Text("1.5×", fontSize = 10.sp, color = ext.muted)
                        }
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "自动朗读回复",
                            subtitle = "AI 回复完成后自动播放语音",
                            trailing = {
                                Switch(
                                    checked = s.autoSpeak,
                                    onCheckedChange = { v -> vm.updateSettings { it.copy(autoSpeak = v) } },
                                    colors = switchColors(),
                                )
                            },
                        )
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "自动朗读字数上限",
                            subtitle = "超过 ${s.autoSpeakMaxChars} 字不自动播，可手动点喇叭",
                        )
                        androidx.compose.material3.Slider(
                            value = s.autoSpeakMaxChars.toFloat(),
                            onValueChange = { v ->
                                vm.updateSettings { it.copy(autoSpeakMaxChars = (v / 100).toInt() * 100) }
                            },
                            valueRange = 200f..1500f,
                            steps = 12,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }

            item {
                SectionLabel("每日提醒")
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    SettingRow(
                        title = "提醒时间",
                        subtitle = reminderSummary(s),
                        icon = Icons.Rounded.NotificationsNone,
                        onClick = onOpenReminder,
                        trailing = { Chevron() },
                    )
                }
            }

            item {
                SectionLabel("行为")
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column {
                        SettingRow(
                            title = "流式输出",
                            subtitle = "逐字显示回复，关闭则一次性返回",
                            trailing = {
                                Switch(
                                    checked = s.streaming,
                                    onCheckedChange = { v -> vm.updateSettings { it.copy(streaming = v) } },
                                    colors = switchColors(),
                                )
                            },
                        )
                        HairlineDivider(indent = 16)
                        SettingRow(
                            title = "触感反馈",
                            subtitle = "操作时的轻微震动",
                            trailing = {
                                Switch(
                                    checked = s.haptics,
                                    onCheckedChange = { v -> vm.updateSettings { it.copy(haptics = v) } },
                                    colors = switchColors(),
                                )
                            },
                        )
                        HairlineDivider(indent = 16)
                        SettingRow(
                            title = "历史上下文占比",
                            subtitle = "占模型窗口的 ${(s.historyBudgetRatio * 100).toInt()}%，超出自动裁剪最早消息",
                        )
                        androidx.compose.material3.Slider(
                            value = s.historyBudgetRatio,
                            onValueChange = { v -> vm.updateSettings { it.copy(historyBudgetRatio = v) } },
                            valueRange = 0.2f..0.85f,
                            steps = 12,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }

            // 备份：整块隐藏（用户要求）。
            // 备份功能本身仍在后台自动运行，只是不再在设置页展示。
            if (SHOW_BACKUP_UI) {
                item {
                    SectionLabel("备份")
                    BackupCard(vm = vm)
                }
            }

            item {
                SectionLabel("关于")
                SurfaceCard(Modifier.padding(horizontal = 16.dp)) {
                    Column {
                        SettingRow(
                            title = "支持开发者",
                            subtitle = if (s.rewardShownToday) "今天已提示过，明天再说"
                            else "首次使用会提示一次，之后每天最多一次",
                            icon = Icons.Rounded.Favorite,
                            trailing = {
                                Switch(
                                    checked = s.rewardEnabled,
                                    onCheckedChange = { v ->
                                        vm.updateSettings { it.copy(rewardEnabled = v) }
                                    },
                                    colors = switchColors(),
                                )
                            },
                        )
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "检查更新",
                            subtitle = if (checkingUpdate) "正在检查…"
                            else "心屿 ${BuildConfig.VERSION_NAME}" +
                                if (BuildConfig.BUILD_NUMBER > 0) " · build ${BuildConfig.BUILD_NUMBER}" else "",
                            icon = Icons.Rounded.SystemUpdate,
                            onClick = { vm.checkUpdate(silent = false) },
                        )
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "重看新手引导",
                            subtitle = "再走一遍配置模型、角色、对话、生图",
                            icon = Icons.Rounded.HelpOutline,
                            onClick = { vm.replayOnboarding() },
                        )
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "版本",
                            subtitle = "心屿 ${BuildConfig.VERSION_NAME}（debug）",
                            icon = Icons.Rounded.Info,
                        )
                        HairlineDivider(indent = 61)
                        SettingRow(
                            title = "数据存储",
                            subtitle = "所有对话仅保存在本机，API Key 由系统 Keystore 加密",
                            icon = Icons.Rounded.Info,
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
                Text(
                    "自用版本 · 不上传任何数据",
                    fontSize = 11.sp,
                    color = ext.muted.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                )
                Spacer(Modifier.height(30.dp))
            }
        }
    }
}

/** 设置页「提醒时间」那一行的副标题 */
private fun reminderSummary(s: com.mindisle.app.data.model.AppSettings): String {
    if (!s.reminderEnabled) return "已关闭"
    if (s.reminderQuieted) return "已自动降频，只留晚上一条"
    val parts = buildList {
        if (s.reminderMorningEnabled) add("早 ${formatMinute(s.reminderMorningMinute)}")
        if (s.reminderNoonEnabled) add("中 ${formatMinute(s.reminderNoonMinute)}")
        if (s.reminderEveningEnabled) add("晚 ${formatMinute(s.reminderEveningMinute)}")
    }
    return if (parts.isEmpty()) "三个时段都关着" else parts.joinToString(" · ")
}

@Composable
fun TopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
    large: Boolean = false,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(
                start = if (onBack == null) 22.dp else 6.dp,
                end = 12.dp,
                top = if (large) 14.dp else 8.dp,
                bottom = 8.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack, "返回",
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onBack() }
                    .padding(10.dp)
                    .size(21.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            title,
            style = if (large) MaterialTheme.typography.displaySmall
            else MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
    if (!large) HairlineDivider()
}

@Composable
fun Chevron() {
    Icon(
        Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
        tint = LocalExtendedColors.current.muted.copy(alpha = 0.6f),
        modifier = Modifier.size(18.dp),
    )
}

@Composable
fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    uncheckedThumbColor = LocalExtendedColors.current.muted,
    uncheckedTrackColor = LocalExtendedColors.current.muted.copy(alpha = 0.2f),
    uncheckedBorderColor = Color.Transparent,
)
