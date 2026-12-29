plugins {
    id("com.android.application")
}

android {
    namespace = "com.museconnect.shell"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.museconnect.shell"
        minSdk = 24
        targetSdk = 35
        versionCode = 3
        versionName = "1.0.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 使用调试签名方便直接安装测试；如需正式发布请在 CI 中替换为自己的 keystore
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/**",
                "kotlin/**",
                "DebugProbesKt.bin"
            )
        }
    }
}

dependencies {
    // 零第三方依赖，仅使用 Android 系统 SDK + WebView，极致精简 APK 体积
}
