plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.personal.autoledger"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.personal.autoledger"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "1.7.0"
    }

    signingConfigs {
        // 个人自用的本地签名证书，随工程提供，保证任何机器 clone 后都能直接构建出可安装的 release 包
        create("personal") {
            storeFile = file("keystore.jks")
            storePassword = "autoledger123"
            keyAlias = "autoledger"
            keyPassword = "autoledger123"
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
            signingConfig = signingConfigs.getByName("personal")
        }
        debug {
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
        buildConfig = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    // 仅单元测试阶段使用 JUnit 与 Robolectric，不打包进 APK；运行时只依赖 Android SDK 与 Kotlin 标准库
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
