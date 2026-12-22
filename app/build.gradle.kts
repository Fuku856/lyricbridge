import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// プチリリの clientAppId はソースに置かない。
// ローカルは local.properties の petit.clientAppId、CI は環境変数 PETIT_CLIENT_APP_ID（gh secret）から。
// どちらも無ければ空になり、アプリはプチリリを使わない。
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}
val petitClientAppId: String =
    (System.getenv("PETIT_CLIENT_APP_ID") ?: localProps.getProperty("petit.clientAppId") ?: "").trim()
// そのまま Java の文字列リテラルに埋め込むので、使える文字を絞る
require(petitClientAppId.matches(Regex("[A-Za-z0-9_.-]*"))) {
    "petit.clientAppId / PETIT_CLIENT_APP_ID may only contain letters, digits, '_', '.' and '-'"
}
// 既定の debug ビルドは ColorOS ホワイトリスト維持のため com.netease.cloudmusic のまま。
// リリース版と並べて入れたいときだけ -PdebugAppIdSuffix=.debug または local.properties に指定する。
val debugAppIdSuffix: String =
    (providers.gradleProperty("debugAppIdSuffix").orNull ?: localProps.getProperty("debug.appIdSuffix") ?: "").trim()
require(debugAppIdSuffix.isEmpty() || debugAppIdSuffix.matches(Regex("\\.[A-Za-z0-9_.]+"))) {
    "debugAppIdSuffix / debug.appIdSuffix must be empty or start with '.' and contain only letters, digits, '_', '.'"
}

android {
    namespace = "com.lyricbridge.app"
    compileSdk = 37

    defaultConfig {
        // ColorOS shows the lockscreen lyric layer only for packages on the SystemUI
        // whitelist, so the app has to use NetEase Cloud Music's package id
        // (see README, "How it works"). Do not change this.
        applicationId = "com.netease.cloudmusic"
        minSdk = 26
        targetSdk = 35
        // Release builds get these from CI (see .github/workflows/release.yml)
        versionCode = (System.getenv("VERSION_CODE") ?: "6").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "0.6.0-fork"

        buildConfigField("String", "PETIT_CLIENT_APP_ID", "\"$petitClientAppId\"")
    }

    signingConfigs {
        create("release") {
            // CI decodes the keystore from the KEYSTORE_BASE64 secret and passes its path here
            System.getenv("KEYSTORE_FILE")?.let { path ->
                storeFile = file(path)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // 既定はリリース版と同じ com.netease.cloudmusic（ColorOS の歌詞ホワイトリスト用）。
            // 共存テスト時のみ -PdebugAppIdSuffix=.debug または local.properties の debug.appIdSuffix=.debug を指定する。
            if (debugAppIdSuffix.isNotEmpty()) {
                applicationIdSuffix = debugAppIdSuffix
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Without the release key (local builds) fall back to the debug key
            signingConfig = if (System.getenv("KEYSTORE_FILE") != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        optIn.add("androidx.compose.material3.ExperimentalMaterial3Api")
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}
