package com.mindisle.app.reminder

import com.mindisle.app.data.model.AppSettings

/**
 * 每日提醒的三个时段。
 *
 * 用 `bit` 做掩码而不是三个独立 Boolean：一次落盘、不会出现
 * 「早发了但晚没重置」这种半状态（见 [AppSettings.reminderSentMask]）。
 */
enum class ReminderSlot(val bit: Int, val label: String) {
    MORNING(1 shl 0, "早上"),
    NOON(1 shl 1, "中午"),
    EVENING(1 shl 2, "晚上");

    companion object {
        /**
         * 取用户配置的该时段时刻（当天第几分钟）。
         * 未启用返回 null——调用方据此跳过。
         */
        fun timeOf(s: AppSettings, slot: ReminderSlot): Int? = when (slot) {
            MORNING -> if (s.reminderMorningEnabled) s.reminderMorningMinute else null
            NOON -> if (s.reminderNoonEnabled) s.reminderNoonMinute else null
            EVENING -> if (s.reminderEveningEnabled) s.reminderEveningMinute else null
        }

        /** 是否被总开关/降频策略允许发 */
        fun allowed(s: AppSettings, slot: ReminderSlot): Boolean {
            if (!s.reminderEnabled) return false
            // 降频后只留晚上一条：晚上是三个时段里最不容易打扰的，
            // 也是「回顾今天」这种内容最不依赖时间窗口的。
            // 但「留晚上」不等于「无视用户的设置」——用户可能降频后
            // 又手动关掉了晚上，那就不该发。所以仍要过一次 timeOf。
            if (s.reminderQuieted) return slot == EVENING && timeOf(s, slot) != null
            return timeOf(s, slot) != null
        }
    }
}

/**
 * 提醒文案。
 *
 * 语气严格对齐 `Seeds.kt` 里 role_companion 的 systemPrompt：
 * 句子短、不用列表、不说「作为 AI」、不强行积极、不急着给建议。
 * 通知栏正文超过两行会被截断，所以每条都控制在 30 字以内。
 */
object ReminderCopy {

    private val MORNING = listOf(
        "早。今天如果只能做好一件事，你想是哪件。",
        "醒了先别急着看消息。今天想怎么过，一句话就行。",
        "早。今天有哪件事你最不想面对？先说给我听。",
        "新的一天，不用一上来就很厉害。慢慢开始也可以。",
        "早。今天要是有点乱，就先跟我说说乱在哪。",
    )

    private val NOON = listOf(
        "这个点了，停一下。喝口水，把肩膀放下。就十秒。",
        "上午过得怎么样？不用总结，说一句最想说的就行。",
        "吃饭了吗。别边吃边刷，慢一点。",
        "如果上午被什么事卡住了，跟我说说，我陪你捋。",
        "中午了。这会儿不用高效，发会儿呆也是正经事。",
    )

    private val EVENING = listOf(
        "今天结束了。有没有哪一刻，你其实想被人看见？",
        "睡前想说点什么吗。不用总结，随便讲。",
        "今天辛苦了。哪怕什么都没做成，也辛苦了。",
        "白天那件让你不太舒服的事，现在还堵着吗。",
        "夜深了。想聊就聊，不想聊就早点睡，我都在。",
    )

    fun of(slot: ReminderSlot): List<String> = when (slot) {
        ReminderSlot.MORNING -> MORNING
        ReminderSlot.NOON -> NOON
        ReminderSlot.EVENING -> EVENING
    }

    /**
     * 挑一条文案，避开上次用过的那条。
     *
     * 只存一个下标（[AppSettings.reminderLastCopyIndex]）而不是整个列表：
     * 存列表要序列化进 StoreRoot，而文案本身在代码里，没必要落盘。
     * 避开上一条是为了不让用户连着两天收到同一句话——那会立刻暴露
     * 「这是模板」这件事。
     */
    fun pick(slot: ReminderSlot, lastIndex: Int): Pair<String, Int> {
        val list = of(slot)
        val candidates = list.indices.filter { it != lastIndex }
        // 只有一条文案时（理论上不会）退化成用它自己
        val idx = if (candidates.isEmpty()) 0 else candidates.random()
        return list[idx] to idx
    }
}
