plugins {
    id("librechat.mobile.application")
    id("librechat.mobile.compose")
    id("librechat.mobile.koin")
    id("librechat.kotlin.serialization")
}

android {
    // Namespace stays upstream's: it names Kotlin classes (BuildConfig, R, and the
    // MainActivity), not the installed app.
    // The installed identity is applicationId below.
    namespace = "com.garfiec.librechat"

    defaultConfig {
        // Install identity of this deployment. Changing it on a fleet that already
        // has the app publishes a *different* application: existing installs don't
        // update, they coexist. Fixed from here on.
        applicationId = "at.hobbitton.chat"
    }

    buildTypes {
        debug {
            // Release must keep the bare id — Obtainium tracks updates by package name.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildFeatures {
        buildConfig = true
    }

    // Robolectric runs the alert notifier and the urgent-alert reading on the JVM (01/01/2027): it needs
    // the resources (channel and notice strings) the app ships.
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }

    // sherpa-onnx ships its native libraries for four ABIs, some 30 MB each: the dictation's
    // model (671 MB) only makes sense on a 64-bit phone, so the 32-bit ones stay out (11/11/2026).
    // x86_64 stays for the emulator. A phone without them is not offered the model (`SpeechModelStore.supported`).
    packaging {
        jniLibs {
            excludes += listOf(
                "lib/armeabi-v7a/libonnxruntime.so",
                "lib/armeabi-v7a/libsherpa-onnx-*.so",
                "lib/x86/libonnxruntime.so",
                "lib/x86/libsherpa-onnx-*.so",
            )
        }
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":core:ui"))
    implementation(project(":core:data"))
    implementation(project(":core:network"))
    implementation(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:logging"))
    implementation(project(":feature:auth"))
    implementation(project(":feature:tasks"))

    implementation(libs.activity.compose)
    implementation(libs.livekit.android)
    implementation(libs.core.splashscreen)
    // The lock's fingerprint prompt needs a FragmentActivity (28/10/2026).
    implementation(libs.biometric)
    implementation(libs.navigation3.ui.kmp)
    implementation(libs.bundles.lifecycle)
    implementation(libs.coil3.compose)
    implementation(libs.coil3.network.ktor)
    // The local relay (09/12/2026): its WebSocket runs on OkHttp, which this brings in (okhttp3 5.3.2).
    implementation(libs.ktor.client.okhttp)
    implementation(libs.kermit)

    testImplementation(libs.robolectric)

    debugImplementation(libs.leakcanary)
}
