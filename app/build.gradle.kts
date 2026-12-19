import org.gradle.api.provider.Provider

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

fun gitOutput(vararg args: String): Provider<String> = providers.exec {
    commandLine("git", *args)
    workingDir = rootProject.projectDir
    isIgnoreExitValue = true
}.let { out ->
    out.result.zip(out.standardOutput.asText) { result, stdout ->
        if (result.exitValue == 0) stdout.trim() else ""
    }
}

// Same version as the module it ships in (scripts/package.sh): the commit count
// and short hash, so the module can tell whether the installed app matches.
val commitCount = gitOutput("rev-list", "--count", "HEAD").get().toIntOrNull() ?: 1
val shortSha = gitOutput("rev-parse", "--short=7", "HEAD").get()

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
        versionCode = commitCount
        versionName = "0.1.0-$commitCount-$shortSha"
    }

    signingConfigs {
        // Development key, committed so every build (local and CI) can update
        // the others. Release signing will replace it.
        create("dev") {
            storeFile = file("dev.keystore")
            storePassword = "softkeystore-dev"
            keyAlias = "dev"
            keyPassword = "softkeystore-dev"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("dev")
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
}
