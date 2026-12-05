import java.util.Properties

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

/** 转成合法的 Kotlin 字符串字面量，防止值里出现引号/反斜杠把生成的 BuildConfig 弄坏 */
fun kotlinString(v: String): String =
    "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""

android {
    namespace = "com.mindisle.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mindisle.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "1.1.1"
        vectorDrawables { useSupportLibrary = true }

        // 构建号：CI 打 tag 用 v{versionName}-build.{run_number}，
        // App 内检查更新时需要拿它和 release 比对，所以注入到 BuildConfig。
        // 本地构建没有这个环境变量，默认 0（表示「开发版」，不参与比较）。
        val ciBuild = (System.getenv("MINDISLE_BUILD") ?: "0").toIntOrNull() ?: 0
        buildConfigField("int", "BUILD_NUMBER", ciBuild.toString())

        // 内置备份凭证。注意：值会编进 APK，能被反编译看到，
        // 所以只用于「省去每次手输」的便利，真正的防护是 RAM 子账号的最小权限。
        buildConfigField("String", "OSS_BUCKET", kotlinString(ossBucket))
        buildConfigField("String", "OSS_REGION", kotlinString(ossRegion))
        buildConfigField("String", "OSS_ENDPOINT", kotlinString(ossEndpoint))
        buildConfigField("String", "OSS_AK", kotlinString(ossAk))
        buildConfigField("String", "OSS_SK", kotlinString(ossSk))
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isDebuggable = true
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
