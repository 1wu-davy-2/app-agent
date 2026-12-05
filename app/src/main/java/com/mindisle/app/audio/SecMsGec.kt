package com.mindisle.app.audio

/**
 * Edge 朗读接口的 Sec-MS-GEC v2 令牌生成。
 *
 * ## 这是什么
 *
 * 微软 Edge「大声朗读」的 WebSocket 接口要求 URL 带上 `Sec-MS-GEC` 参数做反爬校验。
 * 2026-10 之后微软把它从 v1（纯 SHA256）换成了 v2：**双哈希 + 定制混淆**，
 * 输出格式为 `<16位CS64>-<64位SHA256>`。
 *
 * ## 为什么代码这么怪
 *
 * 这不是标准的密码学实现。微软刻意在 SHA-256 里改了轮常量、插入 CS64 混合运算、
 * 大量使用 16 位循环移位，目的就是让第三方无法用现成库算出来。
 * 下面的实现是照 edge-tts 的 drm.py 逐行等价移植，**位运算不能随意简化**，
 * 改一个常量就会全盘失效。
 *
 * ## 维护提示
 *
 * 若某天握手返回 403，说明微软又改了算法。届时对照 edge-tts 的 drm.py 重新移植，
 * 并同步更新 [SEC_MS_GEC_VERSION]。**请勿删除单元测试**，它是唯一能快速定位
 * "是我改错了还是微软改了"的手段。
 */
internal object SecMsGec {

    // 与 edge-tts constants.py 保持一致
    private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    const val SEC_MS_GEC_VERSION = "2-143.0.3650.75"

    private const val WIN_EPOCH = 11644473600.0
    private const val S_TO_NS = 1e9

    private const val U32 = 0xFFFFFFFFL
    private const val U32_MASK = 0xFFFFFFFFL

    private val SHA256_INITIAL = intArrayOf(
        1779033703, -1150833019, 1013904242, -1521486534,
        1359893119, -1694144372, 528734635, 1541459225,
    )

    private val SHA256_STATE = intArrayOf(
        -39862622, -1859896089, -1102475116, -852615670,
        1811967817, 79508907, -21977116, 66059218,
    )

    private val SHA256_SCHEDULE = intArrayOf(
        -349913186, 358115615, -1597989150, 217723578,
        -1507660148, -774007663, -1059248736, -102298954,
        -255650445, 1884868174, 1904797190, 15051571,
        -765939616, 1920361828,
    )

    private val SHA256_ROUND_CONSTANTS = intArrayOf(
        1116352408, 1899447441, -1245643825, -373957723,
        961987163, 1508970993, -1841331548, -1424204075,
        -670586216, 310598401, 607225278, 1426881987,
        1925078388, -2132889090, -1680079193, -1046744716,
        -459576895, -272742522, 264347078, 604807628,
        770255983, 1249150122, 1555081692, 1996064986,
        -1740746414, -1473132947, -1341970488, -1084653625,
        -958395405, -710438585, 113926993, 338241895,
        666307205, 773529912, 1294757372, 1396182291,
        1695183700, 1986661051, -2117940946, -1838011259,
        -1564481375, -1474664885, -1035236496, -949202525,
        -778901479, -694614492, -200395387, 275423344,
        430227734, 506948616, 659060556, 883997877,
        958139571, 1322822218, 1537002063, 1747873779,
        1955562222, 2024104815, -2067236844, -1933114872,
        -1866530822, -1538233109, -1090935817, -965641998,
    )

    private const val SHA256_ADJUSTMENT = -908327257
    private const val SHA256_SIGMA0_ADJUSTMENT = 94112640
    private const val SHA256_SIGMA1_ADJUSTMENT = 758464

    /** CS64 系数表：(coefficient, offset) 共 14 组 */
    private val CS64_COEFFICIENTS = arrayOf(
        intArrayOf(-399601231, -1289289520),
        intArrayOf(1155409094, -1998588643),
        intArrayOf(1005282748, 693190712),
        intArrayOf(-929277645, -1289172001),
        intArrayOf(-1927364079, -737823531),
        intArrayOf(827258325, 652566332),
        intArrayOf(-383479375, 1618477510),
        intArrayOf(-257574443, -2102214149),
        intArrayOf(101076211, -95312934),
        intArrayOf(-629540256, 545047652),
        intArrayOf(-1093532320, 1010595059),
        intArrayOf(-1980118536, -758035615),
        intArrayOf(905590982, -1157324095),
        intArrayOf(-884350010, -983408281),
    )
    private const val CS64_FACTOR = -2104936141
    private const val CS64_ADJUSTMENT0 = -218559718
    private const val CS64_ADJUSTMENT1 = 186253312

