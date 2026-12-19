plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.airtouch.pixel"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.airtouch.pixel"
        minSdk = 31 // Android 12+ per Foreground Service e GPU delegate stabili
        targetSdk = 35 // Compatibile nativamente con Pixel 10 Pro (Android 16) e AGP 8.9.1
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Google Pixel 10 Pro (Tensor G5) utilizza architettura arm64-v8a:
        // ridurre l'ABI abbassa drasticamente peso APK e tempi di build.
        ndk {
            abiFilters += listOf("arm64-v8a")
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
        compose = true
        buildConfig = true
    }

    // Impedisce la compressione dei modelli MediaPipe in assets/,
    // consentendo il memory-mapping diretto (caricamento istantaneo su Tensor G5).
    androidResources {
        noCompress += listOf("task", "tflite", "binarypb")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.activity.compose)

    // Jetpack Compose BOM + Material 3
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    debugImplementation(libs.androidx.ui.tooling)

    // Persistenza parametri di calibrazione e sensibilità
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    // CameraX per acquisizione a bassa latenza dalla fotocamera frontale
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)

    // MediaPipe Tasks Vision (HandLandmarker + FaceLandmarker on-device)
    implementation(libs.mediapipe.tasks.vision)

    testImplementation(libs.junit)
}
