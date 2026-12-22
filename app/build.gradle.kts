import org.gradle.api.provider.Provider

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Same version as the module it ships in: scripts/version.sh prints
// "<versionName> <versionCode>" from version.properties (see there).
val versionOutput: Provider<String> = providers.exec {
    commandLine("${rootProject.projectDir}/scripts/version.sh")
}.standardOutput.asText
val (appVersionName, appVersionCode) = versionOutput.get().trim().split(' ').let { it[0] to it[1].toInt() }

// Release signing comes from CI secrets (see .github/workflows/release.yml).
// Without them, builds use the committed development key.
val releaseKeystore: String? = System.getenv("SKS_SIGNING_KEYSTORE")

android {
    namespace = "org.hddq.softkeystore"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "org.hddq.softkeystore"
        minSdk = 31 // keystore2 exists from Android 12
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        // Development key, committed so every dev build (local and CI) can
        // update the others. Never used for releases.
        create("dev") {
            storeFile = file("dev.keystore")
            storePassword = "softkeystore-dev"
            keyAlias = "dev"
            keyPassword = "softkeystore-dev"
        }
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("SKS_SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SKS_SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SKS_SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // Development builds (local and CI) go in the dev zip: same dev key everywhere, so
        // any build can update any other, and dev zips stay reproducible.
        debug {
            signingConfig = signingConfigs.getByName("dev")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "release" else "dev")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.libsu.core)
    testImplementation(libs.junit)
}
