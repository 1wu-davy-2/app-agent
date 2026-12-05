package com.mindisle.app.data.backup

import android.content.Context
import android.provider.Settings
import java.security.MessageDigest

/**
 * 设备标识：用于在 OSS 上把两台手机的备份彻底隔开，永不同名覆盖。
 *
 * ## 为什么用 ANDROID_ID 而不是自生成 UUID
 * 自生成 UUID 存在 DataStore 里，**卸载重装就变了**，备份会被拆成两个目录，
 * 每重装一次就多一份历史，反而更容易乱。
 *
 * `Settings.Secure.ANDROID_ID` 在 Android 8+ 的语义是「按 App 签名 + 用户」隔离，
 * 卸载重装**保持不变**（恢复出厂或换签名才变）。两台手机装同一个 APK，
 * 签名相同，各自拿到稳定且互不相同的值。
 *
 * ## 为什么要哈希
 * 直接把 ANDROID_ID 明文当目录名，等于把设备指纹写进了云存储的对象路径
 * （会出现在访问日志、URL、账单明细里）。取 sha256 前 8 位既够区分，
 * 又不泄露原始值。碰撞概率：同一个人两台手机撞上 8 位十六进制的概率约 1/43 亿。
 */
object DeviceId {

    /** 形如 `dev_7f3a91c2`，稳定且不可逆 */
    fun folder(context: Context): String = "dev_" + raw(context)

    private fun raw(context: Context): String {
        val androidId = runCatching {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ANDROID_ID
            )
        }.getOrNull().orEmpty()

        // 极少数机型会返回 null 或全 0，退化成「机型 + 序列」的哈希，
        // 保证至少不是空串导致所有设备挤进同一个目录
        val seed = if (androidId.isBlank() || androidId.all { it == '0' }) {
            "${android.os.Build.MANUFACTURER}|${android.os.Build.MODEL}|${android.os.Build.FINGERPRINT}"
        } else {
            androidId
        }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(seed.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return hash.take(8)
    }

    /** 给用户看的可读名，用于在设置页确认「当前是哪台设备」 */
    fun displayName(): String {
        val brand = android.os.Build.BRAND.orEmpty()
            .replaceFirstChar { it.uppercase() }
        val model = android.os.Build.MODEL.orEmpty()
        return "$brand $model".trim().ifBlank { "Android" }
    }
}
