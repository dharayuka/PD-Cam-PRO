plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val appVersion = providers.gradleProperty("appVersion")
    .orElse("1.0.0")
    .get()

val versionParts = appVersion.split(".").map {
    it.toIntOrNull() ?: 0
}

val major = versionParts.getOrElse(0) { 0 }
val minor = versionParts.getOrElse(1) { 0 }
val patch = versionParts.getOrElse(2) { 0 }

android {
    namespace = "com.dhmar.pdcampro"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.dhmar.pdcampro"
        minSdk = 26
        targetSdk = 35
        versionCode = major * 10000 + minor * 100 + patch
        versionName = appVersion
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        getByName("debug")

        create("release") {
            storeFile = rootProject.file("pdcam-release.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("KEY_ALIAS") ?: "pdcam"
            keyPassword = System.getenv("KEY_PASSWORD") ?: ""
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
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
