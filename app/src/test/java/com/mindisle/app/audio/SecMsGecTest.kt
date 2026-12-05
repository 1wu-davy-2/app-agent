package com.mindisle.app.audio

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Sec-MS-GEC v2 令牌回归测试。
 *
 * 参考值由 edge-tts 7.4.2 的 drm.generate_sec_ms_gec_v2() 生成，
 * 用于确认 Kotlin 移植与官方 Python 实现逐位一致。
 *
 * **请勿删除本测试**：若某天握手 403，先跑它——
 *  - 测试通过 → 说明算法没变，问题在网络或其他请求头
 *  - 测试失败 → 说明微软改了算法，需重新对照 drm.py 移植
 */
class SecMsGecTest {

    @Test
    fun `matches official implementation for fixed timestamps`() {
        // (unix 秒, edge-tts 官方输出)
        val cases = listOf(
            1764892800.0 to "F8CA5259CB94B623-E11BA700E3FE349234FFF9B57F23FB498E0EEBF21F9986674EB6AD393BD30103",
            1764893100.0 to "4A7FE9F54E96C592-F668FD24EAB0C718E4E37A9DF15A115B687BCBD2124A4DF2A732C690FBDEF53D",
            1764893400.0 to "5B6AED6A6C865B82-9225282B27534D1C717BFBC673A5BE24B04EA54208F77BA16C080BA14C752053",
            1700000000.0 to "2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2",
            1800000000.0 to "99E54519B490BE5C-E162DB0977FBDCB9B86DD8148BF1BCDC3C0303176CE39852A42B415935C20654",
        )
        for ((ts, expected) in cases) {
            assertEquals("timestamp=$ts", expected, SecMsGec.generate(ts))
        }
    }

    @Test
    fun `token format is cs64 dash sha256`() {
        val token = SecMsGec.generate()
        val parts = token.split("-")
        assertEquals(2, parts.size)
        assertEquals(16, parts[0].length)
        assertEquals(64, parts[1].length)
        assert(parts[0].all { it in "0123456789ABCDEF" })
        assert(parts[1].all { it in "0123456789ABCDEF" })
    }

    @Test
    fun `timestamp is floored to 5 minute window`() {
        // 同一 5 分钟窗口内的不同时刻应产生相同令牌
        val a = SecMsGec.generate(1764892800.0)
        val b = SecMsGec.generate(1764892800.0 + 299)
        assertEquals(a, b)
        // 跨窗口应不同
        val c = SecMsGec.generate(1764892800.0 + 300)
        assert(a != c)
    }
}
