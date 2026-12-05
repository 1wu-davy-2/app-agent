package com.mindisle.app.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 检查 GitHub Release 是否有新版本。
 *
 * ## 版本比较规则
 *
 * CI 打的 tag 形如 `v1.1.1-build.21`，所以不能直接比 versionName
 * （1.1.1 一直没变过，build 号才是真正递增的）。
 *
 * 比较顺序：
 * 1. 先比 versionName 的语义版本（1.1.2 > 1.1.1）
 * 2. 相同则比 build 号（build.21 > build.20）
 *
 * ## 为什么用浏览器下载而不是应用内
 *
 * 应用内直接装 APK 需要 REQUEST_INSTALL_PACKAGES 权限 + FileProvider，
 * 而且用户还得去系统设置里授权「未知来源」，流程反而更长。
 * 跳浏览器让系统下载器处理，用户点开通知即可安装，体验更顺。
 */
class UpdateChecker {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Release(
        /** tag，如 v1.1.1-build.21 */
        val tag: String,
        /** 版本名，如 1.1.1 */
        val versionName: String,
        /** 构建号，如 21。解析不出来为 0 */
        val buildNumber: Int,
        /** 发布说明 */
        val notes: String,
        /** APK 下载地址（优先取 release 里的 asset） */
        val downloadUrl: String,
        /** 发布时间戳 */
        val publishedAt: Long,
    )

    /**
     * 查询最新版本。
     *
     * @param repo 形如 `1wu-davy-2/app-agent`
     * @return 最新 release；网络或解析失败返回 null（静默，不打扰用户）
     */
    suspend fun latest(repo: String): Release? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "MindIsle-Android")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val text = resp.body?.string().orEmpty()
                parse(text, repo)
            }
        }.getOrNull()
    }

    private fun parse(text: String, repo: String): Release? {
        val o = json.parseToJsonElement(text).jsonObject
        val tag = o["tag_name"]?.jsonPrimitive?.contentOrNull ?: return null
        val body = o["body"]?.jsonPrimitive?.contentOrNull.orEmpty()

        // tag: v1.1.1-build.21
        val versionName = Regex("""v?([\d.]+)""").find(tag)
            ?.groupValues?.getOrNull(1) ?: "0.0.0"
        val buildNumber = Regex("""build\.(\d+)""").find(tag)
            ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0

        // 优先用 release 里挂的 APK asset（浏览器打开即下载）
        val assets = o["assets"] as? kotlinx.serialization.json.JsonArray
        val apkUrl = assets?.firstOrNull { el ->
            val a = el as? JsonObject ?: return@firstOrNull false
            a["name"]?.jsonPrimitive?.contentOrNull?.endsWith(".apk", true) == true
        }?.let { el ->
            // 用 as? 而不是 .jsonObject：后者在类型不符时会抛异常，
            // 直接让整个 parse 失败（弹窗都不出现），比拿不到直链更糟
            (el as? JsonObject)?.get("browser_download_url")
                ?.jsonPrimitive?.contentOrNull
        }

        // ## 为什么要多一层兜底
        //
        // 用户反馈点「去下载」跳到了 Release 页面（releases/tag/xxx），
        // 还得再手动点一次 Assets 里的文件才真正开始下载。
        // 说明那次 assets 解析没拿到直链，退回了 html_url。
        //
        // 所以这里加一条确定性的拼装：GitHub 的下载路径是固定格式
        //   releases/download/{tag}/{assetName}
        // 只要知道 tag 和文件名就能拼出来，不依赖 API 返回的 assets 结构。
        // 这样即使 assets 字段缺失/解析失败，也能直达下载。
        //
        // 最后才回退 html_url：那是 Release 页面，需要用户再点一次，
        // 属于「有总比没有好」的兜底。
        val downloadUrl = apkUrl
            ?: "https://github.com/$repo/releases/download/$tag/$APK_NAME"
                .takeIf { tag.isNotBlank() }
            ?: o["html_url"]?.jsonPrimitive?.contentOrNull
            ?: return null

        return Release(
            tag = tag,
            versionName = versionName,
            buildNumber = buildNumber,
            notes = body,
            downloadUrl = downloadUrl,
            publishedAt = 0L,
        )
    }

    companion object {
        /** 应用所在仓库 */
        const val REPO = "1wu-davy-2/app-agent"

        /** CI 产出的 APK 文件名（见 .github/workflows/build.yml 的 out/ 命名） */
        const val APK_NAME = "MindIsle-debug.apk"

        /**
         * 判断是否有新版。
         *
         * @param curVersion 当前 versionName，如 1.1.1
         * @param curBuild 当前 build 号（见 BuildConfig 里的注入）
         */
        fun isNewer(
            latest: Release,
            curVersion: String,
            curBuild: Int,
        ): Boolean {
            val cmp = compareVersion(latest.versionName, curVersion)
            if (cmp != 0) return cmp > 0
            return latest.buildNumber > curBuild
        }

        /** 语义版本比较：a > b 返回 1，相等 0，小于 -1 */
        private fun compareVersion(a: String, b: String): Int {
            val pa = a.split(".").mapNotNull { it.toIntOrNull() }
            val pb = b.split(".").mapNotNull { it.toIntOrNull() }
            val n = maxOf(pa.size, pb.size)
            for (i in 0 until n) {
                val x = pa.getOrElse(i) { 0 }
                val y = pb.getOrElse(i) { 0 }
                if (x != y) return if (x > y) 1 else -1
            }
            return 0
        }
    }
}

/** 用系统浏览器打开下载页 */
fun openInBrowser(context: Context, url: String) {
    runCatching {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(i)
    }
}
