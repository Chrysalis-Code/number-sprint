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
        versionCode = 1
        versionName = "1.0"
        // Phones and tablets (ARM).
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            // ./gradlew assembleRelease -PwithX86 also adds x86_64, for a PC emulator
            if (project.hasProperty("withX86")) abiFilters += "x86_64"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so the APK installs directly.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // Models are memory-mapped from the APK; don't compress them.
    androidResources { noCompress += listOf("onnx", "txt") }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies {
    implementation(files("libs/sherpa-onnx-1.12.21.aar"))
}
