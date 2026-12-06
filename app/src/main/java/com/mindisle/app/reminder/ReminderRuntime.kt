package com.mindisle.app.reminder

import android.content.Context

/**
 * 提醒功能的高频小状态，单独落盘。
 *
 * ## 为什么不放进 `StoreRoot`
 *
 * `StoreRepo` 每次写入都要把整份 JSON（含所有 provider / role / skill / 设置）
 * 读出来再序列化回去。`lastForegroundAt` 是**每次回到前台都要写**的高频路径，
 * 而且和用户正在编辑的设置写同一个 blob，容易互相干扰。
 * 所以照 `ModelHealthStore` 独立落盘的先例，用 SharedPreferences。
 *
 * 注意：这些状态是「运行态」，不是「配置」。
 * 卸载重装后 DataStore 和 SharedPreferences 都会清空，这是符合预期的——
 * 提醒配置重新来一遍，但不会因为残留的旧时间戳误判「用户刚开过 App」。
 */
object ReminderRuntime {

    private const val PREFS = "reminder_runtime"
    private const val KEY_LAST_FOREGROUND = "last_foreground_at"
    private const val KEY_LAST_SLOT = "last_notif_slot"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 最近一次 App 回到前台的时间戳。0 表示从未记录 */
    fun lastForegroundAt(context: Context): Long =
        prefs(context).getLong(KEY_LAST_FOREGROUND, 0L)

    fun markForeground(context: Context, at: Long = System.currentTimeMillis()) {
        runCatching { prefs(context).edit().putLong(KEY_LAST_FOREGROUND, at).apply() }
    }

    /**
     * 判断「刚刚是不是人已经在用了」。
     *
     * 30 分钟窗口：用户 08:29 打开 App 聊天，08:30 再弹一条「早」很蠢。
     * 但窗口不能太大——两小时前开过一次就跳过中午的提醒，那是漏发。
     */
    fun isRecentlyForeground(context: Context, now: Long = System.currentTimeMillis()): Boolean {
        val last = lastForegroundAt(context)
        if (last <= 0L) return false
        return now - last < 30 * 60_000L
    }

    /** 上一条通知属于哪个时段，用于「上一条有没有被忽略」的判断与统计 */
    fun lastSlot(context: Context): String =
        prefs(context).getString(KEY_LAST_SLOT, "").orEmpty()

    fun setLastSlot(context: Context, slot: String) {
        runCatching { prefs(context).edit().putString(KEY_LAST_SLOT, slot).apply() }
    }
}
