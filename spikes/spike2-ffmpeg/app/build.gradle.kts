plugins {
    id("com.android.application")
}

android {
    namespace = "com.ytmc.spike2"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ytmc.spike2"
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
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.7")
    // Fork 8.1.7 POM declares no dependencies (verified by reading the
    // published POM in the Gradle cache). FFmpegKitConfig fails at runtime
    // with NoClassDefFoundError for Exceptions without this explicit line,
    // observed as a crash on TECNO LI9 at first executeAsync call.
    implementation("com.arthenica:smart-exception-java:0.2.1")
}
