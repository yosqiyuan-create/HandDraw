plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// バージョンはここだけで管理する（versionCode は毎回 1 ずつ増やす）
val appVersionName = "1.0.13"
val appVersionCode = 16

// 署名キーは環境変数から読む。キー本体はリポジトリに入れない（README 参照）
val ksPath: String? = System.getenv("HANDDRAW_KEYSTORE")
val ksPass: String? = System.getenv("HANDDRAW_KEYSTORE_PASSWORD")
val ksAlias: String? = System.getenv("HANDDRAW_KEY_ALIAS")
val ksKeyPass: String? = System.getenv("HANDDRAW_KEY_PASSWORD")
val hasSigning = !ksPath.isNullOrBlank() && file(ksPath!!).exists()

android {
    namespace = "jp.urushihara.handdraw"
    compileSdk = 35

    defaultConfig {
        applicationId = "jp.urushihara.handdraw"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        // 使うタブレット（FPD CP11-J1、ALLDOCUBE iPlay 80 mini Pro）はどちらも ARM。
        // x86 / x86_64 用の部品（手書き認識の libdigitalink.so など）は入れず、APK を軽くする。
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        if (hasSigning) {
            create("release") {
                storeFile = file(ksPath!!)
                storePassword = ksPass
                keyAlias = ksAlias
                keyPassword = ksKeyPass ?: ksPass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    // 端末内で動く無料の手書き認識（ストロークから認識）
    implementation("com.google.mlkit:digital-ink-recognition:19.0.0")
    // 写真の文字の読み取り（日本語・縦書き対応、v1.0.13）。端末の中だけで動き、無料。
    // 本番は Google Play 開発者サービスの中の読み取り部品を使う（APK を 25MB 未満に保つため。モデルは端末が一度だけ取る）。
    // 仮想端末での確認用だけ、モデルを APK に入れた版を使う（-PocrBundled=true）。使い方（API）は同じ。
    if (project.findProperty("ocrBundled") == "true") implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    else implementation("com.google.android.gms:play-services-mlkit-text-recognition-japanese:16.0.1")

    testImplementation("junit:junit:4.13.2")
}
