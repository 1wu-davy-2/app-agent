package com.mindisle.app.audio

/**
 * 流式分句器：把 AI 逐字返回的增量文本切成适合 TTS 的句子。
 *
 * 三个关键行为（缺一个听感就明显变差）：
 *  1. **末尾不切**：标点正好落在增量边界时先等着，下个增量到了再切。
 *     否则"！"和"？"会被拆成两段音频，接缝处有明显换气声。
 *  2. **代码块静音**：`fun main()` 这类内容念出来毫无意义，整段跳过。
 *  3. **最小长度**：太短的碎片（"嗯。""好的。"）单独合成会碎成 0.3 秒的音频，
 *     听起来一顿一顿的。
 */
class SentenceSplitter(
    private val minLen: Int = 6,
    private val softMax: Int = 40,
    private val hardMax: Int = 120,
) {

    private val buf = StringBuilder()
    private var inFence = false

    private val strong = charArrayOf(
        '。', '！', '？', '!', '?', '；', ';', '…', '\n',
    )
    private val soft = charArrayOf('，', '、', '：', ':', ',')
    private val trailing = charArrayOf(
        '”', '’', '"', '\'', '）', ')', '」', '』', '】', '》', '〉',
    )

    fun reset() {
        buf.clear()
        inFence = false
    }

    /** 喂入增量文本，返回本次可送去合成的完整句 */
    fun feed(delta: String): List<String> {
        if (delta.isEmpty()) return emptyList()
        buf.append(delta)
        val out = mutableListOf<String>()
        while (true) {
            val cut = findCut(buf) ?: break
            if (cut <= 0) break
            val seg = buf.substring(0, cut)
            buf.delete(0, cut)
            speakable(seg)?.let { out.add(it) }
        }
        return out
    }

    /** 流结束，吐出剩余内容 */
    fun flush(): List<String> {
        val rest = buf.toString()
        buf.clear()
        val cleaned = speakable(rest)
        inFence = false
        return if (cleaned != null) listOf(cleaned) else emptyList()
    }

    private fun findCut(s: CharSequence): Int? {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c in strong) {
                var j = i
                while (j < s.length && (s[j] in strong || s[j] in trailing)) j++
                if (j >= s.length) {
                    // 停在缓冲区末尾：可能是"……"或"！？"还没写完
                    if (j - i >= 2 && s.length >= minLen) return s.length
                    return null
                }
                if (j >= minLen) return j
                i = j
                continue
            }
            if (c in soft && i >= softMax) {
                var j = i + 1
                while (j < s.length && s[j] in trailing) j++
                return j
            }
            i++
        }
        if (s.length >= hardMax) {
            val win = s.substring(0, hardMax)
            val k = win.indexOfLast { it in soft }
            return if (k >= minLen) k + 1 else hardMax
        }
        return null
    }

    /** 去 Markdown、跳代码块、丢纯符号 */
    private fun speakable(raw: String): String? {
        if (raw.isBlank()) return null
        if (raw.count { it == '`' } >= 2) inFence = !inFence
        if (inFence) return null

        val t = raw
            // 链接只留文字
            .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            // 闭合代码块整段丢掉
            .replace(Regex("```[\\s\\S]*?```"), " ")
            // Markdown 符号
            .replace(Regex("[`*_#>~|]"), "")
            // 行首列表符号
            .replace(Regex("^\\s*[-+*]\\s+", RegexOption.MULTILINE), "")
            // 表格分隔线
            .replace(Regex("^\\s*\\|?[-: ]+\\|[-: |]*$", RegexOption.MULTILINE), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        if (t.isEmpty()) return null
        // 纯符号 / 纯 emoji 不念
        if (t.none { it.isLetterOrDigit() }) return null
        return t
    }
}
