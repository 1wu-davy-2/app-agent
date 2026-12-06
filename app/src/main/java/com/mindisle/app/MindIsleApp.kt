package com.mindisle.app

import android.app.Application
import com.mindisle.app.data.db.AppDatabase
import com.mindisle.app.data.prefs.StoreRepo
import com.mindisle.app.reminder.ReminderNotifier
import com.mindisle.app.reminder.ReminderScheduler
import com.mindisle.app.util.CrashLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MindIsleApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 崩溃日志必须最先安装，捕获后续初始化过程中的异常
        CrashLogger.install(this)
        AppDatabase.get(this)

        // 通知渠道要在任何通知发出前建好。重复调用安全，且升级后渠道
        // 可能被系统清掉，所以每次启动都补建一次。
        ReminderNotifier.ensureChannel(this)

        // 提醒闹钟自愈。
        //
        // 这是本功能最重要的鲁棒性保障：小米 HyperOS / vivo OriginOS 会在熄屏后
        // 限制后台，可能把精确闹钟延后甚至清掉；应用被「强行停止」后所有闹钟清空
        // 且 BOOT_COMPLETED 不再投递——这些都无解。唯一可靠的自愈是：
        // 只要用户一天打开过一次 App，闹钟就会被重排。
        //
        // 读 DataStore 是磁盘 IO，不能放主线程，所以开个短命协程做。
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            runCatching {
                val settings = StoreRepo(this@MindIsleApp).snapshot().settings
                ReminderScheduler.ensureScheduled(this@MindIsleApp, settings)
            }
        }
    }
}
