plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.dayplan.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dayplan.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 13
        versionName = "1.1.4"
    }

    signingConfigs {
        create("fixed") {
            val ksPath = System.getenv("KEYSTORE_FILE").orEmpty()
            if (ksPath.isNotEmpty()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            val ksPath = System.getenv("KEYSTORE_FILE").orEmpty()
            if (ksPath.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("fixed")
            }
        }
        release {
            isMinifyEnabled = false
            val ksPath = System.getenv("KEYSTORE_FILE").orEmpty()
            if (ksPath.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("fixed")
            }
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
}
