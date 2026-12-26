plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.ilan.gallery"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ilan.gallery"
        minSdk = 30
        targetSdk = 36
        versionCode = 43
        versionName = "1.29.0"
        // phones only (arm64) — keeps the APK small
        ndk { abiFilters += "arm64-v8a" }
    }

    // Fixed keystore so every CI build has the same signature (updates install over the old version)
    signingConfigs {
        // Private release key: CI writes it from the GitHub secret RELEASE_KEYSTORE_B64 (never stored in the repo);
        // its password is the secret RELEASE_KEYSTORE_PASSWORD.
        create("release") {
            storeFile = file(System.getenv("RELEASE_KEYSTORE_FILE") ?: "release-keystore.p12")
            storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD") ?: ""
            keyAlias = "galleryplus"
            keyPassword = System.getenv("RELEASE_KEYSTORE_PASSWORD") ?: ""
        }
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            // Stage 1: real release build (not debuggable, R8 + resource shrinking),
            // signed with the same fixed keystore so it installs over the current
            // version and keeps all app data. Moving to a private key is a
            // separate, planned step.
            isMinifyEnabled = true
            isShrinkResources = true
            // CI: private key; a local build without the secret falls back to the old shared key
            signingConfig = if (System.getenv("RELEASE_KEYSTORE_PASSWORD").isNullOrEmpty()) signingConfigs.getByName("debug")
                else signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    androidResources { noCompress += listOf("tflite", "traineddata") }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation(platform("androidx.compose:compose-bom:2025.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.work:work-runtime-ktx:2.10.5")
    // image loading (photos + video frames)
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-video:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")   // Drive / OneDrive thumbnails over https
    implementation("androidx.media3:media3-transformer:1.8.0")
    implementation("androidx.media3:media3-common:1.8.0")
    implementation("androidx.media3:media3-effect:1.8.0")
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-ui:1.8.0")
    // on-device recognition (nothing leaves the phone)
    implementation("com.google.mlkit:face-detection:16.1.7")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:image-labeling:17.0.9")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    // on-device Hebrew+English OCR (Tesseract 5.5.1); ML Kit has no Hebrew.
    // Language data (tessdata_best heb+eng, Apache-2.0) is bundled in assets.
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    // face recognition model (MobileFaceNet) runs on the phone; LiteRT is the
    // maintained successor of tensorflow-lite (same org.tensorflow.lite API,
    // native lib aligned for 16KB pages)
    implementation("com.google.ai.edge.litert:litert:1.4.0")
    // Google sign-in for Drive (direct connection)
    implementation("com.google.android.gms:play-services-auth:21.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
    // Microsoft sign-in page for OneDrive opens in a Custom Tab
    implementation("androidx.browser:browser:1.8.0")
    // installs the baseline profile shipped in the APK (faster first launch)
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
}
