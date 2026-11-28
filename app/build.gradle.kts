plugins {
    id("com.android.application")
}

android {
    namespace = "keep.jack.com.processkeep"
    compileSdk = 36

    defaultConfig {
        applicationId = "keep.jack.com.processkeep"
        // Android 7.0（API 24）起覆盖约 99% 的活跃设备，且原生具备 Direct Boot 与 JobScheduler 周期约束
        minSdk = 24
        // 对齐当前份额最高的 Android 16（API 36）；代码对 Android 17（API 37）前向兼容
        targetSdk = 36
        versionCode = 2
        versionName = "2.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        // AGP 8+ 默认关闭 AIDL，双进程通信依赖它，必须显式开启
        aidl = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")

    testImplementation("junit:junit:4.13.2")
}
