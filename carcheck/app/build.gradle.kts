plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Тот же ключ подписи, что и у других приложений: keys/wa.keystore (в GitHub — секрет KEYSTORE_B64).
val keystoreFile = rootProject.file("keys/wa.keystore")

android {
    namespace = "lab.printix.carcheck"
    compileSdk = 35
    defaultConfig {
        applicationId = "lab.printix.carcheck"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.plus(100)) ?: 1
        versionName = "1.0" + (System.getenv("GITHUB_RUN_NUMBER")?.let { ".$it" } ?: "")
        ndk { abiFilters += listOf("arm64-v8a") } // Xiaomi — 64-бит ARM, без лишних архитектур APK втрое меньше
    }
    signingConfigs {
        if (keystoreFile.exists()) create("own") {
            storeFile = keystoreFile
            storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (keystoreFile.exists()) signingConfigs.getByName("own") else signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.work:work-runtime-ktx:2.10.0") // ежедневная проверка «Моей машины»
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    // Распознавание текста на телефоне, модель внутри APK (работает без интернета)
    implementation("com.google.mlkit:text-recognition:16.0.1")
}
