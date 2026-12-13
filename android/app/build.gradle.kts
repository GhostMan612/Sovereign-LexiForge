// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

// P10: every dependency/plugin version lives in android/gradle/libs.versions.toml —
// no hardcoded version remains in this file. SDK levels stay inline (they
// are config, not dependency versions); the NDK/CMake pins are catalog
// versions (libs.versions.ndk / libs.versions.cmake).

plugins {
    alias(libs.plugins.agp)
    // AGP 9 has built-in Kotlin support: applying org.jetbrains.kotlin.android
    // here now fails ("extension 'kotlin' already registered"). KGP still
    // provides the Compose compiler plugin and KSP.
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    // PF-5: Baseline Profile Gradle plugin — adds :app:generateBaselineProfile
    // and the `baselineProfile` dependency configuration (see dependencies).
    alias(libs.plugins.baselineprofile)
}

ksp {
    // K6: Room schema JSON export location. android/app/schemas/1.json is
    // generated on the next build and committed from a laptop build — see
    // docs/studio-migration-policy.md. Without this arg, exportSchema = true
    // warns and writes nothing.
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    // Android Gradle requires dot-separated lowercase namespace; project name is SovereignLexiForge
    namespace = "com.sovereign.lexiforge"
    // SE-M3: sqlcipher-android 4.21.0 requires compileSdk 36 (its AAR
    // metadata). targetSdk stays 35: this is a compile-time SDK only, no
    // runtime behavior change. CI must install platforms;android-36 too
    // (.github/workflows/ci.yml, Glenn-applied) or the build there fails.
    compileSdk = 36
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        applicationId = "com.sovereign.lexiforge"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        // Security hardening wave (13 Dec 2026): SQLCipher studio.db,
        // GGUF trust gate, provenance badge, Security card. Tag
        // v0.2.1-alpha (decision 13 Dec 2026; 0.1.1-security did not fit
        // the 0.2.x line). Notes: docs/releases/v0.2.1-alpha.md.
        versionName = "0.2.1-alpha"

        // TQ-m7 removed this as dead config; the sqlite-vec spike's on-device
        // instrumentation proof re-adds it with a real androidTest source set
        // (androidTest/.../SqliteVecSpikeTest.kt).
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += "-DANDROID_STL=c++_shared"
                // NDK r27: 16 KB page-size alignment for the OWN-BUILT lib
                // only (liblexiforge_llama.so). Prebuilt AAR .so files
                // (libc++_shared.so, libsqliteJni.so) are NOT aligned by
                // this flag — PB-m4: the old comment ("align every
                // app/llama shared library") over-claimed that. The
                // shipped .so files are proven by the PB-P2 release gate,
                // not by this flag; the NDK choice is PB-D1 (Glenn's call).
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
            }
        }

    }

    buildTypes {
        release {
            isMinifyEnabled = true
            // SE-P4 (SE-m2): resource shrinking (GD-M3's half — cited, not
            // re-filed) and explicit non-debuggable release. The default for
            // debuggable is already false for release; this is explicitness,
            // per Pack 3 §3.4's non-negotiable block.
            isShrinkResources = true
            isDebuggable = false
            // GD-P2/GD-M3: keep full native debug symbols so release crashes
            // stay retraceable via the mapping.txt / symbol upload. (SE-P4
            // #73 already landed isShrinkResources + the proguard trim, so
            // this PR adds only debugSymbolLevel here.)
            ndk {
                debugSymbolLevel = "FULL"
            }
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // PF-5: `benchmark` build type (Macrobenchmark docs, "Set up the
        // app"). A copy of release — minified, non-debuggable — signed with
        // the debug key so it installs on the Moto G. The :macrobenchmark
        // module targets this variant; the release build type itself keeps
        // no signing config (P2/GD-P2 signing route is still Glenn's call).
        // matchingFallbacks: :benchmarkable has no `benchmark` build type,
        // so it resolves to `release` (same rule as :macrobenchmark).
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // AGP 9 built-in Kotlin: android.kotlinOptions is gone; the Kotlin
    // compiler options live in the kotlin {} extension (below).
    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeCompiler {
        // PF-9: stability reports — written to build/compose-metrics and
        // build/compose-reports on every build. Read them to find unstable
        // classes before annotating further; not a gate, and the reports
        // are build outputs, never committed.
        metricsDestination = layout.buildDirectory.dir("compose-metrics")
        reportsDestination = layout.buildDirectory.dir("compose-reports")
    }

    testOptions {
        unitTests {
            // TQ-P1: Robolectric needs the merged resources + manifest on the
            // JVM test classpath (Room in-memory DB tests run under Robolectric).
            isIncludeAndroidResources = true
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = libs.versions.cmake.get()
        }
    }
}

// AGP 9 built-in Kotlin: the Kotlin compiler options that used to live in
// android.kotlinOptions. jvmTarget stays 17, matching compileOptions.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// TQ-m9 / S12 Route A: forward the shuffle seed into the JVM test JVMs.
// Absent (the CI default) the runner keeps the current order; the workflow
// step sets LEXIFORGE_SHUFFLE_SEED per run. See SeededOrderRunner +
// docs/decisions/jvm-test-shuffle-spec-2026-12-08.md. (UnitTestOptions has
// no systemProperty API, so this goes on the Gradle Test task, not in
// testOptions.)
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    systemProperty(
        "lexiforge.shuffle.seed",
        System.getenv("LEXIFORGE_SHUFFLE_SEED") ?: "",
    )
}

