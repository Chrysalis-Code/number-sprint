plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "world.chrysalis.tamilvoice"
    compileSdk = 35

    defaultConfig {
        applicationId = "world.chrysalis.tamilvoice"
        minSdk = 24
        targetSdk = 35
        versionCode = 5
        versionName = "1.3.1"
        // Phones and tablets (ARM).
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            // ./gradlew assembleRelease -PwithX86 also adds x86_64, for a PC emulator
            if (project.hasProperty("withX86")) abiFilters += "x86_64"
        }
    }

    // Release key: set TAMILVOICE_KEYSTORE, TAMILVOICE_KEYSTORE_PASSWORD and
    // TAMILVOICE_KEY_ALIAS. Without them the release APK is signed with the debug key.
    val ks = System.getenv("TAMILVOICE_KEYSTORE")
    signingConfigs {
        if (ks != null) create("release") {
            storeFile = file(ks)
            storePassword = System.getenv("TAMILVOICE_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("TAMILVOICE_KEY_ALIAS")
            keyPassword = System.getenv("TAMILVOICE_KEYSTORE_PASSWORD")
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = true } }
}

// sherpa-onnx: the native libraries are built from source by tools/build-sherpa-android.sh into
// src/main/jniLibs, and its Kotlin API (same version) is in src/main/java/com/k2fsa/sherpa/onnx.
