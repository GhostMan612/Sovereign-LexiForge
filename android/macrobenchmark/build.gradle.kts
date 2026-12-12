// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

// PF-5: :macrobenchmark — Macrobenchmark cold-start leg + Baseline Profile
// generator (PF-M3). com.android.test module per the Android "Write a
// Macrobenchmark" setup: the tests run against the :app `benchmark` build
// type (minified, debug-signed) via targetProjectPath. Two tests live here:
//   - BaselineProfileGenerator: collects the startup profile; run it with
//     ./gradlew :app:generateBaselineProfile (device: Moto G, API 36 —
//     connected devices API 33+ need no root). The profile lands in
//     app/src/main/baseline-prof.txt; commit it — never hand-write one.
//   - StartupBenchmark: cold-start TTID, once without a profile and once
//     with it (CompilationMode.BaselineProfile). Run with
//     ./gradlew :macrobenchmark:connectedBenchmarkAndroidTest
// NOT run by CI — the android job runs only :app:testDebugUnitTest, and
// there is no emulator/device on the runner. Same limitation as PF-7's
// :microbenchmark; see docs/benchmarks/baseline-profile-runbook.md.
// The module build script itself IS evaluated by CI's Gradle configuration
// phase, so a syntax/reference break here still fails CI.

plugins {
    alias(libs.plugins.agp.test)
    // AGP 9 built-in Kotlin: org.jetbrains.kotlin.android must not be applied.
    // NOTE: do NOT apply the androidx.benchmark plugin here — it supports
    // only android library modules (CI: "The androidx.benchmark plugin
    // currently supports only android library modules... to run
    // macrobenchmarks, this plugin is not required"). The `benchmark`
    // build type the tests run under comes from the target :app via
    // targetProjectPath.
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.sovereign.lexiforge.macrobenchmark"
    compileSdk = 35

    // The app this module benchmarks. The `benchmark` build type the
    // tests run under comes from the target :app via targetProjectPath
    // (the androidx.benchmark plugin is library-only and is NOT applied
    // here — see the plugins block).
    targetProjectPath = ":app"

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.benchmark.junit4.AndroidBenchmarkRunner"
    }

    // No buildTypes block here: a com.android.test module takes its build
    // types from the target :app via targetProjectPath — referencing or
    // creating one here fails configuration (CI: getByName("benchmark")
    // -> "BuildType with name 'benchmark' not found"; create() with
    // initWith(release) -> "BuildType with name 'release' not found").
    // No matchingFallbacks either: this module has no project
    // dependencies, so there is nothing to fall back (:app carries the
    // rule for :benchmarkable).

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// AGP 9 built-in Kotlin: replaces android.kotlinOptions.jvmTarget.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // com.android.test modules put their tests in src/main, so these are
    // plain implementation dependencies (not androidTestImplementation).
    implementation(libs.benchmark.macro.junit4)
    implementation(libs.uiautomator)
    implementation(libs.test.ext.junit)
    // androidx.test.filters.LargeTest lives in runner, which ext-junit
    // does not put on the compile classpath.
    implementation(libs.test.runner)
    implementation(libs.junit)
}
