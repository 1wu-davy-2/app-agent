package com.mindisle.app.data.backup

/**
 * 会话在 OSS 上的文件夹命名。
 *
 * ## 为什么不能直接用会话标题
 *
 * 标题是用户随手写的，可能包含 `/`、`\`、`:`、换行、emoji，
 * 甚至整段空白。OSS 的对象 key 虽然允许大部分字符，
 * 但 `/` 会被当成分隔符，导致目录结构错乱；过长的标题也会让
 * 部分客户端（尤其手机端文件管理器）无法正常展示。
 *
 * ## 为什么还要拼 convId 后缀
 *
 * 光有标题会有两个问题：
 * 1. 两个会话同名 → 文件夹冲突，内容互相覆盖
 * 2. 用户改标题 → 文件夹改名，旧数据成孤儿
 *
 * 拼上 convId 前 8 位后：文件夹名唯一、稳定可定位，
 * 同时保留标题的可读性。标题改了会生成新文件夹（旧的可手动删），
 * 这是可接受的取舍——毕竟备份是为了「找得到」，不是为了「改名同步」。
 */
object ConvFolder {

    /** 标题最大保留长度（字符数，不是字节） */
    private const val MAX_TITLE_LEN = 40

    /** Windows / macOS / Linux 下都不安全的字符，统一换成下划线 */
    private val UNSAFE = charArrayOf(
        '/', '\\', ':', '*', '?', '"', '<', '>', '|',
        '\n', '\r', '\t', '\u0000',
    )

    /**
     * 生成文件夹名，形如 `旅行计划_a1b2c3d4`。
     *
     * @param title 会话标题，空则用「未命名」
     * @param convId 会话 id（UUID），取前 8 位做唯一后缀
     */
    fun name(title: String, convId: String): String {
        val safe = sanitize(title)
        val suffix = convId.replace("-", "").take(8).ifBlank { "unknown" }
        return "${safe}_$suffix"
    }

    /**
     * 会话数据文件 key（相对路径，不含 prefix/device）。
     *
     * 固定叫 chat.jsonl 而不是重复一遍标题：
     * 文件夹名已经带了标题，文件再带一次会变成
     * `旅行计划_a1b2c3d4/旅行计划_a1b2c3d4.jsonl`，冗长且容易对不上。
     */
    fun chatPath(title: String, convId: String): String =
        "${name(title, convId)}/chat.jsonl"

    /**
     * 图片 key（相对路径）。
     *
     * 属于会话的图放该会话的 images/ 下；
     * 生图页的独立作品没有会话归属，放全局 images/。
     *
     * @param convTitle 会话标题；convId 为空时忽略
     */
    fun imagePath(
        convId: String,
        convTitle: String,
        sha: String,
        ext: String,
    ): String {
        val safeExt = ext.trimStart('.').ifBlank { "bin" }
        val file = "$sha.$safeExt"
        return if (convId.isBlank()) {
            "images/$file"
        } else {
            "${name(convTitle, convId)}/images/$file"
        }
    }

    /** 清洗标题：替换非法字符、压缩空白、截断长度 */
    private fun sanitize(title: String): String {
        var s = title.trim()
        if (s.isEmpty()) return "未命名"

        // 替换非法字符
        val sb = StringBuilder(s.length)
        for (ch in s) {
            sb.append(if (ch in UNSAFE) '_' else ch)
        }
        s = sb.toString()

        // 连续空白压成一个空格（标题里常有多余换行）
        s = s.replace(Regex("\\s+"), " ").trim()

        // 去掉首尾的点和空格：某些系统不允许文件夹以点开头
        s = s.trim('.', ' ')

        if (s.isEmpty()) return "未命名"

        // 按字符截断。
        // 注意：Kotlin 的 take() 是按 UTF-16 code unit 切的，
        // 直接切会把 emoji（代理对）劈成半个字符，生成乱码文件名。
        // 切完检查一下末尾是不是落单的高代理，是的话去掉。
        if (s.length > MAX_TITLE_LEN) {
            s = s.take(MAX_TITLE_LEN)
            if (s.isNotEmpty() && s.last().isHighSurrogate()) {
                s = s.dropLast(1)
            }
            s = s.trim()
        }
        return s.ifEmpty { "未命名" }
    }
}
