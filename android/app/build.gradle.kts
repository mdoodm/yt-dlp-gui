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
        versionCode = 7
        versionName = "1.5.1"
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

    // Opt-in extra ABIs for the release build, e.g. ./build.sh assembleRelease -Pytdlpgui.extraAbi=x86_64
    // to try the minified release on an x86_64 emulator. Comma separated; off by default.
    val extraAbis = providers.gradleProperty("ytdlpgui.extraAbi").orNull
        ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

    buildTypes {
        debug {
            // arm64 for real phones (Galaxy A54 5G), x86_64 so it also runs in Waydroid and emulators.
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            ndk { abiFilters += listOf("arm64-v8a") + extraAbis }   // the Galaxy A54 5G is arm64 only
            // R8 shrinks the ~28 MB of dex; the keep rules for youtubedl-android and Jackson are in proguard-rules.pro.
            // yt-dlp's Python, ffmpeg and aria2c are files in lib*.so, so shrinking does not touch them.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Same R8/minified code as release, but signed with the debug key and with x86_64 added, so it installs
        // on an emulator or Waydroid: ./build.sh assembleMinified -> app/build/outputs/apk/minified/app-minified.apk
        create("minified") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            ndk { abiFilters.clear(); abiFilters += listOf("arm64-v8a", "x86_64") }
            matchingFallbacks += "release"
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
