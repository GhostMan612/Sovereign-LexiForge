// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

// PF-7: :microbenchmark — the Android Studio "Benchmark > Microbenchmark"
// wizard shape. Benchmarks run on a physical device only (the library
// refuses emulators): ./gradlew :microbenchmark:connectedCheck
// Results land in microbenchmark/build/outputs/
// connected_android_test_additional_output/ as *-benchmarkData.json.
// NOT run by CI — no emulator, no device on the runner — see
// docs/benchmarks/ratchet.md for the runbook and the ratchet rule.

plugins {
    alias(libs.plugins.agp.library)
    alias(libs.plugins.benchmark)
}

android {
    namespace = "com.sovereign.lexiforge.microbenchmark"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.benchmark.junit4.AndroidBenchmarkRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // No buildTypes block here: the androidx.benchmark plugin adds a
    // `benchmark` build type (non-debuggable, release-derived) that the
    // benchmarks run under. `debug { isDebuggable = false }` — the
    // one-off app-module shape from the docs — does not compile in a
    // library module (`isDebuggable` is unresolved there; CI run
    // 47732697239), and the plugin's build type is the reason the
    // separate-module setup exists at all.
}

// AGP 9 built-in Kotlin: replaces android.kotlinOptions.jvmTarget.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // implementation, NOT androidTestImplementation: the library manifest
    // must merge into the app manifest or benchmarks fail to run.
    implementation(libs.benchmark.junit4)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.test.ext.junit)
    androidTestImplementation(project(":benchmarkable"))
}
