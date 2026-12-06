// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.util

import androidx.tracing.Trace

/**
 * PF-1 (PF-M1): thin wrappers over androidx.tracing so every hot-path slice
 * in the app shares one naming convention and one exception-safe shape.
 *
 * Section names are `LexiForge.<path>.<step>`; they show up verbatim in
 * Perfetto / system-trace flamegraphs. Sections are no-ops when tracing is
 * not active, so the cost on an untraced run is the single enabled-check
 * inside android.os.Trace.
 *
 * Slices are emitted in both debug and release builds. A release APK is only
 * attachable because the manifest declares
 * `<profileable android:shell="true"/>` (PF-M2); without it the shipped
 * build is a black box to the profiler.
 */
object PerfTrace {

    /**
     * One-time probe for whether the tracing API is usable in this runtime.
     * androidx.tracing.Trace calls into android.os.Trace, whose methods throw
     * RuntimeException ("Stub!") under JVM unit tests — the framework jar is
     * a stub, and Build.VERSION.SDK_INT is a compile-time constant, so the
     * library's own version check cannot save us there. On a real device
     * isEnabled() answers normally. If the probe throws, tracing is
     * unavailable here and every section degrades to a plain block() call;
     * production behaviour on device is unchanged.
     *
     * This is the fix for PR #37's first CI run: 25 tests failed with
     * RuntimeException the moment ensureOpen()/dossier paths went through
     * Trace.beginSection on the JVM.
     */
    @PublishedApi
    internal val tracingAvailable: Boolean by lazy {
        try {
            Trace.isEnabled()
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    /** Synchronous section; safe from a Composable gesture callback. */
    inline fun <T> section(name: String, block: () -> T): T {
        if (tracingAvailable) Trace.beginSection(name)
        try {
            return block()
        } finally {
            if (tracingAvailable) Trace.endSection()
        }
    }

    /** Suspending section for IO-bound work (lexicon queries, dossier load). */
    suspend fun <T> sectionSuspend(name: String, block: suspend () -> T): T {
        if (tracingAvailable) Trace.beginSection(name)
        try {
            return block()
        } finally {
            if (tracingAvailable) Trace.endSection()
        }
    }
}
