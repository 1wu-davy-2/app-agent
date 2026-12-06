package com.mindisle.app.reminder

import android.Manifest
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * 提醒相关的权限检查与厂商跳转。
 *
 * 这个 App 的目标机型是小米 HyperOS 与 vivo OriginOS（见 README），
 * 这两家的后台管控比原生 Android 严得多，所以除了标准权限还要引导用户
 * 去开「自启动」。各厂商没有公开 API，只能 try 一组已知的组件名。
 */
object ReminderPermissions {

    /**
     * 通知权限是否已授予。
     *
     * 两个状态都要查：
     * 1. Android 13+ 的运行时权限 `POST_NOTIFICATIONS`
     * 2. 用户可能在系统里「关闭该应用所有通知」，此时权限仍是 granted，
     *    但 `areNotificationsEnabled()` 返回 false
     *
     * 只查前者会出现「开关是开的但从来收不到」——这是最容易让用户骂人的状态。
     */
    fun hasNotificationPermission(context: Context): Boolean {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else true
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** 需要向用户申请运行时通知权限（仅 Android 13+ 且尚未授予时为 true） */
    fun needsNotificationRequest(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) != PackageManager.PERMISSION_GRANTED
    }

    /**
     * 能否排精确闹钟。
     *
     * Android 12 (S) 起引入 `SCHEDULE_EXACT_ALARM` 特殊权限；
     * Android 13 (T) 起 `USE_EXACT_ALARM` 安装即授予。
     * Manifest 里两个都声明了（用 maxSdkVersion 分工），所以这里只需判断
     * 系统当前是否允许——拿不到就降级成不精确闹钟，而不是不排。
     */
    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(AlarmManager::class.java) ?: return false
        return am.canScheduleExactAlarms()
    }

    /**
     * 跳系统设置让用户开精确闹钟权限。
     *
     * 用 `ACTION_REQUEST_SCHEDULE_EXACT_ALARM`，必须带包名 Uri，
     * 否则会落到系统的应用列表页而不是本应用。
     */
    fun openExactAlarmSettings(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val i = Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
            .setData(android.net.Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
        true
    }.getOrDefault(false)

    /** 跳本应用的通知设置页 */
    fun openNotificationSettings(context: Context): Boolean = runCatching {
        val i = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(i)
        true
    }.getOrDefault(false)

    /**
     * 各家 ROM 的「自启动管理」页面。
     *
     * 这些都是非公开组件，类名在不同 ROM 版本会变，所以：
     * - 全部用 runCatching 包住（`ActivityNotFoundException` 很常见）
     * - 一个都跳不成功时返回 false，UI 退化成文字说明，不要让用户卡在死循环里
     */
    private val AUTOSTART_INTENTS = listOf(
        // 小米 HyperOS / MIUI
        ComponentName(
            "com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity"
        ),
        // vivo OriginOS / Funtouch
        ComponentName(
            "com.vivo.permissionmanager",
            "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"
        ),
        // iQOO（vivo 子品牌，走另一套包名）
        ComponentName(
            "com.iqoo.secure",
            "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
        ),
    )

    /** 尝试打开厂商自启动设置。返回是否成功打开了某个页面 */
    fun openAutostartSettings(context: Context): Boolean {
        for (cn in AUTOSTART_INTENTS) {
            val ok = runCatching {
                context.startActivity(
                    Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        // 全失败时退到本应用的详情页，至少让用户能自己找到「自启动」
        return runCatching {
            val i = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
            true
        }.getOrDefault(false)
    }
}
