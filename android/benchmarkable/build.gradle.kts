// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

// PF-7: :benchmarkable — the pure-Kotlin hot paths the :microbenchmark
// module measures, kept in their own library module per the Android
// "Write a Microbenchmark" full-setup shape (:app, :microbenchmark,
// :benchmarkable). Only code with no Android, Room, or network dependency
// belongs here; LyricSyllableCounter is the first (and currently only)
// resident. :app depends on this module and keeps using the same Kotlin
// package, so no call site changes.

plugins {
    alias(libs.plugins.agp.library)
}

android {
    namespace = "com.sovereign.lexiforge.benchmarkable"
    compileSdk = 35

    defaultConfig {
        minSdk = 26
    }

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
