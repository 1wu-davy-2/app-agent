package com.mindisle.app.data.secure

import android.util.Base64
import com.mindisle.app.BuildConfig
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 解密构建期内置的 OSS 凭证。
 *
 * ## 背景
 *
 * 之前 AK/SK 是明文写进 BuildConfig 的，而 APK 公开发布在 GitHub Releases，
 * 任何人 `strings classes.dex | grep LTAI` 就能拿到密钥（实测可行）。
 *
 * 现在构建期用 AES-GCM 加密，BuildConfig 里只有密文
 * （[BuildConfig.OSS_AK_ENC] / [BuildConfig.OSS_SK_ENC]），
 * 运行时用同样的口令派生密钥解开。
 *
 * ## 安全边界（必须清楚）
 *
 * 这不是密码学意义上的安全存储：口令写死在源码里，
 * 逆向者通过动态调试仍可拿到明文。它解决的是更现实的问题——
 *
 * - 密文**不能直接**拿去调阿里云 API，误用/转卖成本高
 * - 防住「下载 APK 后一条 grep 就拿到」这种零成本泄露
 * - 不会因为 GitHub 上有人扒包就立刻被盗刷
 *
 * 真正的防护应该是 RAM 子账号 + 最小权限 + 定期轮换，
 * 这一层只是把它们叠加起来。
 */
object BuiltInSecrets {

    /** 与 build.gradle.kts 里 sealSecret() 保持完全一致 */
    private const val PASSPHRASE = "MindIsle#2026#OSS#Seal"
    private const val SALT = "mindisle::oss::v1"

    /** 是否内置了凭证（构建期判断） */
    val hasCredentials: Boolean
        get() = runCatching { BuildConfig.HAS_BUILT_IN_OSS }.getOrDefault(false)

    /** 解出 AccessKeyId；未内置或解密失败返回空串 */
    val accessKeyId: String
        get() = runCatching { unseal(BuildConfig.OSS_AK_ENC) }.getOrDefault("")

    /** 解出 AccessKeySecret；未内置或解密失败返回空串 */
    val accessKeySecret: String
        get() = runCatching { unseal(BuildConfig.OSS_SK_ENC) }.getOrDefault("")

    private fun unseal(enc: String): String {
        if (enc.isBlank() || !enc.contains(':')) return ""
        return runCatching {
            val (ivB64, ctB64) = enc.split(":", limit = 2)
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val ct = Base64.decode(ctB64, Base64.NO_WRAP)

            val md = java.security.MessageDigest.getInstance("SHA-256")
            val keyBytes = md.digest((SALT + PASSPHRASE).toByteArray(Charsets.UTF_8))
            val keySpec = SecretKeySpec(keyBytes, "AES")

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrDefault("")
    }
}
