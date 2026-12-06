import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

/**
 * 读取 local.properties 中的本地配置；CI 环境没有该文件，回退到环境变量
 * （GitHub Actions 用 secrets 注入 API_BASE_URL）。
 *
 * 这里只留「后端地址」，不含任何 Supabase 凭据 —— 客户端不持有任何上游密钥。
 */
val localConfig: Properties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun config(name: String): String =
    (localConfig.getProperty(name) ?: System.getenv(name) ?: "").trim()

/**
 * Go 后端（BFF）地址。
 * 优先级：local.properties > 环境变量（CI Secret）> 模拟器默认值。
 * 10.0.2.2 是 Android 模拟器访问宿主机 127.0.0.1 的固定别名。
 */
fun apiBaseUrl(): String =
    config("API_BASE_URL")
        .ifBlank { "http://10.0.2.2:8080" }
        .trimEnd('/')

/** 转义成可嵌入 BuildConfig 的 Kotlin 字符串字面量 */
fun asStringLiteral(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "cn.tychina.ownerplans"
    // Miuix 0.8.8 的 aar-metadata 要求 minCompileSdk = 36，不能下调
    compileSdk = 36

    defaultConfig {
        applicationId = "cn.tychina.ownerplans"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"

        // 唯一数据源：Go 后端。留空时回落到模拟器默认值，App 仍可启动（只展示 Room 缓存）
        buildConfigField("String", "API_BASE_URL", asStringLiteral(apiBaseUrl()))

        // 明文 HTTP 只在 debug 打开（模拟器 / 局域网联调）；release 必须走 HTTPS
        manifestPlaceholders["usesCleartextTraffic"] = "false"

        // QQ 群号（mqqwpa 协议里的 uin 参数）
        buildConfigField("String", "QQ_GROUP_NUMBER", asStringLiteral("1136863260"))
        buildConfigField(
            "String",
            "RELEASES_URL",
            asStringLiteral("https://github.com/TY-China/Owner_Project_Plans_APP/releases"),
        )
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            manifestPlaceholders["usesCleartextTraffic"] = "true"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/versions/9/previous-compilation-data.bin",
                "META-INF/INDEX.LIST",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

/**
 * androidx.lifecycle 是 atomic group：任一传递依赖把它抬到 2.11.0，
 * 全家都会被对齐到 2.11.0，而它要求 compileSdk 37 + AGP 9.1（本工程用 36 / 8.13）。
 * 统一钉在 2.9.x，避免将来某个依赖升版把整条链路带崩。
 */
configurations.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "androidx.lifecycle") {
            useVersion(libs.versions.lifecycle.get())
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.animation)
    implementation(libs.compose.material.icons.core)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    // Miuix（实验阶段）
    implementation(libs.miuix.ui)

    // 网络层：只和 Go 后端通信。OkHttp 发普通请求，okhttp-sse 处理 /api/events
    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // 本地缓存
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
}
