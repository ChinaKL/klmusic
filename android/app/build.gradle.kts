plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// 版本号规则：主.次.补丁（如 2.0.1 / 2.1.2）。每次出包都要把补丁位 +1，
// 有新功能进次版本位（2.1.0），大改版进主版本位（3.0.0）。
// versionCode 由版本名自动推导：主*10000 + 次*100 + 补丁，保证单调递增可升级。
val appVersion = "2.5.1"

val appVersionCode: Int = run {
    val parts = appVersion.split(".").map { it.toIntOrNull() ?: 0 }
    val major = parts.getOrElse(0) { 0 }
    val minor = parts.getOrElse(1) { 0 }
    val patch = parts.getOrElse(2) { 0 }
    major * 10000 + minor * 100 + patch
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

android {
    namespace = "com.klmusic.app"
    compileSdk = 37
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.klmusic.app"
        minSdk = 31
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("release.jks")
            storePassword = System.getenv("KL_KEYSTORE_PASSWORD") ?: ""
            keyAlias = "klmusic"
            keyPassword = System.getenv("KL_KEY_PASSWORD") ?: ""
        }
    }

    buildTypes {
        debug {
            versionNameSuffix = "-debug"
            isMinifyEnabled = false
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            // 体积最大化压缩：R8 代码压缩 + 资源裁剪 + 只保留 arm64 native 库
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_25
        targetCompatibility = JavaVersion.VERSION_25
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    androidResources {
        localeFilters += listOf("en", "b+zh+Hans")
    }

    defaultConfig {
        ndk {
            // 只打 64 位 ARM：现役手机都是 arm64，能省一大截 native 库体积
            abiFilters += listOf("arm64-v8a")
        }
    }

    packaging {
        resources {
            excludes += "META-INF/*.kotlin_module"
            excludes += "META-INF/INDEX.LIST"
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            output.outputFileName.set("KLMusic-$appVersion.apk")
        }
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.runtime)
    implementation(libs.compose.animation)
    implementation(libs.material.icons.extended)
    implementation(libs.activity.compose)
    implementation("androidx.navigationevent:navigationevent-compose:1.1.2")
    implementation(libs.core.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coui)
}