dependencies {
    // PF-7: LyricSyllableCounter moved to :benchmarkable (same Kotlin
    // package) so :microbenchmark can measure it; :app keeps using it
    // unchanged. See docs/benchmarks/ratchet.md.
    implementation(project(":benchmarkable"))
    implementation(platform(libs.compose.bom))
    implementation(libs.core.ktx)
    // M22: Android 12+ SplashScreen API (installSplashScreen in MainActivity).
    implementation(libs.core.splashscreen)
    // PF-1 (PF-M1): androidx.tracing for the LexiForge.* trace sections on
    // the five hot paths (startup, GGUF, lexicon open, dossier, Mind Map).
    implementation(libs.tracing.ktx)
    // GX-P1 (GX-M1, H-GX-1): JankStats + FrameMetrics telemetry. Corrected
    // pin is stable 1.0.0 (released 8 Oct 2025), NOT the book's
    // 1.0.0-beta01. FrameDataApi31 (overrun/GPU nanos) needs API 31+; the
    // Moto G (API 36) reports it, below 31 the tracker degrades to 0.
    implementation(libs.metrics.performance)
    // PF-5: ProfilerInstaller 1.3+ in the target app (Macrobenchmark docs,
    // "Set up the app") — profile capture/reset and shader-cache clearing.
    implementation(libs.profileinstaller)
    // PF-5: the Baseline Profile generator lives in :macrobenchmark; this
    // wires :app:generateBaselineProfile to it.
    baselineProfile(project(":macrobenchmark"))
    implementation(libs.activity.compose)
    implementation(libs.documentfile)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)

    // Jetpack Compose Material 3 + Icons
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)

    // Room (User Studio DB: studio.db). Version + bump rationale live in
    // android/gradle/libs.versions.toml (room = 2.8.5, PB-P1 fallback).
    // room-ktx is an empty artifact since 2.7 (merged into room-runtime);
    // the line is kept so the diff stays a one-line version bump.
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Lexicon only: OEM SQLite often omits FTS5. Room's studio.db keeps its own driver.
    implementation(libs.sqlite.bundled)

    // SE-M3: SQLCipher encrypts studio.db at rest (user-authored maps, lyrics,
    // pins). The key is random, wrapped by Android Keystore, never on disk in
    // plaintext. See docs/decisions/se-m3-key-custody-design.md and
    // data/studio/StudioDatabaseKeyManager.kt.
    implementation(libs.sqlcipher.android)

    // Coroutines & JSON
    implementation(libs.coroutines.android)
    // P9 DataStore half (T1-10): Preferences DataStore +
    // SharedPreferencesMigration for AiSettings (option A from PR #155).
    // The Keystore API-key store is untouched.
    implementation(libs.datastore.preferences)
    implementation(libs.okhttp)

    // P4 (REA auto-copy, PocketPal MIT): WorkManager, the <API 34 scheduler
    // for the resumable download engine (JobScheduler user-initiated jobs
    // carry API 34+).
    implementation(libs.work.runtime)

    debugImplementation(libs.compose.ui.tooling)
    // R2 (closes X-m18): LeakCanary in debug builds only — heap-dump leak
    // detection on the Moto G; never ships in release.
    debugImplementation(libs.leakcanary.android)

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.json)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.sqlite.jdbc)
    // TQ-P1: provides the Context Room.inMemoryDatabaseBuilder requires
    // on the JVM (Room 2.6.1 has no Context-free JVM entry point).
    testImplementation(libs.robolectric)

    // sqlite-vec spike: on-device instrumentation proof (vec0 loads in the
    // app's bundled SQLite and answers a KNN query).
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.test.ext.junit)
    androidTestImplementation(libs.test.runner)
}