    // ---------------------------------------------------------------- 公共入口

    /**
     * 生成 Sec-MS-GEC v2 令牌。
     * @param unixTimestamp 传入时用于测试；null 则取当前时间
     */
    fun generate(unixTimestamp: Double? = null): String {
        var ticks = unixTimestamp ?: (System.currentTimeMillis() / 1000.0)
        ticks += WIN_EPOCH
        ticks -= ticks % 300
        ticks *= S_TO_NS / 100
        val raw = "${"%.0f".format(ticks)}$TRUSTED_CLIENT_TOKEN"
        val (cs64, sha) = tokenHash(raw.toByteArray(Charsets.US_ASCII))
        return "$cs64-$sha"
    }

    // ---------------------------------------------------------------- 工具

    private fun rol16(v: Int): Int {
        val x = v and 0xFFFFFFFFL.toInt()
        return (((x shl 16) or (x ushr 16)) and 0xFFFFFFFFL.toInt())
    }

    /** 按小端 4 字节切分，奇数补零 */
    private fun wordsLe4Even(data: ByteArray): IntArray {
        val padded = if (data.size % 4 == 0) data
        else data + ByteArray(4 - data.size % 4)
        if (padded.isEmpty()) return IntArray(0)
        val n = padded.size / 4
        val words = IntArray(if (n % 2 == 1) n + 1 else n)
        for (i in 0 until n) {
            val o = i * 4
            words[i] = (padded[o].toInt() and 0xFF) or
                ((padded[o + 1].toInt() and 0xFF) shl 8) or
                ((padded[o + 2].toInt() and 0xFF) shl 16) or
                ((padded[o + 3].toInt() and 0xFF) shl 24)
        }
        return words
    }

    private fun sigma0(v: Int): Int =
        ((v ushr 7) xor (v shl 25) xor (v ushr 18) xor (v shl 14) xor (v ushr 3))

    private fun sigma1(v: Int): Int =
        ((v ushr 17) xor (v shl 15) xor (v ushr 19) xor (v shl 13) xor (v ushr 10))

    // ---------------------------------------------------------------- SHA-256 变体

    private fun sha256Rounds(state: IntArray, words: IntArray, firstRound: Int = 0): IntArray {
        var a = state[0]; var b = state[1]; var c = state[2]; var d = state[3]
        var e = state[4]; var f = state[5]; var g = state[6]; var h = state[7]

        val constants = if (firstRound == 14) BLOCK_CONSTANTS else SHA256_ROUND_CONSTANTS
        val aligned = minOf(64, ((firstRound + 7) / 8) * 8)

        // Python 用 (v * 0x100000001) >> n 模拟 ROTR(v, n) 的低 32 位。
        // JVM 上直接 rotateRight 更准确：Int 溢出天然等价 mod 2^32，
        // 而用 Long 相乘会在负数输入时符号扩展并溢出 64 位，导致结果错误。
        fun bsig0(x: Int) = Integer.rotateRight(x, 2) xor Integer.rotateRight(x, 13) xor Integer.rotateRight(x, 22)
        fun bsig1(x: Int) = Integer.rotateRight(x, 6) xor Integer.rotateRight(x, 11) xor Integer.rotateRight(x, 25)

        var i = firstRound
        while (i < aligned) {
            val t1 = h + bsig1(e) + (g xor (e and (f xor g))) + constants[i] + words[i]
            val t2 = bsig0(a) + ((a and b) or (c and (a or b)))
            h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
            i++
        }

        i = aligned
        while (i < 64) {
            var t1 = h + bsig1(e) + (g xor (e and (f xor g))) + constants[i] + words[i]
            d += t1
            h = t1 + bsig0(a) + ((a and b) or (c and (a or b)))

            t1 = g + bsig1(d) + (f xor (d and (e xor f))) + constants[i + 1] + words[i + 1]
            c += t1
            g = t1 + bsig0(h) + ((h and a) or (b and (h or a)))

            t1 = f + bsig1(c) + (e xor (c and (d xor e))) + constants[i + 2] + words[i + 2]
            b += t1
            f = t1 + bsig0(g) + ((g and h) or (a and (g or h)))

            t1 = e + bsig1(b) + (d xor (b and (c xor d))) + constants[i + 3] + words[i + 3]
            a += t1
            e = t1 + bsig0(f) + ((f and g) or (h and (f or g)))

            t1 = d + bsig1(a) + (c xor (a and (b xor c))) + constants[i + 4] + words[i + 4]
            h += t1
            d = t1 + bsig0(e) + ((e and f) or (g and (e or f)))

            t1 = c + bsig1(h) + (b xor (h and (a xor b))) + constants[i + 5] + words[i + 5]
            g += t1
            c = t1 + bsig0(d) + ((d and e) or (f and (d or e)))

            t1 = b + bsig1(g) + (a xor (g and (h xor a))) + constants[i + 6] + words[i + 6]
            f += t1
            b = t1 + bsig0(c) + ((c and d) or (e and (c or d)))

            t1 = a + bsig1(f) + (h xor (f and (g xor h))) + constants[i + 7] + words[i + 7]
            e += t1
            a = t1 + bsig0(b) + ((b and c) or (d and (b or c)))

            i += 8
        }
        return intArrayOf(a, b, c, d, e, f, g, h)
    }

