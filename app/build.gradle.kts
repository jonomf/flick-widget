plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "com.jono.flick"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.jono.flick"
        minSdk = 31
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
    }

    // One fixed key, so each new build installs over the previous one.
    signingConfigs {
        create("shared") {
            storeFile = file("../keystore/flick.jks")
            storePassword = "audiobook"
            keyAlias = "audiobook"
            keyPassword = "audiobook"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("shared")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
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
    testImplementation("junit:junit:4.13.2")
    // Real org.json in unit tests (Android's is a stub there).
    testImplementation("org.json:json:20240303")
}
