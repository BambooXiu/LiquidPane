plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // Kotlin 2.0+ 起，Compose 编译器插件需要单独声明（不再隐含在 kotlin-android 插件里）
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

android {
    namespace = "com.example.liquidpane"
    // compileSdk 使用较新的稳定版本
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.liquidpane"
        // Android 5.0–12L 使用 GLES 兼容后端，Android 13 起默认使用 AGSL。
        minSdk = 21
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    lint {
        error += setOf("NewApi", "ObsoleteSdkInt")
    }

    testOptions {
        unitTests.all {
            it.systemProperty("liquidpane.mainSrcDir", file("src/main/java").absolutePath)
        }
    }
}

dependencies {
    // Compose BOM：统一管理 Compose 各库的版本号，务必使用 2024.09 及以上版本
    // 以确保 androidx.compose.ui.graphics.layer.GraphicsLayer 系列 API 可用
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
}
