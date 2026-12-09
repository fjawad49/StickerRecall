plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.fjawad49.stickerrecall"
    compileSdk = 34

    defaultConfig {
        applicationId = "io.github.fjawad49.stickerrecall"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
        // emulator (x86_64) + modern phones (arm64); keeps the APK smaller
        ndk { abiFilters += listOf("x86_64", "arm64-v8a") }
    }

    buildTypes {
        release {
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
    // keep the model and vectors uncompressed so they load fast
    androidResources {
        noCompress += listOf("onnx", "bin")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    // runs the same all-MiniLM-L6-v2 ONNX model the web app uses
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")
}
