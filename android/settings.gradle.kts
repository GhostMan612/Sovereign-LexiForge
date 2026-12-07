// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "SovereignLexiForge"
include(":app")
// PF-7: :benchmarkable holds the pure-Kotlin hot paths the
// :microbenchmark module measures; :microbenchmark is the Android Studio
// "Benchmark > Microbenchmark" wizard shape (see docs/benchmarks/ratchet.md).
include(":benchmarkable")
include(":microbenchmark")
// PF-5: :macrobenchmark is a com.android.test module (Macrobenchmark docs:
// "Macrobenchmarks require a com.android.test module") holding the
// BaselineProfileGenerator + the cold-start StartupBenchmark.
include(":macrobenchmark")
