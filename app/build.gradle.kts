import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Default release ABI is arm64-v8a. A universal libbox.aar (built by the
// workflow) carries all upstream ABIs and is packaged without an ABI filter.
val requestedAbiVariant = providers.gradleProperty("singboxmd.abiVariant").orElse("arm64-v8a").get()
require(requestedAbiVariant == "arm64-v8a" || requestedAbiVariant == "universal") {
    "Unsupported singboxmd.abiVariant=$requestedAbiVariant (expected arm64-v8a or universal)"
}
val requestedVersionName = providers.gradleProperty("singboxmd.versionName")
    .orElse("1.1.0")
    .get()
    .trim()
    .removePrefix("v")
require(requestedVersionName.matches(Regex("^[0-9]+\\.[0-9]+\\.[0-9]+([-.][0-9A-Za-z.-]+)?$"))) {
    "Unsupported singboxmd.versionName=$requestedVersionName (expected semantic version, without a leading v)"
}
val requestedVersionCode = providers.gradleProperty("singboxmd.versionCode")
    .orElse("10100")
    .get()
    .toIntOrNull() ?: error("singboxmd.versionCode must be a positive integer")
require(requestedVersionCode > 0) { "singboxmd.versionCode must be positive" }
val libboxAar = layout.projectDirectory.file("libs/libbox.aar")

android {
    namespace = "io.github.hoomarck.singboxmd"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.hoomarck.singboxmd"
        minSdk = 29
        targetSdk = 35
        versionCode = requestedVersionCode
        versionName = requestedVersionName
        if (requestedAbiVariant == "arm64-v8a") {
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        // Base values/ is Simplified Chinese; keep only the three shipped locales.
        localeFilters += listOf("en", "zh-rTW")
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        dex {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/*.kotlin_module",
                "/META-INF/versions/**",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core-config"))
    implementation(project(":core-sync"))
    implementation(files(libboxAar))

    // Compose BOM (UI 1.11.0) + explicitly pinned Material3 1.5.0-alpha18 (MD3E APIs).
    // Only the main-process UI references these dependencies; :bg stays UI-free.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view) {
        exclude(group = "androidx.camera", module = "camera-video")
    }
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
}
