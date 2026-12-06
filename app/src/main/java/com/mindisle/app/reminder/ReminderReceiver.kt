package com.mindisle.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mindisle.app.data.prefs.StoreRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.Calendar

/**
 * 闹钟触发入口。`exported=false`——只有我们自己排的 PendingIntent 能唤起它。
 *
 * ## 生命周期约束（很关键）
 *
 * 广播接收器的 `onReceive` 必须在约 10 秒内返回，超时会被系统 ANR 掉。
 * 但这里要读 DataStore（磁盘 IO）、判断、发通知、再排下一次，都不该在主线程做。
 *
 * 所以用 `goAsync()` 拿到 `PendingResult`，在独立的 IO 协程里跑，
 * `withTimeout(8_000)` 兜住，`finally { result.finish() }` 保证一定归还。
 *
 * **不用 `GlobalScope`**：它没有结构化并发的生命周期，测试和调试时很难定位。
 * 这里用 `CoroutineScope(Dispatchers.IO + SupervisorJob())`，任务结束即弃——
 * 广播接收器本身就是一次性的，不需要长期持有的 scope。
 */
class ReminderReceiver : BroadcastReceiver() {

    companion object {
        /** 用户滑掉通知时发来的（deleteIntent） */
        const val ACTION_DISMISSED = "com.mindisle.app.action.REMIND_DISMISSED"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                withTimeout(8_000) {
                    when (intent.action) {
                        ACTION_DISMISSED -> onDismissed(appContext)
                        else -> onAlarm(appContext, intent.getStringExtra(ReminderScheduler.EXTRA_SLOT))
                    }
                }
            } catch (_: Throwable) {
                // 提醒失败绝不能影响任何别的东西，也不能弹任何错误给用户。
                // 吞掉即可——最坏结果是这一条没发出来，明天照常。
            } finally {
                runCatching { pending.finish() }
            }
        }
    }

    /** 用户滑掉通知：算一次明确的「不感兴趣」 */
    private suspend fun onDismissed(context: Context) {
        val store = StoreRepo(context)
        val s = store.snapshot().settings
        store.saveSettings(s.copy(reminderIgnoreStreak = s.reminderIgnoreStreak + 1))
        // 滑掉不等于关掉功能，只记一笔。真正的降频由 onAlarm 里统一判断。
    }

    /**
     * 闹钟到点。
     *
     * 顺序很重要：
     * 1. 读配置
     * 2. 跨天重置（必须在判断掩码之前，否则昨天的掩码会把今天的挡掉）
     * 3. 判断是否该跳过
     * 4. 发通知
     * 5. 只有真发出去了才置掩码
     * 6. 无论发没发，都要排下一次（否则链断了，明天不会再有提醒）
     */
    private suspend fun onAlarm(context: Context, slotName: String?) {
        val store = StoreRepo(context)
        val settings = store.snapshot().settings

        // 时段从 Intent 取，不从当前时间反推：闹钟可能被延迟几十分钟，
        // 反推会把「早上那条」误判成「中午那条」，掩码就置错了位。
        val slot = runCatching { ReminderSlot.valueOf(slotName.orEmpty()) }.getOrNull()
            ?: ReminderSlot.entries.minByOrNull { s ->
                // 兜底：拿不到 slot 时按「离当前时间最近的已启用时段」猜。
                // 正常路径不会走到这里。
                val m = ReminderSlot.timeOf(settings, s) ?: 0
                val nowMin = Calendar.getInstance().let {
                    it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE)
                }
                kotlin.math.abs(m - nowMin)
            } ?: return

        val today = todayKey()

        // 先把所有状态改动累积在内存里，最后只落盘一次。
        // 分三次 saveSettings 会把整份 StoreRoot JSON（含所有 provider/role/skill）
        // 读改写三遍，既慢又给并发写制造更多窗口。
        var s = settings
        var dirty = false

        // ---------------------------------------------------------- 跨天重置
        // 掩码与忽略判定都按「自然日」算，跨天必须先清零再判断，
        // 否则昨天的掩码会把今天的提醒挡掉（用户会发现「隔天就不提醒了」）。
        if (s.reminderDateKey != today) {
            s = s.copy(reminderDateKey = today, reminderSentMask = 0)
            dirty = true
        }

        // ---------------------------------------------------------- 忽略判定
        // 上一条发出后用户有没有打开过 App？没打开过就算被忽略。
        // 这比 deleteIntent 可靠：deleteIntent 在点内容时是否回调各 ROM 不一致，
        // 而「有没有打开过 App」是确定的。
        //
        // 判定完立刻把 lastSentAt 清零，表示「这条已结算」。
        // 不清零会重复累加：一旦某次没发出去（比如通知权限被撤），
        // lastSentAt 保持旧值，之后每个闹钟都会把同一条再算一次「被忽略」，
        // streak 飞速冲到 12 直接把功能自动关掉——用户会莫名其妙发现提醒没了。
        if (s.reminderLastSentAt > 0L) {
            val fg = ReminderRuntime.lastForegroundAt(context)
            if (fg < s.reminderLastSentAt) {
                s = s.copy(reminderIgnoreStreak = s.reminderIgnoreStreak + 1)
            }
            s = s.copy(reminderLastSentAt = 0L)
            dirty = true
        }

        // ---------------------------------------------------------- 降频
        // 连续 6 次（约两天三条都没理）只留晚上；12 次直接关掉。
        // 降频提示只在 App 内显示，绝不用通知去通知用户「通知太多」——那本身就是骚扰。
        if (s.reminderIgnoreStreak >= 12 && s.reminderEnabled) {
            store.saveSettings(s.copy(reminderEnabled = false, reminderQuieted = false))
            ReminderScheduler.cancel(context)
            return
        }
        if (s.reminderIgnoreStreak >= 6 && !s.reminderQuieted) {
            s = s.copy(reminderQuieted = true)
            dirty = true
        }

        // ---------------------------------------------------------- 该不该发
        val alreadySent = (s.reminderSentMask and slot.bit) != 0
        val notAllowed = !ReminderSlot.allowed(s, slot)
        // 人已经在用了：30 分钟内进过 App 就不打扰。
        // 08:29 打开 App 聊天，08:30 再弹一条「早」很蠢。
        val recentlyActive = ReminderRuntime.isRecentlyForeground(context)

        if (!alreadySent && !notAllowed && !recentlyActive) {
            val (text, idx) = ReminderCopy.pick(slot, s.reminderLastCopyIndex)
            val sent = ReminderNotifier.notify(context, slot, text)
            if (sent) {
                s = s.copy(
                    reminderSentMask = s.reminderSentMask or slot.bit,
                    reminderLastSentAt = System.currentTimeMillis(),
                    reminderLastCopyIndex = idx,
                )
                dirty = true
                ReminderRuntime.setLastSlot(context, slot.name)
            }
            // 没发出去（没权限）时不置掩码：置了用户就永远收不到当天这条，
            // 而他一旦去开了权限，下一条闹钟到点还能补上。
        }

        // 一次落盘，收口所有状态改动（跨天 / 忽略计数 / 降频 / 掩码）
        if (dirty) store.saveSettings(s)

        // ---------------------------------------------------------- 排下一次
        // 必须用最新的 settings（掩码/降频可能刚被改过）。
        // 这一步无论上面发没发都要执行，否则链就断了，明天再也不会有提醒。
        ReminderScheduler.scheduleNext(context, s)
    }

    /** 与 AppViewModel 的 todayKey 保持同一格式（yyyyMMdd），否则跨天判断会错位 */
    private fun todayKey(): Int {
        val c = Calendar.getInstance()
        return c.get(Calendar.YEAR) * 10000 +
            (c.get(Calendar.MONTH) + 1) * 100 +
            c.get(Calendar.DAY_OF_MONTH)
    }
}
