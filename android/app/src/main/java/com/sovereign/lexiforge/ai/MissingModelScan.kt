// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

/**
 * D14 missing-model scan (shared-store spec §5, §6): diff the app's
 * catalog against the shared-folder inventory (folder listing +
 * `models.json`) and list the catalog models that are missing — absent
 * from the folder, or present with a wrong size/hash (counts as missing:
 * re-download/verify).
 *
 * Pure and JVM-unit-testable: the inventory is passed in as plain data
 * ([InventoryFile]), so no SAF/DocumentFile is involved. The sheet
 * builds it from `SharedGgufStore.scan()` ([SharedGgufStore.ModelInfo]
 * carries the file's actual bytes and its known hash) and renders the
 * result with fit info and a download button per model; the
 * suggester's recommendation is flagged on the matching entry.
 * Downloads use the existing D6 flow and never auto-download without
 * the user's tap.
 */

/** One file in the shared-folder inventory: actual bytes + known hash (null when unknown). */
data class InventoryFile(
    val file: String,
    val bytes: Long?,
    val sha256: String?,
)

/** Why a catalog model counts as missing. */
enum class MissingReason {
    /** No file with the catalog name in the folder. */
    ABSENT,
    /** A file with the name exists but its size differs from the catalog pin. */
    WRONG_SIZE,
    /** A file with the name exists with a matching size but a known hash that differs from the catalog pin. */
    WRONG_HASH,
}

/** One catalog model missing from the shared folder, with fit info for the Models screen. */
data class MissingModel(
    val tier: GgufTier,
    val reason: MissingReason,
    /** Expected runtime RAM in MB from the spec §6 fit math, or null when it cannot be estimated. */
    val expectedRamMb: Long?,
    /** Whether the model fits this device (spec §6). */
    val fits: Boolean,
    /** True when this is the suggester's recommendation. */
    val recommended: Boolean,
)

object MissingModelScan {
    /**
     * Diff [catalog] against [inventory]. A tier is missing when no
     * inventory file has its name ([MissingReason.ABSENT]), when the
     * file's size differs from the catalog pin ([MissingReason.WRONG_SIZE]),
     * or when a known hash differs from the catalog pin
     * ([MissingReason.WRONG_HASH]). A file whose hash is unknown (no
     * index entry and the scan could not hash it) is NOT missing on hash
     * grounds — its size is the check, and the loader verifies its
     * SHA-256 before first load (spec D4/D8). [recommendedTier] is the
     * suggester's pick, flagged on the matching entry. Files in the
     * inventory that are not catalog tiers are ignored.
     */
    fun missingModels(
        catalog: List<GgufTier>,
        inventory: List<InventoryFile>,
        profile: DeviceProfile,
        recommendedTier: GgufTier?,
    ): List<MissingModel> {
        val byFile = inventory.associateBy { it.file }
        val candidates = GgufTier.catalogCandidates().associateBy { it.tier }
        // Shelved tiers (offered = false, LC-D1) are never reported missing.
        return catalog.filter { it.offered }.mapNotNull { tier ->
            val candidate = candidates[tier] ?: return@mapNotNull null
            val present = byFile[tier.fileName]
            val reason = when {
                present == null -> MissingReason.ABSENT
                present.bytes != null && present.bytes != tier.expectedBytes -> MissingReason.WRONG_SIZE
                present.sha256 != null && !present.sha256.equals(tier.expectedSha256, ignoreCase = true) ->
                    MissingReason.WRONG_HASH
                else -> return@mapNotNull null
            }
            MissingModel(
                tier = tier,
                reason = reason,
                expectedRamMb = ModelSuggester.expectedRamMb(candidate, tier.nCtx),
                fits = ModelSuggester.fits(candidate, profile),
                recommended = tier == recommendedTier,
            )
        }
    }
}
