package com.mindisle.app.data.backup

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 极简 OSS 客户端，只做备份需要的四件事：
 * [head] 查大小/是否可追加、[put] 上传不可变对象、[append] 追加、[getTail] 读尾部。
 *
 * ## 为什么不引入官方 SDK
 * 官方 SDK 会把 okhttp/okio 的版本钉死，与本项目已用的 okhttp 4.12 冲突；
 * 而这里只需要 4 个 HTTP 调用，自实现 V4 签名（见 [OssSigner]）反而更可控。
 *
 * ## 线程模型
 * 所有方法都是阻塞的，调用方必须在 IO 线程或协程里使用。
 * 内部单例 client 复用连接池，避免每次备份都重新握手。
 */
class OssClient(
    private val config: OssConfig,
) {
    private val client: OkHttpClient = sharedClient

    /** 结果：要么成功带数据，要么失败带原因。调用方决定是否重试。 */
    sealed interface Result<out T> {
        data class Ok<T>(val value: T) : Result<T>
        /** 可重试（网络、5xx、429） */
        data class Retryable(val reason: String, val code: Int = 0) : Result<Nothing>
        /** 不可重试（403 签名错、404 配置错），继续重试也没用 */
        data class Fatal(val reason: String, val code: Int = 0) : Result<Nothing>
    }

    /** HEAD 结果 */
    data class HeadInfo(
        val exists: Boolean,
        val size: Long,
        /** 是否 Appendable 类型；false 时不能再追加，只能覆盖 */
        val appendable: Boolean,
    )

    // ---------------------------------------------------------------- HEAD

    /**
     * 查对象状态。备份前必须调用：**以 OSS 的真实 size 作为 position**，
     * 绝不信任本地水位——「上次写成功但响应丢了」时本地水位会偏小，
     * 用它追加必然 409。
     */
    fun head(objectKey: String): Result<HeadInfo> {
        val url = "${config.endpointUrl}/${OssSigner.uriEncode(objectKey, isPath = true)}"
        val signed = OssSigner.sign(
            method = "HEAD",
            bucket = config.bucket,
            objectKey = objectKey,
            region = config.region,
            ak = config.ak,
            sk = config.sk,
        )
        val req = Request.Builder()
            .url(url)
            .head()
            .header("Authorization", signed.authorization)
            .header("x-oss-date", signed.xOssDate)
            .header("x-oss-content-sha256", signed.xOssContentSha256)
            .build()

        return runCatching {
            client.newCall(req).execute().use { resp ->
                when {
                    resp.isSuccessful -> Result.Ok(
                        HeadInfo(
                            exists = true,
                            size = resp.header("Content-Length")?.toLongOrNull() ?: 0L,
                            appendable = resp.header("x-oss-object-type")
                                ?.equals("Appendable", ignoreCase = true) == true,
                        )
                    )
                    resp.code == 404 -> Result.Ok(HeadInfo(false, 0L, true))
                    else -> classify(resp.code, resp.body?.string().orEmpty())
                }
            }
        }.getOrElse { e -> networkFailure(e) }
    }

    // ---------------------------------------------------------------- PUT

    /**
     * 上传一个**不可变**对象（图片、APK 这类）。
     * 用 sha256 做 key，所以重复上传同一份内容天然幂等。
     */
    fun put(
        objectKey: String,
        bytes: ByteArray,
        contentType: String,
    ): Result<Unit> {
        val url = "${config.endpointUrl}/${OssSigner.uriEncode(objectKey, isPath = true)}"
        val signed = OssSigner.sign(
            method = "PUT",
            bucket = config.bucket,
            objectKey = objectKey,
            region = config.region,
            ak = config.ak,
            sk = config.sk,
            contentType = contentType,
        )
        val body = bytes.toRequestBody(contentType.toMediaType())
        val req = Request.Builder()
            .url(url)
            .put(body)
            .header("Authorization", signed.authorization)
            .header("x-oss-date", signed.xOssDate)
            .header("x-oss-content-sha256", signed.xOssContentSha256)
            .build()

        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) Result.Ok(Unit)
                else classify(resp.code, resp.body?.string().orEmpty())
            }
        }.getOrElse { e -> networkFailure(e) }
    }

    // ---------------------------------------------------------------- APPEND

    /**
     * 追加写。`position` 必须**精确等于**对象当前字节数，否则 409。
     *
     * 409 时 OSS 会在响应头 `x-oss-next-append-position` 里给出正确值，
     * 这里自动用它重试一次——这样即使本地算错了也能自愈。
     */
    fun append(
        objectKey: String,
        startPosition: Long,
        bytes: ByteArray,
        contentType: String = "application/x-ndjson; charset=utf-8",
    ): Result<Long> {
        var position = startPosition
        var lastFailure: Result<Nothing>? = null

        // 最多两次：第一次可能因本地水位偏差 409，用 OSS 返回的正确 position 再来一次
        repeat(2) { attempt ->
            val subresource = "append&position=$position"
            val signed = OssSigner.sign(
                method = "POST",
                bucket = config.bucket,
                objectKey = objectKey,
                region = config.region,
                ak = config.ak,
                sk = config.sk,
                subresource = subresource,
                contentType = contentType,
            )
            val url = "${config.endpointUrl}/${OssSigner.uriEncode(objectKey, isPath = true)}?$subresource"
            val body: RequestBody = bytes.toRequestBody(contentType.toMediaType())
            val req = Request.Builder()
                .url(url)
                .post(body)
                .header("Authorization", signed.authorization)
                .header("x-oss-date", signed.xOssDate)
                .header("x-oss-content-sha256", signed.xOssContentSha256)
                .build()

            val outcome = runCatching {
                client.newCall(req).execute().use { resp ->
                    val next = resp.header("x-oss-next-append-position")?.toLongOrNull()
                    when {
                        resp.isSuccessful -> Result.Ok(next ?: (position + bytes.size))
                        resp.code == 409 && next != null && attempt == 0 -> {
                            // 交给下一轮用正确 position 重试
                            lastFailure = Result.Retryable("position 不匹配，按 OSS 返回值重试", 409)
                            position = next
                            null
                        }
                        else -> classify(resp.code, resp.body?.string().orEmpty())
                    }
                }
            }.getOrElse { e -> networkFailure(e) }

            if (outcome != null) return outcome
        }
        return lastFailure ?: Result.Fatal("追加重试后仍然失败")
    }

    // ---------------------------------------------------------------- GET

    /**
     * 读对象尾部若干字节，用于「本地水位丢失后反查已备份到哪」。
     * 对象不存在时返回空串。
     */
    fun getTail(objectKey: String, bytes: Int = 8192): Result<String> {
        val head = head(objectKey)
        if (head is Result.Fatal) return head
        if (head is Result.Retryable) return head
        val info = (head as Result.Ok).value
        if (!info.exists || info.size == 0L) return Result.Ok("")

        val start = (info.size - bytes).coerceAtLeast(0)
        val signed = OssSigner.sign(
            method = "GET",
            bucket = config.bucket,
            objectKey = objectKey,
            region = config.region,
            ak = config.ak,
            sk = config.sk,
        )
        val url = "${config.endpointUrl}/${OssSigner.uriEncode(objectKey, isPath = true)}"
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Range", "bytes=$start-${info.size - 1}")
            .header("Authorization", signed.authorization)
            .header("x-oss-date", signed.xOssDate)
            .header("x-oss-content-sha256", signed.xOssContentSha256)
            .build()

        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful || resp.code == 206) {
                    Result.Ok(resp.body?.string().orEmpty())
                } else {
                    classify(resp.code, resp.body?.string().orEmpty())
                }
            }
        }.getOrElse { e -> networkFailure(e) }
    }

    /**
     * 连通性测试。
     *
     * 用 **PUT 一个几十字节的探针对象** 而不是 HEAD：备份对桶只需要 `oss:PutObject`
     * 权限（写不读），如果 RAM 子账号按最小权限配成只允许 PutObject，
     * HEAD 会返回 403，导致测试按钮误报「鉴权失败」。
     * 用 PUT 探测，验证的正好是备份真正会用到的那条权限。
     *
     * 探针对象很小，费用可忽略；失败也不影响任何真实数据。
     */
    fun ping(): Result<Unit> {
        val key = "${config.prefix.trimEnd('/')}/.probe"
        val body = """{"t":"probe","ts":${System.currentTimeMillis()}}"""
            .toByteArray(Charsets.UTF_8)
        return when (val r = put(key, body, "application/json")) {
            is Result.Ok -> Result.Ok(Unit)
            is Result.Fatal -> r
            is Result.Retryable -> r
        }
    }

    // ---------------------------------------------------------------- 错误归类

    private fun classify(code: Int, body: String): Result<Nothing> {
        val snippet = body.take(300).replace("\n", " ")
        return when {
            // 鉴权/签名/权限：重试无意义
            code == 403 || code == 401 -> Result.Fatal(
                "鉴权失败（HTTP $code）。检查 AK/SK、Region 与桶的读写权限。$snippet", code
            )
            // 配置错：桶不存在或 endpoint 不匹配
            code == 404 -> Result.Fatal("桶或对象路径不存在（HTTP 404）。检查桶名与 Endpoint。$snippet", code)
            // 限流/服务端：可重试
            code == 429 -> Result.Retryable("被限流（HTTP 429）", code)
            code in 500..599 -> Result.Retryable("OSS 服务端异常（HTTP $code）", code)
            // 400 多为参数问题，重试也没用
            code == 400 -> Result.Fatal("请求参数有误（HTTP 400）。$snippet", code)
            else -> Result.Retryable("请求失败（HTTP $code）。$snippet", code)
        }
    }

    private fun networkFailure(e: Throwable): Result<Nothing> {
        val msg = e.message.orEmpty()
        // 明确的配置错误不该重试
        return if (e is IOException) {
            Result.Retryable("网络异常：${msg.ifBlank { e.javaClass.simpleName }}")
        } else {
            Result.Fatal("请求异常：${msg.ifBlank { e.javaClass.simpleName }}")
        }
    }

    companion object {
        /** 全局单例：复用连接池与 TLS 会话，备份这种低频小请求最需要省握手 */
        private val sharedClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}

/**
 * 一次备份所需的连接参数。AK/SK 由调用方从加密存储里解出来传入，
 * 本类不持有任何持久化凭证。
 */
data class OssConfig(
    val bucket: String,
    val region: String,
    val endpoint: String,
    val ak: String,
    val sk: String,
    /** 对象前缀，默认 backup */
    val prefix: String = "backup",
) {
    /**
     * 统一成 `https://{bucket}.{endpoint}`。
     * 允许用户只填 `oss-cn-shanghai.aliyuncs.com`，也容忍误粘的协议头与尾部斜杠。
     */
    val endpointUrl: String
        get() {
            val host = endpoint.trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .trimEnd('/')
            // 已经带了 bucket 子域就不重复拼
            return if (host.startsWith("$bucket.")) "https://$host"
            else "https://$bucket.$host"
        }
}
