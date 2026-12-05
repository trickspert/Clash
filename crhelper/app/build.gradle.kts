plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.sandbox.crhelper"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sandbox.crhelper"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-sandbox"
        // OpenCV and TFLite ship native libs for every ABI; keep the ones phones and the emulator use.
        ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true }

    // The detector is memory-mapped straight from the APK; that needs it stored uncompressed.
    androidResources { noCompress += "tflite" }

    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Computer vision
    implementation("org.opencv:opencv:4.10.0")                     // Maven Central, official since 4.9
    implementation("org.tensorflow:tensorflow-lite:2.16.1")        // YOLOv8-nano runtime (CPU/XNNPACK)
    implementation("com.google.mlkit:text-recognition:16.0.1")     // bundled Latin OCR (elixir digit, timer, tower HP)

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")  // Android's org.json is a stub in local unit tests
}
