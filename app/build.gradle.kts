plugins {
    id("com.android.application")
}

android {
    namespace = "com.ytmc.converter"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ytmc.converter"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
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
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.7")
    // Fork 8.1.7 POM declares no dependencies (verified in Gradle cache).
    // Without this explicit line the app crashes at first FFmpegKit call
    // with NoClassDefFoundError for Exceptions (observed on TECNO LI9).
    implementation("com.arthenica:smart-exception-java:0.2.1")
}
