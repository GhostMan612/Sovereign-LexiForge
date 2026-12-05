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

    /** Synchronous section; safe from a Composable gesture callback. */
    inline fun <T> section(name: String, block: () -> T): T {
        Trace.beginSection(name)
        try {
            return block()
        } finally {
            Trace.endSection()
        }
    }

    /** Suspending section for IO-bound work (lexicon queries, dossier load). */
    suspend fun <T> sectionSuspend(name: String, block: suspend () -> T): T {
        Trace.beginSection(name)
        try {
            return block()
        } finally {
            Trace.endSection()
        }
    }
}
