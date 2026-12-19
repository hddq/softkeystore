buildscript {
    repositories {
        google()
    }
    dependencies {
        // As in Restoid: R8 9.5.29 (bundled with AGP 9.5.3) is not deterministic;
        // 9.6.1 is. Remove after upgrading AGP to a version bundling 9.6.1+.
        classpath("com.android.tools:r8:9.6.1")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