    private val BLOCK_CONSTANTS: IntArray = run {
        val c = IntArray(64)
        System.arraycopy(SHA256_ROUND_CONSTANTS, 0, c, 0, 14)
        c[14] = SHA256_ADJUSTMENT
        System.arraycopy(SHA256_ROUND_CONSTANTS, 15, c, 15, 49)
        c
    }

    private fun expandSchedule(words: IntArray, firstWord: Int = 16) {
        for (i in firstWord until 64) {
            val x = words[i - 2]
            val y = words[i - 15]
            val s1 = (x ushr 17) xor (x shl 15) xor (x ushr 19) xor (x shl 13) xor (x ushr 10)
            val s0 = (y ushr 7) xor (y shl 25) xor (y ushr 18) xor (y shl 14) xor (y ushr 3)
            words[i] = s1 + words[i - 7] + s0 + words[i - 16]
        }
    }

    private fun sha256Init(data: ByteArray): IntArray {
        val words = IntArray(64)
        words[14] = ((data[0].toInt() and 0xFF) shl 16) or
            ((data[1].toInt() and 0xFF) shl 8) or
            (data[2].toInt() and 0xFF)
        words[15] = ((data[3].toInt() and 0xFF) shl 24) or
            ((data[4].toInt() and 0xFF) shl 16) or
            ((data[5].toInt() and 0xFF) shl 8) or
            (data[6].toInt() and 0xFF)

        for (idx in 16..29) {
            var value = SHA256_SCHEDULE[idx - 16]
            if (idx - 2 >= 14) {
                value += if (idx == 16) (sigma1(words[idx - 2]) xor SHA256_SIGMA1_ADJUSTMENT)
                else sigma1(words[idx - 2])
            }
            if (idx - 7 >= 14) value += words[idx - 7]
            if (idx - 15 >= 14) {
                value += if (idx == 29) (sigma0(words[idx - 15]) xor SHA256_SIGMA0_ADJUSTMENT)
                else sigma0(words[idx - 15])
            }
            words[idx] = value
        }
        words[30] = sigma1(words[28]) + words[23] + sigma0(words[15]) + words[14] +
            SHA256_ADJUSTMENT - SHA256_ROUND_CONSTANTS[14]

        expandSchedule(words, 31)
        val working = sha256Rounds(SHA256_STATE, words, 14)
        val out = IntArray(8)
        for (i in 0 until 8) out[i] = SHA256_INITIAL[i] + working[i]
        return out
    }

