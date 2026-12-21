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

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("com.github.bhlangonijr:chesslib:1.3.7")
    implementation("fr.axl-lvy:stockfish-multiplatform-lite:0.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
