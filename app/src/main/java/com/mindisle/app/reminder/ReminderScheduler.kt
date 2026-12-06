package com.mindisle.app.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.mindisle.app.data.model.AppSettings
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** 下一次待触发的时段与时刻 */
data class NextTrigger(val slot: ReminderSlot, val atMillis: Long)

/**
 * 每日提醒的排程。
 *
 * ## 为什么用 AlarmManager 而不是 WorkManager
 *
 * `PeriodicWorkRequest` 的设计目标是「保证执行，不保证时刻」——Doze 下会被
 * 推迟几十分钟到几小时。「中午 12:40 让你喘口气」14:20 才到，性质就从关怀
 * 变成了打扰。而这里没有任何「必须在某时刻精确执行且允许重试」的需求，
 * WorkManager 唯一的价值（约束条件、链式任务、自动重试）用不上。
 *
 * ## 为什么是「串行排下一次」而不是「一次排三个」
 *
 * 一次排三个 PendingIntent 有三个坑：
 * 1. 闹钟被延迟后可能和下一时段撞车（早上那条 09:50 才到，中午 12:40 又到），
 *    用户体验是「连着弹两条」
 * 2. 跨天 / 改时区 / 改系统时间之后，三个闹钟要分别重算，容易漏
 * 3. 用户改设置要 cancel 三个再排三个，中间任何一步失败就残留
 *
 * 串行方案任一时刻只有一个待触发闹钟：收到 → 决定发不发 → 发完（或跳过）
 * → 重新算「严格大于 now 的最近时刻」→ 排它。每次触发都重读配置，
 * 用户改时间立刻生效；跨天判断只在一个地方。
 */
object ReminderScheduler {

    const val ACTION_REMIND = "com.mindisle.app.action.REMIND"
    const val EXTRA_SLOT = "slot"
    private const val REQ_CODE = 3001

    private fun pendingIntent(context: Context, slot: ReminderSlot?): PendingIntent {
        val i = Intent(context, ReminderReceiver::class.java).setAction(ACTION_REMIND)
        // 时段随 Intent 一起带给 receiver。
        // 不从「当前时间」反推是哪个时段——闹钟可能被延迟几十分钟，
        // 反推会算错，而延迟恰恰是最常见的情况。
        if (slot != null) i.putExtra(EXTRA_SLOT, slot.name)
        return PendingIntent.getBroadcast(
            context, REQ_CODE, i,
            // FLAG_IMMUTABLE 是 Android 12+ 的强制要求，缺了直接抛异常
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * 算出下一个待触发时段与时刻。
     *
     * 语义是「严格大于 now 的最近时刻」——这一条同时解决了跨天：
     * 今天所有时段都过了，自然滚到明天早上。
     *
     * @return null 表示没有任何可用时段（全关 / 总开关关 / 降频后无时段）
     */
    fun nextTrigger(settings: AppSettings, now: Long = System.currentTimeMillis()): NextTrigger? {
        if (!settings.reminderEnabled) return null
        val zone = ZoneId.systemDefault()
        val nowTime = Instant.ofEpochMilli(now).atZone(zone)
        var best: NextTrigger? = null

        for (slot in ReminderSlot.entries) {
            if (!ReminderSlot.allowed(settings, slot)) continue
            val minute = ReminderSlot.timeOf(settings, slot) ?: continue
            val today = nowTime.toLocalDate()
                .atTime(LocalTime.ofSecondOfDay(minute * 60L))
                .atZone(zone)
            val cand = if (today.toInstant().toEpochMilli() > now) today else today.plusDays(1)
            val candMs = cand.toInstant().toEpochMilli()
            if (best == null || candMs < best.atMillis) best = NextTrigger(slot, candMs)
        }
        return best
    }

    /**
     * 取消当前待触发闹钟并排下一个。
     *
     * 先 cancel 再 set 是必须的：`FLAG_UPDATE_CURRENT` 只更新 PendingIntent 的
     * extras，不会改已排定的触发时间，不 cancel 会残留一个旧闹钟。
     */
    fun scheduleNext(context: Context, settings: AppSettings) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        // 取消时也带当前 slot，保证 PendingIntent 的 extras 匹配得上
        // （FLAG_UPDATE_CURRENT 下 extras 不同不影响匹配，但显式传更稳）
        am.cancel(pendingIntent(context, null))

        val next = nextTrigger(settings) ?: return
        val pi = pendingIntent(context, next.slot)
        runCatching {
            when {
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S ->
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atMillis, pi)
                am.canScheduleExactAlarms() ->
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atMillis, pi)
                // 拿不到精确权限：宁可晚几分钟，也不能没有。
                // 不精确的提醒远好于「用户以为开着但一条都收不到」。
                else -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.atMillis, pi)
            }
        }
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(pendingIntent(context, null)) }
    }

    /**
     * 自愈入口：App 启动 / 回前台时调一次。
     *
     * 这是本功能最重要的鲁棒性保障。小米 HyperOS、vivo OriginOS 会在熄屏后
     * 限制后台，可能把精确闹钟延后甚至清掉；应用被「强行停止」后所有闹钟清空
     * 且 `BOOT_COMPLETED` 不再投递——这些代码层面无解。
     * 唯一可靠的自愈是：**只要用户一天打开过一次 App，闹钟就会被重排**。
     *
     * 同时顺手补建通知渠道（应用升级后渠道可能被系统清掉）。
     */
    fun ensureScheduled(context: Context, settings: AppSettings) {
        ReminderNotifier.ensureChannel(context)
        if (!settings.reminderEnabled) {
            cancel(context)
            return
        }
        scheduleNext(context, settings)
    }
}
