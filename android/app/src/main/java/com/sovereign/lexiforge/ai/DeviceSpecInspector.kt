// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import java.io.File
import kotlin.math.roundToInt

data class DeviceSpec(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val freeStorageMb: Long,
    val abis: List<String>,
    val cpuCores: Int,
    val cpuFeatures: List<String>,
    val tier: GgufTier,
    /**
     * P-core count, measured ONCE by [DeviceSpecInspector.inspect] (P9).
     * It used to be a getter that re-read sysfs on every access — file
     * I/O on whatever thread read the spec, including Main at provider
     * construction. Freezing it at inspect time is the safe direction
     * (a core coming online later leaves the count under, never over);
     * a re-inspect picks it up, and no code path re-inspects today.
     */
    val safeThreads: Int,
) {
    val recommendedNctx: Int get() = tier.nCtx
}

/** Reads real memory, storage and CPU data and maps it to a GGUF tier. */
class DeviceSpecInspector(private val context: Context) {
    fun inspect(): DeviceSpec {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().apply { manager.getMemoryInfo(this) }
        val stats = StatFs(context.filesDir.path)
        val cpuInfo = runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("")
        val features = buildList {
            if (cpuInfo.contains("asimddp", ignoreCase = true)) add("asimddp")
            if (cpuInfo.contains("fphp", ignoreCase = true)) add("fphp")
        }
        val totalMb = memory.totalMem / MB
        return DeviceSpec(
            totalRamMb = totalMb,
            availableRamMb = memory.availMem / MB,
            freeStorageMb = (stats.availableBytes / MB),
            abis = Build.SUPPORTED_ABIS.toList(),
            cpuCores = Runtime.getRuntime().availableProcessors(),
            cpuFeatures = features,
            tier = tierForRamMb(totalMb),
            // P9: measured here, on the inspector's thread — never re-read
            // per access (see DeviceSpec.safeThreads).
            safeThreads = detectPerformanceCores(),
        )
    }

    companion object {
        private const val MB = 1024L * 1024L

        /** Pure tier mapping so it can be unit-tested without an Android device. */
        fun tierForRamMb(totalRamMb: Long): GgufTier = when {
            totalRamMb <= 4096L -> GgufTier.LITE
            totalRamMb <= 7168L -> GgufTier.BALANCED
            else -> GgufTier.PRO
        }

        /**
         * Safe fallback when the P-core count cannot be measured (sysfs
         * unreadable — SELinux, missing cpufreq dir, offlined core). This is
         * the 2P+6E value, NEVER derived from the core count by halving:
         * a cores-derived fallback IS the LA-M1 defect (audit #22 BG-M1).
         * Keep in step with LocalGgufLlmProvider.DEFAULT_N_THREADS.
         */
        const val FALLBACK_PERFORMANCE_CORES = 2

        /**
         * P-core clustering threshold (Pack 6 §6.1). A TUNING CONSTANT, not a
         * measurement (audit #22 BG-m1) — validate against the Moto G freq
         * table (BG-P2 / LA-P8 device leg) before treating it as settled.
         */
        private const val P_CORE_FREQ_FRACTION = 0.85

        /**
         * Pure, unit-testable core of the detector. [freqsKHz] is the
         * cpuinfo_max_freq of each online CPU, in kHz. Counts cores at or
         * above 85% of the fastest core, clamped 1..4 (audit #22 BG-m2:
         * floor 1 wins for a measured count — a genuine 1-P-core device
         * must not be floored to 2). Empty input means "could not measure"
         * -> safe fallback 2.
         */
        fun performanceCoresFromFreqs(freqsKHz: List<Long>): Int {
            if (freqsKHz.isEmpty()) return FALLBACK_PERFORMANCE_CORES
            val maxFreq = freqsKHz.max()
            return freqsKHz.count { it >= (maxFreq * P_CORE_FREQ_FRACTION).toLong() }
                .coerceIn(1, 4)
        }

        /**
         * Live detector. Reads
         * /sys/devices/system/cpu/cpu[i]/cpufreq/cpuinfo_max_freq for each
         * online CPU; any per-core read failure drops that core
         * (mapNotNull), and a total failure returns
         * FALLBACK_PERFORMANCE_CORES. Never returns a cores-derived
         * estimate. Note: an offlined P-core has no cpufreq dir, so the
         * detector can undercount (safe direction — fewer threads, not
         * oversubscribed) and self-corrects when the core comes online.
         */
        fun detectPerformanceCores(): Int {
            val freqs = (0 until Runtime.getRuntime().availableProcessors()).mapNotNull { i ->
                runCatching {
                    File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
                        .readText().trim().toLong()
                }.getOrNull()
            }
            return performanceCoresFromFreqs(freqs)
        }

        fun freeStorageMb(path: File): Long = StatFs(path.path).availableBytes / MB

        fun formatMb(mb: Long): String = if (mb >= 1024) {
            "${(mb / 1024f).roundToInt()} GB"
        } else {
            "$mb MB"
        }
    }
}
