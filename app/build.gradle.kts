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
        versionCode = providers.gradleProperty("appVersionCode").orNull?.toIntOrNull() ?: 1
        versionName = providers.gradleProperty("appVersionName").orNull ?: "0.1.0"
        // AGP rejects abiFilters together with ABI splits, so the
        // filter only applies to non-split builds.
        if (!project.hasProperty("releaseSplits")) {
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
    }

    signingConfigs {
        // Release signing comes from CI: RELEASE_STORE_FILE env (or
        // -PreleaseStoreFile) plus matching passwords/alias. Locally
        // without those, release falls back to the debug signing so
        // assembleRelease stays installable for testing.
        create("release") {
            val storeFilePath = providers.gradleProperty("releaseStoreFile").orNull
                ?: System.getenv("RELEASE_STORE_FILE")
            if (storeFilePath != null) {
                storeFile = file(storeFilePath)
                storePassword = providers.gradleProperty("releaseStorePassword").orNull
                    ?: System.getenv("RELEASE_STORE_PASSWORD")
                keyAlias = providers.gradleProperty("releaseKeyAlias").orNull
                    ?: System.getenv("RELEASE_KEY_ALIAS")
                keyPassword = providers.gradleProperty("releaseKeyPassword").orNull
                    ?: System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Per-ABI release APKs: phones download only their own
            // architecture instead of the universal binary. Enabled
            // via -PreleaseSplits so the first release carrying the
            // new in-app updater stays universal-only: installs still
            // on the old updater pick the first APK asset, and a
            // split-first asset list could hand them the wrong ABI.
            splits {
                abi {
                    isEnable = project.hasProperty("releaseSplits")
                    reset()
                    include("arm64-v8a", "x86_64")
                    // Keep a universal APK beside the splits so any
                    // install still on an older updater has a safe
                    // asset to pick.
                    isUniversalApk = true
                }
            }
            signingConfig = if (signingConfigs.getByName("release").storeFile != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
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
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.core:core:1.13.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

// androidx.core 1.13.1 pulls kotlin-stdlib 1.8.22 (which merged the
// jdk7/jdk8 helper classes), while youtubedl-android still brings
// kotlin-stdlib-jdk7/jdk8 1.7.22 separately. Duplicate class check
// fails unless all three artifacts align on 1.8.22.
configurations.all {
    resolutionStrategy {
        force(
            "org.jetbrains.kotlin:kotlin-stdlib:1.8.22",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.8.22",
            "org.jetbrains.kotlin:kotlin-stdlib-jdk8:1.8.22"
        )
    }
}
