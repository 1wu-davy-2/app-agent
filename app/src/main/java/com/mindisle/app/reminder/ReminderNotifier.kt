package com.mindisle.app.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.mindisle.app.MainActivity
import com.mindisle.app.R

/**
 * 提醒通知的构建与发送。
 *
 * 只建**一个**通知渠道：三个时段各建一个渠道会让系统设置页出现三条「心屿」，
 * 很难看，而且用户想关掉整类提醒时要关三次。一个渠道可以一键全关。
 */
object ReminderNotifier {

    private const val CHANNEL_ID = "mindisle_reminder"

    /**
     * 三个时段共用同一个通知 id。
     *
     * 新通知覆盖旧通知，通知栏最多一条。理由：用户如果一整天没理，
     * 晚上看到的是三条叠在一起的通知，那是骚扰；一条「最新的」观感好得多，
     * 也自然实现了「未读不累积」。
     */
    private const val NOTIFICATION_ID = 1001

    private const val REQ_OPEN = 2001
    private const val REQ_DELETE = 2002

    /** 建渠道。重复调用是安全的（同 id 会更新已有渠道） */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "每日提醒",
            // IMPORTANCE_DEFAULT：有声音、不弹横幅。
            // 不用 HIGH——横幅会打断用户当前操作，对一个「随便聊聊」的提醒来说越权了。
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "早上、中午、晚上各一条，最多三条"
            setShowBadge(true)
            enableVibration(true)
        }
        nm.createNotificationChannel(channel)
    }

    /**
     * 发一条提醒。
     *
     * @return false 表示没有通知权限，什么都没发出去。
     *         调用方据此不要把「已发送」写进掩码，否则用户永远收不到当天的提醒。
     */
    fun notify(context: Context, slot: ReminderSlot, text: String): Boolean {
        if (!ReminderPermissions.hasNotificationPermission(context)) return false
        ensureChannel(context)

        val openIntent = PendingIntent.getActivity(
            context, REQ_OPEN,
            Intent(context, MainActivity::class.java)
                // SINGLE_TOP：App 已在前台时点通知不会重建 Activity，
                // 否则用户刚聊到一半，点一下通知整个界面被重建，聊天状态全丢
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // deleteIntent：用户滑掉通知时回调。只作为「明确拒绝」的补充信号，
        // 主判断还是「上一条发出后有没有打开过 App」（见 ReminderReceiver）。
        val deleteIntent = PendingIntent.getBroadcast(
            context, REQ_DELETE,
            Intent(context, ReminderReceiver::class.java)
                .setAction(ReminderReceiver.ACTION_DISMISSED),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            // 必须用纯白剪影图标。用 mipmap/ic_launcher（自适应图标）会在
            // 通知栏渲染成一个白方块——这是 Android 通知最常见的视觉 bug。
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("心屿")
            .setContentText(text)
            // BigTextStyle：让长文案完整显示，不被单行截断
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .setDeleteIntent(deleteIntent)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, n)
            true
        }.getOrDefault(false)
    }

    /** 用户主动关掉提醒时清掉通知栏里那条 */
    fun cancel(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}
