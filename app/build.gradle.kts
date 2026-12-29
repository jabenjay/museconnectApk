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
        versionCode = 27
        versionName = "1.2.11"
    }

    signingConfigs {
        create("release") {
            storeFile = file("release.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: "MuseConnect2026"
            keyAlias = System.getenv("KEY_ALIAS") ?: "museconnect"
            keyPassword = System.getenv("KEY_PASSWORD") ?: "MuseConnect2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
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
