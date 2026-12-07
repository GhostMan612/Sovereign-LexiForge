// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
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
    compileSdk = 35
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.sovereign.lexiforge"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-alpha"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += "-DANDROID_STL=c++_shared"
                // NDK r27: align every app/llama shared library, not only bundled SQLite.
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
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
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
            version = "3.22.1"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    // M22: Android 12+ SplashScreen API (installSplashScreen in MainActivity).
    implementation("androidx.core:core-splashscreen:1.0.1")
    // PF-1 (PF-M1): androidx.tracing for the LexiForge.* trace sections on
    // the five hot paths (startup, GGUF, lexicon open, dossier, Mind Map).
    implementation("androidx.tracing:tracing-ktx:1.3.0")
    // GX-P1 (GX-M1, H-GX-1): JankStats + FrameMetrics telemetry. Corrected
    // pin is stable 1.0.0 (released 8 Oct 2025), NOT the book's
    // 1.0.0-beta01. FrameDataApi31 (overrun/GPU nanos) needs API 31+; the
    // Moto G (API 36) reports it, below 31 the tracker degrades to 0.
    implementation("androidx.metrics:metrics-performance:1.0.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")

    // Jetpack Compose Material 3 + Icons
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Room (User Studio DB: studio.db)
    // PB-P1 fallback (CI run 47698306540): Room 2.6.1's KSP compiler fails
    // under KSP 2.2.10 (`:app:kspDebugKotlin`, `unexpected jvm signature V`).
    // 2.8.5 is the latest stable 2.x (Sep 2026); 2.8.0 raised the library
    // minSdk to 23, harmless against this app's minSdk 26. room-ktx is an
    // empty artifact since 2.7 (merged into room-runtime); the line is kept
    // so the diff stays a one-line version bump.
    val roomVersion = "2.8.5"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // Lexicon only: OEM SQLite often omits FTS5. Room's studio.db keeps its own driver.
    implementation("androidx.sqlite:sqlite-bundled:2.6.2")

    // Coroutines & JSON
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    // R2 (closes X-m18): LeakCanary in debug builds only — heap-dump leak
    // detection on the Moto G; never ships in release.
    debugImplementation("com.squareup.leakcanary:leakcanary-android:2.14")

    testImplementation("junit:junit:4.13.2")
    testImplementation("io.mockk:mockk:1.13.12")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.3")
    // TQ-P1: provides the Context Room.inMemoryDatabaseBuilder requires
    // on the JVM (Room 2.6.1 has no Context-free JVM entry point).
    testImplementation("org.robolectric:robolectric:4.14.1")
}

