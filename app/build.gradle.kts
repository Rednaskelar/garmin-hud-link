import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing is configured locally (keystore.properties, git-ignored) or through
// CI secrets/environment variables. There are no fallback passwords in the repository.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.isFile) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}
fun envOrProperty(env: String, key: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(key)?.takeIf { it.isNotBlank() }

val releaseStoreFile = envOrProperty("HUDLINK_KEYSTORE", "storeFile")
    ?.let { rootProject.file(it) }
    ?: rootProject.file("hudlink-release.jks")
val releaseStorePassword = envOrProperty("HUDLINK_STORE_PASSWORD", "storePassword")
val releaseKeyAlias = envOrProperty("HUDLINK_KEY_ALIAS", "keyAlias") ?: "hudlink"
val releaseKeyPassword = envOrProperty("HUDLINK_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning =
    releaseStoreFile.isFile && releaseStorePassword != null && releaseKeyPassword != null

android {
    namespace = "com.meow.garminhudlink"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.meow.garminhudlink"
        minSdk = 24
        targetSdk = 37
        versionCode = 18
        versionName = "1.4.5"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            // Heavy recon tools (wire matrix, raw sender, mock GPS) are debug-only;
            // diagnostics/logs are available in both builds.
            buildConfigField("boolean", "DEV_TOOLS", "true")
        }
        release {
            // Signed when a keystore is configured (keystore.properties or CI secrets);
            // otherwise assembleRelease produces an unsigned APK for inspection/testing.
            // Play Protect's hard block usually targets debug/unsigned sideloads;
            // a properly signed release build takes the normal "unknown developer
            // → install anyway" warning path instead. Env vars override for CI.
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            // Release is the user build: no heavy recon UI, no mock-location permission;
            // a Diagnostics card exposes the capped packet log/dumps and export.
            buildConfigField("boolean", "DEV_TOOLS", "false")
            // R8 on (2026-12-14, size request): AGP9 full-mode class merging used to
            // break androidx.startup's InitializationProvider before app code ran;
            // proguard-rules.pro now pins that chain; re-verified on Android 12.
            optimization {
                enable = true
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // The in-app language picker changes locales at runtime; make sure language resources
    // are not split out of an App Bundle (lint AppBundleLocaleChanges).
    bundle {
        language {
            enableSplit = false
        }
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
