plugins {
    id("com.android.application")
}

android {
    namespace = "com.ytmc.spike1"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ytmc.spike1"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1-spike"
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
}
