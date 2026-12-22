import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

// Pure Kotlin/JVM: no Android APIs. Phase 2 implements the config pipeline here.
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
        // Pure-JVM modules bypass Android Lint NewApi. Compile against the JDK 8
        // API signature table so Java 9+ library calls fail at compile time.
        freeCompilerArgs.add("-Xjdk-release=8")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
}
