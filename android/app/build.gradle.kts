plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Signing key: keys/wa.keystore (not in git). In GitHub Actions it is restored from the KEYSTORE_B64 secret.
val keystoreFile = rootProject.file("keys/wa.keystore")

android {
    namespace = "lab.printix.watranslate"
    compileSdk = 35
    defaultConfig {
        applicationId = "lab.printix.watranslate"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.plus(100)) ?: 4
        versionName = "2.2" + (System.getenv("GITHUB_RUN_NUMBER")?.let { ".$it" } ?: "")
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
    implementation("androidx.compose.material:material-icons-core")
}
