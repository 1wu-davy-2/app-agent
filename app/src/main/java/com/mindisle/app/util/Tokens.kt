package com.mindisle.app.util

/** 轻量 Token 估算：中英混排，无第三方依赖 */
object Tokens {

    fun estimate(text: String): Int {
        if (text.isEmpty()) return 0
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (ch.code in 0x4E00..0x9FFF || ch.code in 0x3040..0x30FF || ch.code in 0xAC00..0xD7AF) cjk++
            else other++
        }
        // 中文约 1.5 字/token，英文约 4 字符/token
        return (cjk / 1.5).toInt() + (other / 4) + 1
    }

    fun format(n: Int): String = when {
        n < 1000 -> "$n"
        n < 1_000_000 -> String.format("%.1fk", n / 1000f)
        else -> String.format("%.2fM", n / 1_000_000f)
    }

    fun windowLabel(n: Int): String = when {
        n >= 1_000_000 -> "${n / 1_000_000}M"
        n >= 1000 -> "${n / 1000}K"
        else -> "$n"
    }
}
