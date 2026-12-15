import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// 署名鍵は keystore.properties（Git に入れない）から読む。無ければ署名なしでビルドする。
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "io.github.hakuukah.kunkunshi"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.hakuukah.kunkunshi"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        // ボーカル分離の計算部分（ネイティブ）は、実機で使う ARM 向けだけ入れてアプリを小さくする
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    packaging {
        // ONNX Runtime の .so は大きいので、APK の中では圧縮しておく（ダウンロードを小さくする）
        jniLibs { useLegacyPackaging = true }
    }

    lint {
        // ChromeOS（x86_64）には今は対応しない。ARM のスマホだけを対象にしている
        disable += "ChromeOsAbiSupport"
    }

    androidResources {
        // モデルは圧縮せずに入れて、そのまま読み込む
        noCompress += "onnx"
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystoreProps.isNotEmpty()) signingConfig = signingConfigs.getByName("release")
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
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    // ボーカル分離のモデルをスマホの中で動かす（MIT ライセンス）
    implementation(libs.onnxruntime.android)
    testImplementation(libs.junit)
}
