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
 * 读取 local.properties 中的敏感配置；CI 环境没有该文件，回退到环境变量
 * （GitHub Actions 用 secrets 注入 SUPABASE_URL / SUPABASE_ANON_KEY）。
 */
val localSecrets: Properties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun secret(name: String): String =
    (localSecrets.getProperty(name) ?: System.getenv(name) ?: "").trim()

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

        // 数据源配置：空字符串时 App 仍然可以启动（只展示本地缓存），方便无密钥构建
        buildConfigField("String", "SUPABASE_URL", asStringLiteral(secret("SUPABASE_URL")))
        buildConfigField("String", "SUPABASE_ANON_KEY", asStringLiteral(secret("SUPABASE_ANON_KEY")))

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
        // selectAsFlow / Realtime 相关 API 标了 @SupabaseExperimental，统一在此开启
        optIn.add("io.github.jan.supabase.annotations.SupabaseExperimental")
        // 若 Miuix 依赖的 Kotlin 元数据版本高于本地编译器，可临时打开下面这行（不推荐长期使用）
        // freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

/**
 * supabase realtime-kt 会间接引入 auth-kt -> androidx.browser -> activity，
 * 而 androidx.lifecycle 是 atomic group：只要有任一模块被抬到 2.11.0，
 * 全家都会被对齐到 2.11.0，进而要求 compileSdk 37 + AGP 9.1（本工程用 36 / 8.13）。
 * 这里把 lifecycle 统一钉在 2.9.x，保持与 compileSdk 36 兼容。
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

    // Supabase：只用到 Postgrest + Realtime，不引入 auth-kt
    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.postgrest)
    implementation(libs.supabase.realtime)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.kotlinx.serialization.json)

    // 本地缓存
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.kotlinx.coroutines.android)
}
