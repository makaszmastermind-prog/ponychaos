plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.example.ponywallpaper"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.example.ponywallpaper"
        minSdk = 28
        targetSdk = 35
        versionCode = 28
        versionName = "1.0.12"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
