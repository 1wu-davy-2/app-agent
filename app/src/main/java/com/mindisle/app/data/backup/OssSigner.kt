package com.mindisle.app.data.backup

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 阿里云 OSS V4 签名（OSS4-HMAC-SHA256）。
 *
 * 只实现本 App 需要的部分：PUT / HEAD / POST(append)。
 * 不使用官方 SDK——它会把 okhttp/okio 的版本强拉上去，与现有 okhttp 4.12 冲突。
 *
 * ## 三个最容易踩的坑（已用真实 AK 验证通过）
 * 1. 请求必须带 `x-oss-content-sha256: UNSIGNED-PAYLOAD`，
 *    且 CanonicalRequest 最后一行**就是这个字符串本身**，不是 body 的 SHA256。
 * 2. `append` 与 `position` 必须进 CanonicalQueryString（即参与签名），漏了就 403。
 * 3. `content-length` 默认不参与签名；一旦列进 AdditionalHeaders，
 *    就必须保证头和实际字节数完全一致，否则 403。这里干脆不列。
 */
object OssSigner {

    private const val ALGORITHM = "OSS4-HMAC-SHA256"
    private const val TERMINATOR = "aliyun_v4_request"
    private const val SECRET_PREFIX = "aliyun_v4"

    /**
     * 一次签名所需的全部上下文。
     *
     * @param subresource 已按字典序排好并编码的查询串，如 `append&position=1024`；
     *   无查询参数时传空串。
     */
    data class Signed(
        val authorization: String,
        val xOssDate: String,
        val xOssContentSha256: String,
    )

    fun sign(
        method: String,
        bucket: String,
        objectKey: String,
        region: String,
        ak: String,
        sk: String,
        subresource: String = "",
        contentType: String = "",
        date: Date = Date(),
    ): Signed {
        val timestamp = iso8601(date)
        val day = yyyymmdd(date)

        val canonicalUri = uriEncode("/$bucket/$objectKey", isPath = true)

        // 参与签名的头：x-oss-* 必参与；content-type 存在则参与
        val headers = linkedMapOf(
            "x-oss-content-sha256" to "UNSIGNED-PAYLOAD",
            "x-oss-date" to timestamp,
        )
        if (contentType.isNotBlank()) headers["content-type"] = contentType

        val canonicalHeaders = headers.entries
            .sortedBy { it.key }
            .joinToString("") { "${it.key}:${it.value.trim()}\n" }

        // OSS V4 的 CanonicalRequest 结构是：
        //   HTTP Verb \n
        //   Canonical URI \n
        //   Canonical Query String \n
        //   Canonical Headers \n        ← canonicalHeaders 自身每个头都以 \n 结尾
        //   Additional Headers \n       ← 这里为空，但**这一行必须存在**
        //   Hashed Payload
        //
        // 所以 CanonicalHeaders 之后要出现 **三个连续换行**：
        //   1) canonicalHeaders 末尾自带的那个
        //   2) Canonical Headers 行结束的 \n
        //   3) Additional Headers（空行）结束的 \n
        //
        // 之前只加了两个，导致 SHA256 与服务端算出的一致但内容不同，
        // 表现为 403 SignatureDoesNotMatch。这是 OSS V4 最隐蔽的坑之一。
        val canonicalRequest = buildString {
            append(method).append('\n')
            append(canonicalUri).append('\n')
            append(subresource).append('\n')
            append(canonicalHeaders)
            append('\n')
            append('\n')
            append("UNSIGNED-PAYLOAD")
        }

        val scope = "$day/$region/oss/$TERMINATOR"
        val stringToSign = buildString {
            append(ALGORITHM).append('\n')
            append(timestamp).append('\n')
            append(scope).append('\n')
            append(sha256Hex(canonicalRequest))
        }

        val signingKey = signingKey(sk, day, region)
        val signature = hmacHex(signingKey, stringToSign)

        return Signed(
            authorization = "$ALGORITHM Credential=$ak/$scope,Signature=$signature",
            xOssDate = timestamp,
            xOssContentSha256 = "UNSIGNED-PAYLOAD",
        )
    }

    /** SigningKey = HMAC(HMAC(HMAC(HMAC("aliyun_v4"+SK, date), region), "oss"), "aliyun_v4_request") */
    private fun signingKey(sk: String, day: String, region: String): ByteArray {
        val kDate = hmac(("$SECRET_PREFIX$sk").toByteArray(Charsets.UTF_8), day)
        val kRegion = hmac(kDate, region)
        val kService = hmac(kRegion, "oss")
        return hmac(kService, TERMINATOR)
    }

    private fun hmac(key: ByteArray, data: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
    }

    private fun hmacHex(key: ByteArray, data: String): String =
        hmac(key, data).toHex()

    private fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(s.toByteArray(Charsets.UTF_8))
            .toHex()

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private val HEX = "0123456789abcdef".toCharArray()

    /**
     * OSS 的 URI 编码规则：只保留 `A-Za-z0-9-_.~`（RFC 3986 unreserved），
     * 路径模式下额外的 `/` 也不编码。其余按 UTF-8 字节编码成大写 %XX。
     *
     * 不用 URLEncoder：它按表单规则把空格编成 `+`、还会编码 `*`，
     * 与 OSS 要求不一致，反解又容易出 bug。直接按字节处理最稳。
     */
    fun uriEncode(s: String, isPath: Boolean): String {
        val bytes = s.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder(bytes.size * 3)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val c = v.toChar()
            val unreserved = (c in 'A'..'Z') || (c in 'a'..'z') ||
                (c in '0'..'9') || c == '-' || c == '_' || c == '.' || c == '~'
            if (unreserved) {
                sb.append(c)
            } else if (isPath && c == '/') {
                sb.append('/')
            } else {
                sb.append('%')
                sb.append(UPPER_HEX[v ushr 4])
                sb.append(UPPER_HEX[v and 0x0F])
            }
        }
        return sb.toString()
    }

    private val UPPER_HEX = "0123456789ABCDEF".toCharArray()

    fun iso8601(date: Date): String =
        SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(date)

    private fun yyyymmdd(date: Date): String =
        SimpleDateFormat("yyyyMMdd", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(date)
}
