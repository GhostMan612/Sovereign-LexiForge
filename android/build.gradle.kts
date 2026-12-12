// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

// P10: plugin versions live in android/gradle/libs.versions.toml — no hardcoded
// version remains in this file.
plugins {
    alias(libs.plugins.agp) apply false
    // AGP 9 built-in Kotlin: org.jetbrains.kotlin.android is NOT applied or
    // resolved anywhere (it conflicts with AGP's own kotlin extension).
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
}
