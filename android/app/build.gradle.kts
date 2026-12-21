plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.mdoodm.ytdlpgui"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.mdoodm.ytdlpgui"
        minSdk = 29      // Android 10: MediaStore downloads need no storage permission
        targetSdk = 36   // Android 16. Android 17 runs it through compatibility behaviour; see android/README.md
        versionCode = 5
        versionName = "1.4.0"
    }

    // Release signing: your own key, never stored in the project. build.sh passes the keystore path and
    // password through the environment; without them the release APK is unsigned.
    val keystore = providers.environmentVariable("YTDLPGUI_KEYSTORE").orNull?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = keystore
            storePassword = providers.environmentVariable("YTDLPGUI_KS_PASS").orNull
            keyAlias = providers.environmentVariable("YTDLPGUI_KS_ALIAS").orNull ?: "ytdlpgui"
            keyPassword = storePassword
            enableV1Signing = false
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        debug {
            // arm64 for real phones (Galaxy A54 5G), x86_64 so it also runs in Waydroid and emulators.
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            ndk { abiFilters += "arm64-v8a" }   // the Galaxy A54 5G is arm64 only
            isMinifyEnabled = false             // the bundled Python runtime is looked up by name; keep it simple
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        // yt-dlp's Python, ffmpeg and aria2c ship as executables inside lib*.so and must be extracted to disk.
        jniLibs.useLegacyPackaging = true
        resources.excludes += listOf("DebugProbesKt.bin", "kotlin/**.kotlin_builtins")
    }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.youtubedl.library)
    implementation(libs.youtubedl.ffmpeg)
    // In-app player: ExoPlayer, a MediaSession for background/lock-screen playback, and PlayerView for the video surface.
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.ui)
    implementation(libs.androidx.core.splashscreen)   // launch theme Theme.YtDlpGui.Starting
    implementation(libs.androidx.navigation.compose)  // tabs: back to the Queue, predictive back, saved per-tab state

    // JVM unit tests for the pure option and history logic (./build.sh testDebugUnitTest).
    // org.json is part of Android but only as stubs on the JVM, so the tests use the real library.
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
