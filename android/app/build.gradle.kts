plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.rusiru.parcelroute"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.rusiru.parcelroute"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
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
}

// Deliberately no dependencies at all (no AndroidX, no Compose):
// the app is plain Kotlin + Android framework APIs only, so there is
// nothing extra to download or break at build time.
dependencies {
}
