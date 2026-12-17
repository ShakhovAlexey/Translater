plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Тот же ключ подписи, что и у других приложений: keys/wa.keystore (в GitHub — секрет KEYSTORE_B64).
val keystoreFile = rootProject.file("keys/wa.keystore")

android {
    namespace = "lab.printix.drive"
    compileSdk = 35
    defaultConfig {
        applicationId = "lab.printix.drive"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.plus(100)) ?: 1
        versionName = "1.0" + (System.getenv("GITHUB_RUN_NUMBER")?.let { ".$it" } ?: "")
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
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    // Карта поездки: OpenStreetMap, без ключей
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    // «Сел в машину» от системы — для автостарта
    implementation("com.google.android.gms:play-services-location:21.3.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
}