    private fun sha256Digest(data: ByteArray): ByteArray {
        require(data.size >= 7) { "Token salt must contain at least seven bytes" }
        val length = 57 + data.size
        val padded = ArrayList<Byte>()
        for (i in 7 until data.size) padded.add(data[i])
        padded.add(0x80.toByte())
        // 注意：Python 的 % 对负数返回非负值，Kotlin 的 % 保留被除数符号，
        // 这里必须用 floorMod，否则长度不足 64 的倍数会导致索引越界
        repeat(Math.floorMod(55 - length, 64)) { padded.add(0) }
        val bitLen = length.toLong() * 8
        for (s in 56 downTo 0 step 8) padded.add(((bitLen ushr s) and 0xFF).toByte())

        var state = sha256Init(data.copyOfRange(0, 7))
        var offset = 0
        while (offset < padded.size) {
            val words = IntArray(64)
            for (k in 0 until 16) {
                val o = offset + k * 4
                words[k] = ((padded[o].toInt() and 0xFF) shl 24) or
                    ((padded[o + 1].toInt() and 0xFF) shl 16) or
                    ((padded[o + 2].toInt() and 0xFF) shl 8) or
                    (padded[o + 3].toInt() and 0xFF)
            }
            expandSchedule(words)
            val working = sha256Rounds(state, words)
            for (i in 0 until 8) state[i] += working[i]
            offset += 64
        }
        val out = ByteArray(32)
        for (i in 0 until 8) {
            out[i * 4] = (state[i] ushr 24).toByte()
            out[i * 4 + 1] = (state[i] ushr 16).toByte()
            out[i * 4 + 2] = (state[i] ushr 8).toByte()
            out[i * 4 + 3] = state[i].toByte()
        }
        return out
    }

    // ---------------------------------------------------------------- CS64

    private fun cs64Digest(data: ByteArray, digest: ByteArray): IntArray {
        var keyA = (digest[0].toInt() and 0xFF) or
            ((digest[1].toInt() and 0xFF) shl 8) or
            ((digest[2].toInt() and 0xFF) shl 16) or
            ((digest[3].toInt() and 0xFF) shl 24)
        var keyB = (digest[4].toInt() and 0xFF) or
            ((digest[5].toInt() and 0xFF) shl 8) or
            ((digest[6].toInt() and 0xFF) shl 16) or
            ((digest[7].toInt() and 0xFF) shl 24)
        keyA = keyA or 1
        keyB = keyB or 1

        val factors = intArrayOf(keyA * CS64_FACTOR, keyB * CS64_FACTOR)

        val terms = ArrayList<Int>()
        val offsets = ArrayList<Int>()
        for (i in CS64_COEFFICIENTS.indices) {
            terms.add(CS64_COEFFICIENTS[i][0] * factors[i % 2])
        }
        for (c in CS64_COEFFICIENTS) offsets.add(c[1])

        val inputWords = wordsLe4Even(byteArrayOf(0) + data)
        for (idx in inputWords.indices) {
            val word = inputWords[idx]
            var term = word * (if (idx % 2 == 0) keyA else keyB)
            var offset = rol16(word) * (if (idx % 2 == 0) 0xEF0569FB.toInt() else 0xC31713DB.toInt())
            if (idx == 0) {
                term += CS64_ADJUSTMENT0 * factors[0]
                offset += CS64_ADJUSTMENT1
            }
            terms.add(term)
            offsets.add(offset)
        }

        var swapAcc = 0
        var swapLast = 0
        var state = 0
        var acc = 0
        var i = 0
        while (i < terms.size) {
            val x = terms[i]
            val y = terms[i + 1]

            var t = rol16(offsets[i] + x)
            var q = t * 0x76F50F34
            swapAcc += rol16(q) * 0xC3EFEA97.toInt() + q
            t = rol16(offsets[i + 1] + y)
            q = t * 0x1881CE3C
            swapLast = rol16(q) * 0x35BD1EC9 + q
            swapAcc += swapLast

            state = state * keyA + x
            state = rol16(state) * 0xCF98B111.toInt()
            state = rol16(state) * 0x87085B9F.toInt()
            state = rol16(state) * 0x12CEB96D
            state = rol16(state) * 0x257E1D83
            acc += state
            t = state * keyB + y
            t = rol16(t) * 0xA27416F5.toInt()
            t = rol16(t) * 0xD38396FF.toInt()
            state = rol16(rol16(t) * 0x7C932B89) * 0xBFA49F69.toInt()
            acc += state

            i += 2
        }
        return intArrayOf(swapLast xor state, swapAcc xor acc)
    }

    // ---------------------------------------------------------------- 汇总

    private fun tokenHash(data: ByteArray): Pair<String, String> {
        val digest = sha256Digest(data)
        val cs = cs64Digest(data, digest)
        val cs64Hex = buildString {
            for (w in cs) {
                val b = byteArrayOf(
                    (w and 0xFF).toByte(),
                    ((w ushr 8) and 0xFF).toByte(),
                    ((w ushr 16) and 0xFF).toByte(),
                    ((w ushr 24) and 0xFF).toByte(),
                )
                for (x in b) append("%02X".format(x.toInt() and 0xFF))
            }
        }
        val shaHex = digest.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
        return cs64Hex to shaHex
    }
}
