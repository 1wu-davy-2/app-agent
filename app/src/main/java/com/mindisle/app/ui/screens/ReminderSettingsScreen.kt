package com.mindisle.app.ui.screens

import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindisle.app.data.model.AppSettings
import com.mindisle.app.reminder.ReminderPermissions
import com.mindisle.app.reminder.ReminderSlot
import com.mindisle.app.ui.components.HairlineDivider
import com.mindisle.app.ui.components.SectionLabel
import com.mindisle.app.ui.components.SettingRow
import com.mindisle.app.ui.components.SurfaceCard
import com.mindisle.app.ui.theme.LocalExtendedColors
import com.mindisle.app.vm.AppViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 每日提醒设置页。
 *
 * 设计原则是「用户必须能一眼看出为什么收不到」：
 * 权限状态直接摊在页面上，不给一个开关就完事——
 * 「开关是开的但一条都收不到」是这类功能最让人恼火的失败模式。
 */
@Composable
fun ReminderSettingsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    val ctx = LocalContext.current
    val s = vm.root.collectAsStateWithLifecycle().value.settings

    // 权限状态每次进页面重查一遍（用户可能刚在系统设置里改过）
    var permVersion by remember { mutableIntStateOf(0) }
    val hasNotif = remember(permVersion) { ReminderPermissions.hasNotificationPermission(ctx) }
    val canExact = remember(permVersion) { ReminderPermissions.canScheduleExact(ctx) }
    val needsRequest = remember(permVersion) { ReminderPermissions.needsNotificationRequest(ctx) }

    // Android 13+ 直接弹系统权限框，比让用户自己翻设置页省事得多。
    // 只有「权限被授予但用户关掉了整类通知」这种情况才需要跳设置页
    // （那种状态没法用权限框修，必须在系统设置里重新打开）。
    val notifLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        permVersion++
        if (granted) vm.setReminderEnabled(true) else vm.showToast("没有通知权限，提醒无法发出")
    }

    fun requestNotifPermission() {
        if (needsRequest) {
            notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            // 权限已授予但通知被系统关了，只能跳设置页
            ReminderPermissions.openNotificationSettings(ctx)
            permVersion++
        }
    }

    var nextAt by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(s.reminderEnabled, s.reminderMorningMinute, s.reminderNoonMinute,
        s.reminderEveningMinute, s.reminderMorningEnabled, s.reminderNoonEnabled,
        s.reminderEveningEnabled, s.reminderQuieted) {
        nextAt = vm.nextReminderAt()
    }

    // 时间选择器：用系统 TimePickerDialog，不自己画滚轮。
    // 系统组件跟着 ROM 的主题与无障碍设置走，比自己实现省事且不会踩大字号问题。
    fun pickTime(initialMinute: Int, onPicked: (Int) -> Unit) {
        TimePickerDialog(
            ctx,
            { _, h, m -> onPicked(h * 60 + m) },
            initialMinute / 60,
            initialMinute % 60,
            true, // 24 小时制：中文用户的习惯，也避免 AM/PM 歧义
        ).show()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopBar("每日提醒", onBack = onBack)

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ------------------------------------------------------ 总开关
            item {
                SurfaceCard {
                    Column {
                        SettingRow(
                            title = "每日提醒",
                            subtitle = when {
                                !s.reminderEnabled -> "关闭中"
                                s.reminderQuieted -> "已自动降频，只留晚上一条"
                                else -> "早、中、晚各一条，最多三条"
                            },
                            trailing = {
                                Switch(
                                    checked = s.reminderEnabled,
                                    onCheckedChange = { on ->
                                        if (on && !hasNotif) {
                                            // 没权限时不要直接把开关打开：
                                            // 开了也收不到，用户会以为功能坏了。
                                            // 先走权限申请，授予后由回调把开关打开。
                                            requestNotifPermission()
                                        } else {
                                            vm.setReminderEnabled(on)
                                        }
                                    },
                                    colors = switchColors(),
                                )
                            },
                        )
                        if (nextAt != null && s.reminderEnabled) {
                            HairlineDivider(indent = 16)
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "下次提醒",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ext.muted,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    formatNext(nextAt!!),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }

            // ------------------------------------------------------ 三个时段
            item {
                SectionLabel("时段")
                SurfaceCard {
                    Column {
                        SlotRow(
                            slot = ReminderSlot.MORNING,
                            label = "早上",
                            hint = "轻推今天",
                            enabled = s.reminderMorningEnabled,
                            minute = s.reminderMorningMinute,
                            masterOn = s.reminderEnabled,
                            onToggle = { vm.setReminderSlot(ReminderSlot.MORNING, it) },
                            onPickTime = { pickTime(s.reminderMorningMinute) { m ->
                                vm.setReminderSlot(ReminderSlot.MORNING, s.reminderMorningEnabled, m)
                            } },
                        )
                        HairlineDivider(indent = 16)
                        SlotRow(
                            slot = ReminderSlot.NOON,
                            label = "中午",
                            hint = "喘口气",
                            enabled = s.reminderNoonEnabled,
                            minute = s.reminderNoonMinute,
                            masterOn = s.reminderEnabled,
                            onToggle = { vm.setReminderSlot(ReminderSlot.NOON, it) },
                            onPickTime = { pickTime(s.reminderNoonMinute) { m ->
                                vm.setReminderSlot(ReminderSlot.NOON, s.reminderNoonEnabled, m)
                            } },
                        )
                        HairlineDivider(indent = 16)
                        SlotRow(
                            slot = ReminderSlot.EVENING,
                            label = "晚上",
                            hint = "回顾或陪伴",
                            enabled = s.reminderEveningEnabled,
                            minute = s.reminderEveningMinute,
                            masterOn = s.reminderEnabled,
                            onToggle = { vm.setReminderSlot(ReminderSlot.EVENING, it) },
                            onPickTime = { pickTime(s.reminderEveningMinute) { m ->
                                vm.setReminderSlot(ReminderSlot.EVENING, s.reminderEveningEnabled, m)
                            } },
                        )
                    }
                }
                if (s.reminderQuieted) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "当前处于降频状态，早上和中午暂时不发。改上面的时间或关掉开关不会解除降频——" +
                            "要恢复三条请点下方「恢复早中晚三条」。",
                        fontSize = 11.sp,
                        color = ext.muted,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "三个时刻建议间隔 2 小时以上，否则会挤在一起。太晚的提醒容易打扰休息。",
                    fontSize = 11.sp,
                    color = ext.muted,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            // ------------------------------------------------------ 降频提示
            if (s.reminderQuieted) {
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(ext.danger.copy(alpha = 0.08f))
                            .padding(14.dp)
                    ) {
                        Text(
                            "提醒好像有点多",
                            style = MaterialTheme.typography.titleSmall,
                            color = ext.danger,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "最近几天发的提醒你都没看，我先只留晚上那条了。要恢复吗？",
                            fontSize = 11.5.sp,
                            color = ext.muted,
                            lineHeight = 17.sp,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "恢复早中晚三条",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                                .clickable { vm.restoreReminderFromQuiet() }
                                .padding(horizontal = 11.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            // ------------------------------------------------------ 权限状态
            item {
                SectionLabel("权限")
                SurfaceCard {
                    Column {
                        PermRow(
                            title = "通知权限",
                            ok = hasNotif,
                            okText = "已允许",
                            badText = if (needsRequest) "未授权，点此申请" else "已被系统关闭，点此开启",
                            onClick = { requestNotifPermission() },
                        )
                        HairlineDivider(indent = 16)
                        PermRow(
                            title = "精确闹钟",
                            ok = canExact,
                            okText = "已允许，能准点",
                            badText = "未允许，提醒可能延迟几分钟",
                            onClick = {
                                if (ReminderPermissions.openExactAlarmSettings(ctx)) {
                                    permVersion++
                                } else {
                                    vm.showToast("这个系统版本不需要单独设置")
                                }
                            },
                        )
                        HairlineDivider(indent = 16)
                        PermRow(
                            title = "自启动 / 后台运行",
                            ok = false,
                            okText = "",
                            badText = "小米 / vivo 需手动开启，否则熄屏后可能收不到",
                            neutral = true,
                            onClick = {
                                if (!ReminderPermissions.openAutostartSettings(ctx)) {
                                    vm.showToast("没找到自启动设置页，请在系统设置里手动查找")
                                }
                            },
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "部分机型会在熄屏后限制后台，提醒可能被推迟。只要每天打开一次 App，闹钟会自动补排。",
                    fontSize = 11.sp,
                    color = ext.muted,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            // ------------------------------------------------------ 测试
            item {
                SectionLabel("测试")
                SurfaceCard {
                    SettingRow(
                        title = "立即发一条试试",
                        subtitle = "不发这条就没法确认通知到底通不通",
                        onClick = { vm.sendTestReminder(ReminderSlot.MORNING) },
                        trailing = { Chevron() },
                    )
                }
            }
        }
    }
}

@Composable
private fun SlotRow(
    slot: ReminderSlot,
    label: String,
    hint: String,
    enabled: Boolean,
    minute: Int,
    masterOn: Boolean,
    onToggle: (Boolean) -> Unit,
    onPickTime: () -> Unit,
) {
    val ext = LocalExtendedColors.current
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                hint,
                fontSize = 11.sp,
                color = ext.muted,
            )
        }
        // 时间可点：整块区域比一个小图标好点中
        Text(
            formatMinute(minute),
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled && masterOn) MaterialTheme.colorScheme.primary else ext.muted,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (enabled && masterOn) MaterialTheme.colorScheme.primary.copy(alpha = 0.09f)
                    else ext.surfaceElevated
                )
                .clickable(enabled = masterOn) { onPickTime() }
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
            enabled = masterOn,
            colors = switchColors(),
        )
    }
}

@Composable
private fun PermRow(
    title: String,
    ok: Boolean,
    okText: String,
    badText: String,
    onClick: () -> Unit,
    neutral: Boolean = false,
) {
    val ext = LocalExtendedColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                if (neutral) badText else if (ok) okText else badText,
                fontSize = 11.sp,
                color = when {
                    neutral -> ext.muted
                    ok -> ext.muted
                    else -> ext.danger
                },
                lineHeight = 16.sp,
            )
        }
        if (!ok) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (neutral) ext.muted.copy(alpha = 0.4f) else ext.danger)
            )
        }
    }
}

/** 把「当天第几分钟」格式化成 08:30 */
fun formatMinute(minute: Int): String =
    String.format(Locale.CHINA, "%02d:%02d", minute / 60, minute % 60)

/** 把 epoch millis 格式化成「今天 08:30」/「明天 08:30」 */
fun formatNext(at: Long): String {
    val now = Calendar.getInstance()
    val target = Calendar.getInstance().apply { timeInMillis = at }
    val sameDay = now.get(Calendar.YEAR) == target.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)
    val time = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(at))
    return if (sameDay) "今天 $time" else "明天 $time"
}
