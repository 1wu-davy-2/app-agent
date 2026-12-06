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

/**
 * 监听受保护的系统广播，重建闹钟。
 *
 * 这些 action 只有系统能发出，所以 `exported=true` 是安全的——
 * 普通应用无法伪造 `BOOT_COMPLETED` 来唤起我们。
 *
 * 覆盖的场景：
 * - `BOOT_COMPLETED`：重启后所有闹钟丢失
 * - `TIME_SET`：用户手动改系统时间，RTC 闹钟虽会被系统调整，
 *   但我们仍主动重排一次，避免算出「已经过去 3 小时」的脏状态
 * - `TIMEZONE_CHANGED`：时区变了，同一个「08:30」对应的 epoch 变了
 * - `MY_PACKAGE_REPLACED`：应用升级后闹钟可能被清
 *
 * 注意：这些广播**不保证**在厂商省电策略下送达。小米/vivo 的「自启动」被禁时
 * `BOOT_COMPLETED` 收不到。所以真正的主力自愈路径是 App 启动/回前台
 * （见 [ReminderScheduler.ensureScheduled]），这里只是补充。
 */
class ReminderSystemReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val watched = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
        )
        if (action !in watched) return

        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            try {
                withTimeout(8_000) {
                    val settings = StoreRepo(appContext).snapshot().settings
                    ReminderScheduler.ensureScheduled(appContext, settings)
                }
            } catch (_: Throwable) {
                // 排程失败不该让系统认为广播处理出错，吞掉
            } finally {
                runCatching { pending.finish() }
            }
        }
    }
}
