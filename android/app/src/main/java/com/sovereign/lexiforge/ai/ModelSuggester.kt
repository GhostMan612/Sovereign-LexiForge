// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

/** Device profile for fit math. All values come from [DeviceSpecInspector] on device. */
data class DeviceProfile(
    val totalRamMb: Long,
    val availableRamMb: Long,
    val cpuCores: Int,
)

/** One model the suggester can recommend: a scanned present file, a catalog tier, or both. */
data class ModelCandidate(
    val file: String,
    val name: String?,
    val paramsB: Double?,
    val bytes: Long?,
    val quant: String?,
    val fileType: Int?,
    val verified: Boolean,
    val present: Boolean,
    val tier: GgufTier?,
)

sealed interface Suggestion {
    data class Recommended(val candidate: ModelCandidate, val expectedRamMb: Long, val reason: String) : Suggestion
    data class NoneAvailable(val reason: String) : Suggestion
}

/**
 * Device-fit suggester (shared-store spec §6). Pure and JVM-unit-testable.
 *
 * Fit estimate: weights bytes ≈ params × bits-per-weight (from the GGUF
 * file type, Q4_K_M ≈ 4.85 bits) × 1.15 overhead, plus a KV reserve of
 * ~128 KB per context token (nCtx from the catalog tier where known).
 * A model fits when its estimate is within currently available RAM.
 * Hard cap: a 3B+ model is never suggested on a device with 8 GB RAM or
 * less — PRO is an 8 GB+ tier, so on the 4 GB Moto G the largest
 * suggestible model is BALANCED (1.5B).
 */
object ModelSuggester {
    /** 3B+ models require more than this much total RAM to ever be suggested. */
    const val MIN_RAM_MB_FOR_3B = 7168L

    /** Overhead multiplier on weights bytes (allocator fragmentation, runtime, KV slack). */
    private const val OVERHEAD_FACTOR = 1.15

    /** KV reserve per context token, in bytes (estimate: ~128 KB/token). */
    private const val KV_BYTES_PER_TOKEN = 128L * 1024L

    private const val MB = 1024L * 1024L

    /** Largest parameter count (billions) suggestible on a device with [totalRamMb]. */
    fun maxParamsB(totalRamMb: Long): Double =
        if (totalRamMb > MIN_RAM_MB_FOR_3B) Double.MAX_VALUE else 2.0

    /** Estimated runtime RAM for a candidate, in MB. Null params means "cannot estimate". */
    fun expectedRamMb(candidate: ModelCandidate, nCtx: Int): Long? {
        val paramsB = candidate.paramsB ?: return null
        val bits = candidate.fileType?.let { GgufHeaderParser.bitsPerWeight(it) } ?: 4.85
        val weightsBytes = paramsB * 1_000_000_000.0 * bits / 8.0
        val kvBytes = nCtx.toLong() * KV_BYTES_PER_TOKEN
        return ((weightsBytes * OVERHEAD_FACTOR + kvBytes) / MB).toLong()
    }

    private fun nCtxFor(candidate: ModelCandidate): Int = candidate.tier?.nCtx ?: 2048

    fun fits(candidate: ModelCandidate, profile: DeviceProfile): Boolean {
        val paramsB = candidate.paramsB ?: return false
        if (paramsB >= 3.0 && profile.totalRamMb <= MIN_RAM_MB_FOR_3B) return false
        if (paramsB > maxParamsB(profile.totalRamMb)) return false
        val expected = expectedRamMb(candidate, nCtxFor(candidate)) ?: return false
        return expected <= profile.availableRamMb
    }

    /**
     * Prefer a verified model already present in the shared folder (largest
     * fitting one, matching the provider's pick); otherwise recommend the
     * smallest catalog tier that fits, so a new user downloads the least
     * the device can run. Never auto-downloads — the caller shows the
     * recommendation and waits for a tap. If nothing fits, say so plainly.
     */
    fun suggest(candidates: List<ModelCandidate>, profile: DeviceProfile): Suggestion {
        // LC-D1: shelved tiers (offered = false) are never suggested, even
        // when a verified file is already present on an 8GB+ device.
        val fitting = candidates.filter { it.tier?.offered != false && fits(it, profile) }
        val presentVerified = fitting.filter { it.present && it.verified }
        if (presentVerified.isNotEmpty()) {
            val best = presentVerified.maxWithOrNull(
                compareBy<ModelCandidate> { it.paramsB ?: 0.0 }.thenBy { it.bytes ?: 0L },
            )!!
            val expected = expectedRamMb(best, nCtxFor(best)) ?: 0L
            return Suggestion.Recommended(
                candidate = best,
                expectedRamMb = expected,
                reason = "Already in your shared folder — verified, " +
                    "${formatSizeMb(best.bytes)} on disk, ~${expected} MB RAM.",
            )
        }
        val downloadable = fitting.filter { !it.present }
        if (downloadable.isNotEmpty()) {
            val smallest = downloadable.minWithOrNull(
                compareBy<ModelCandidate> { it.paramsB ?: Double.MAX_VALUE }.thenBy { it.bytes ?: Long.MAX_VALUE },
            )!!
            val expected = expectedRamMb(smallest, nCtxFor(smallest)) ?: 0L
            return Suggestion.Recommended(
                candidate = smallest,
                expectedRamMb = expected,
                reason = "Fits this device — ${formatSizeMb(smallest.bytes)} download, ~${expected} MB RAM. " +
                    "Tap Download to fetch it once into the shared folder.",
            )
        }
        val largestFittingParams = fitting.maxOfOrNull { it.paramsB ?: 0.0 }
        return Suggestion.NoneAvailable(
            if (candidates.isEmpty()) {
                "No models found. Pick a model below to download it once into the shared folder."
            } else if (largestFittingParams == null) {
                "No model fits this device's available RAM " +
                    "(${profile.availableRamMb} MB free). Free space or use a smaller model."
            } else {
                "No model fits this device's available RAM " +
                    "(${profile.availableRamMb} MB free). The smallest model needs more than that — " +
                    "free memory before downloading."
            },
        )
    }

    private fun formatSizeMb(bytes: Long?): String {
        if (bytes == null) return "unknown size"
        return if (bytes >= MB) "${bytes / MB} MB" else "${bytes / 1024} KB"
    }
}
