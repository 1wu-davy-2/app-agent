import java.util.Properties
import java.util.Base64
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}


/**
 * 读取内置的 OSS 备份凭证。
 *
 * 取值优先级（前面的覆盖后面的）：
 *   1. 环境变量 `MINDISLE_OSS_*`（CI 用 GitHub Secrets 注入，不会进仓库）
 *   2. `local.properties` 里的 `oss.*`（本机构建用，文件已被 .gitignore 忽略）
 *   3. 空字符串（App 内表现为「未内置」，需要用户在设置页手填）
 *
 * 这样源码里永远不出现真实的 AK/SK，仓库和构建日志也不会打印它们。
 */
fun ossProp(envKey: String, localKey: String): String {
    System.getenv(envKey)?.takeIf { it.isNotBlank() }?.let { return it }
    val f = rootProject.file("local.properties")
    if (!f.exists()) return ""
    return runCatching {
        // 注意：不能写 `java.util.Properties()`。
        // build.gradle.kts 里 `java` 被 Gradle 的 JavaPluginExtension 占用了，
        // 直接写 `java.xxx` 会解析到扩展而不是 JDK 包，报 Unresolved reference。
        // 用 import 引入类名来避开这个冲突。
        val props = Properties()
        f.inputStream().use { stream -> props.load(stream) }
        props.getProperty(localKey).orEmpty().trim()
    }.getOrDefault("")
}

val ossBucket = ossProp("MINDISLE_OSS_BUCKET", "oss.bucket")
val ossRegion = ossProp("MINDISLE_OSS_REGION", "oss.region").ifBlank { "cn-shanghai" }
val ossEndpoint = ossProp("MINDISLE_OSS_ENDPOINT", "oss.endpoint").ifBlank { "oss-cn-shanghai.aliyuncs.com" }
val ossAk = ossProp("MINDISLE_OSS_AK", "oss.ak")
val ossSk = ossProp("MINDISLE_OSS_SK", "oss.sk")

// ---------------------------------------------------------------- 固定签名
//
// ## 为什么需要这个
//
// 默认的 debug 签名是 Gradle 在**每台机器上各自随机生成**的：
// 本地 ~/.android/debug.keystore 一个，GitHub Actions 的 Ubuntu runner
// 每次又是另一个。两者证书不同，Android 会拒绝覆盖安装，提示
// 「安装包和已安装应用的签名不一致」，只能卸载重装——**卸载会清空所有数据**。
//
// 所以这里固定用一个 keystore：
//   1. 环境变量 MINDISLE_KEYSTORE_B64（CI 从 GitHub Secrets 注入，base64 编码）
//   2. local.properties 里的 keystore.path（本机构建）
//   3. 都没有 → 回退到默认 debug 签名（仅限纯本地开发，不能跨机覆盖安装）
//
// keystore 密码是 debug 级别（android/androiddebugkey），不是机密；
// 但为了不让它出现在仓库里，仍然通过 Secrets / local.properties 传递。

/**
 * 解析出固定签名用的 keystore **路径**（返回 String 而不是 File）。
 *
 * 为什么返回 String：build.gradle.kts 里 `java` 被 Gradle 的
 * JavaPluginExtension 占用，`java.io.File` 这种全限定名会解析失败，
 * 连 `import java.io.File` 都不行（`java.io` 里的 io 也被挡）。
 * 所以这里只处理路径字符串，交给 AGP 的 storeFile = file(路径) 去构造。
 */
val fixedKeystorePath: String? = run {
    // 1. CI：从 base64 还原到 build 目录
    val b64 = System.getenv("MINDISLE_KEYSTORE_B64").orEmpty()
    if (b64.isNotBlank()) {
        return@run runCatching {
            val out = layout.buildDirectory.file("mindisle.jks").get().asFile
            out.parentFile.mkdirs()
            out.writeBytes(Base64.getDecoder().decode(b64))
            out.absolutePath
        }.getOrNull()
    }
    // 2. 本地：local.properties 里显式指定的路径
    val p = ossProp("MINDISLE_KEYSTORE_PATH", "keystore.path")
    if (p.isNotBlank()) {
        val f = rootProject.file(p)
        if (f.exists()) return@run f.absolutePath
    }
    // 3. 回退：系统默认 debug keystore。
    //    它就是你手机上已装 App 的签名来源，用它构建可以覆盖安装不丢数据。
    val home = System.getProperty("user.home").orEmpty()
    if (home.isNotBlank()) {
        val f = rootProject.file("$home/.android/debug.keystore")
        if (f.exists()) return@run f.absolutePath
    }
    null
}

val keystorePassword = System.getenv("MINDISLE_KEYSTORE_PASS")
    ?: ossProp("MINDISLE_KEYSTORE_PASS", "keystore.pass").ifBlank { "android" }
val keystoreAlias = System.getenv("MINDISLE_KEYSTORE_ALIAS")
    ?: ossProp("MINDISLE_KEYSTORE_ALIAS", "keystore.alias").ifBlank { "androiddebugkey" }
val keystoreKeyPassword = System.getenv("MINDISLE_KEY_PASS")
    ?: ossProp("MINDISLE_KEY_PASS", "keystore.keypass").ifBlank { keystorePassword }

/** 转成合法的 Kotlin 字符串字面量，防止值里出现引号/反斜杠把生成的 BuildConfig 弄坏 */
fun kotlinString(v: String): String =
    "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""

/**
 * 构建期加密内置凭证，只把密文写进 BuildConfig。
 *
 * 算法与运行时 [com.mindisle.app.data.secure.SecretBox] 的解密逻辑保持一致：
 * AES/GCM/NoPadding，256 位密钥，输出 `Base64(iv):Base64(ciphertext)`。
 *
 * 密钥派生：SHA-256(固定盐 + 口令)。口令是写死在源码里的常量，
 * 所以这是「混淆级」防护而非密码学级——目的是让密文无法被直接
 * 拿去调阿里云 API，而不是阻止有心人逆向。
 *
 * 如果值为空，返回空串（表示未内置，App 会要求用户手填）。
 */
fun sealSecret(plain: String): String {
    if (plain.isBlank()) return ""
    val passphrase = "MindIsle#2026#OSS#Seal"
    val salt = "mindisle::oss::v1"
    // 注意：这里必须用顶部 import 进来的类名，
    // 不能写 java.security.MessageDigest —— build.gradle.kts 里
    // `java` 被 Gradle 的 JavaPluginExtension 占用，会解析失败。
    val md = MessageDigest.getInstance("SHA-256")
    val keyBytes = md.digest((salt + passphrase).toByteArray(Charsets.UTF_8))
    val keySpec = SecretKeySpec(keyBytes, "AES")
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, keySpec)
    val iv = cipher.iv
    val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    val b64 = Base64.getEncoder()
    return b64.encodeToString(iv) + ":" + b64.encodeToString(ct)
}

android {
    namespace = "com.mindisle.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mindisle.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 17
        versionName = "1.1.7"
        vectorDrawables { useSupportLibrary = true }

        // 构建号：用于 App 内「检查更新」比较版本。
        //
        // ## 为什么用 git 提交数，而不是 CI 的 run_number
        //
        // 之前本地构建没设 MINDISLE_BUILD，BUILD_NUMBER 恒为 0，
        // 而 CI 上是 run_number（比如 34）。于是本地包永远认为
        // 「GitHub 上有新版」——即使代码完全一样，也一直弹更新提示。
        //
        // 改成「git 提交数」后，本地和 CI 从同一个 commit 构建出来
        // 得到的是同一个数字，比较结果才正确：
        // 装了最新提交的包 → 不会提示更新；落后了 → 才提示。
        //
        // CI 侧需要在 checkout 时设 fetch-depth: 0，否则浅克隆只算到 1。
        val localBuild = runCatching {
            val proc = ProcessBuilder("git", "rev-list", "--count", "HEAD")
                .directory(rootDir)
                .redirectErrorStream(true)
                .start()
            proc.inputStream.bufferedReader().use { it.readText().trim().toInt() }
        }.getOrDefault(0)
        val buildNumber = System.getenv("MINDISLE_BUILD")?.toIntOrNull() ?: localBuild
        buildConfigField("int", "BUILD_NUMBER", buildNumber.toString())

        // 内置备份凭证。
        //
        // ## 为什么 AK/SK 不直接写明文
        //
        // buildConfigField 的值会以**明文字符串**编进 classes.dex，
        // 任何人下载公开的 Release APK，一条
        //   strings classes.dex | grep LTAI
        // 就能拿到你的阿里云密钥。实测确实能搜到。
        //
        // 所以这里改成：构建时用 AES-GCM 加密，只把**密文**写进 BuildConfig，
        // 运行时用「固定口令 + 应用签名摘要」派生的密钥解密。
        //
        // 注意这不是绝对安全（客户端密钥理论上总能被逆向拿到），
        // 但把门槛从「一条 grep」提高到「需要逆向 + 动态调试」，
        // 并且密文无法直接用于阿里云 API，误用成本高很多。
        //
        // Bucket/Region/Endpoint 不是秘密，保持明文方便排查。
        buildConfigField("String", "OSS_BUCKET", kotlinString(ossBucket))
        buildConfigField("String", "OSS_REGION", kotlinString(ossRegion))
        buildConfigField("String", "OSS_ENDPOINT", kotlinString(ossEndpoint))
        // 密文格式：iv:ciphertext（Base64），为空表示未内置
        buildConfigField("String", "OSS_AK_ENC", kotlinString(sealSecret(ossAk)))
        buildConfigField("String", "OSS_SK_ENC", kotlinString(sealSecret(ossSk)))
        // 是否有内置凭证（构建期判断，避免运行时解密失败才知道）
        buildConfigField("boolean", "HAS_BUILT_IN_OSS", (ossAk.isNotBlank() && ossSk.isNotBlank()).toString())
    }

    signingConfigs {
        // 固定签名：保证本地构建和 CI 构建的证书一致，可互相覆盖安装。
        // 没有可用 keystore 时不创建这个配置，Gradle 会回退到默认 debug 签名。
        fixedKeystorePath?.let { kp ->
            create("fixed") {
                storeFile = rootProject.file(kp)
                storePassword = keystorePassword
                keyAlias = keystoreAlias
                keyPassword = keystoreKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isDebuggable = true
            // 有固定 keystore 就用它，否则用 AGP 默认的 debug 签名
            signingConfig = signingConfigs.findByName("fixed") ?: signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("fixed") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-opt-in=kotlin.RequiresOptIn")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/DEPENDENCIES")
        }
    }

    lint {
        abortOnError = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.navigation:navigation-compose:2.8.3")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-sse:4.12.0")

    testImplementation("junit:junit:4.13.2")
}
