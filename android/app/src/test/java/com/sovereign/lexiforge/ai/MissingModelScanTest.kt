// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D14 missing-model scan (shared-store spec §5, §6): diff the catalog
 * against the shared-folder inventory. All pure — no Android calls —
 * so it runs on the JVM. The Models-screen rendering and the on-device
 * free-space reading only run on a device (see
 * docs/shared-gguf-store-device-checks.md).
 */
class MissingModelScanTest {

    /** Moto G 2025 profile: 4 GB total, 2 GB available. */
    private val motoG = DeviceProfile(totalRamMb = 4096, availableRamMb = 2048, cpuCores = 8)

    /** 16 GB device profile: PRO fits here. */
    private val bigDevice = DeviceProfile(totalRamMb = 16384, availableRamMb = 12000, cpuCores = 8)

    private fun inventoryFor(tier: GgufTier, bytes: Long? = tier.expectedBytes, sha256: String? = tier.expectedSha256) =
        InventoryFile(file = tier.fileName, bytes = bytes, sha256 = sha256)

    private fun missing(
        inventory: List<InventoryFile>,
        profile: DeviceProfile = motoG,
        recommendedTier: GgufTier? = null,
    ): List<MissingModel> =
        MissingModelScan.missingModels(GgufTier.entries, inventory, profile, recommendedTier)

    @Test fun `empty inventory lists every catalog tier as absent`() {
        val result = missing(emptyList())
        assertEquals(GgufTier.entries.size, result.size)
        assertTrue(result.all { it.reason == MissingReason.ABSENT })
        assertEquals(listOf(GgufTier.LITE, GgufTier.BALANCED, GgufTier.PRO), result.map { it.tier })
    }

    @Test fun `present file with matching size and hash is not missing`() {
        val result = missing(listOf(inventoryFor(GgufTier.LITE)))
        assertEquals(listOf(GgufTier.BALANCED, GgufTier.PRO), result.map { it.tier })
    }

    @Test fun `present file with wrong size is missing with WRONG_SIZE`() {
        val result = missing(listOf(inventoryFor(GgufTier.LITE, bytes = GgufTier.LITE.expectedBytes - 1)))
        val lite = result.first { it.tier == GgufTier.LITE }
        assertEquals(MissingReason.WRONG_SIZE, lite.reason)
    }

    @Test fun `present file with wrong hash is missing with WRONG_HASH`() {
        val result = missing(listOf(inventoryFor(GgufTier.BALANCED, sha256 = "0".repeat(64))))
        val balanced = result.first { it.tier == GgufTier.BALANCED }
        assertEquals(MissingReason.WRONG_HASH, balanced.reason)
    }

    @Test fun `present file with matching size and unknown hash is not missing`() {
        // No index entry and the scan could not hash it: the size is the
        // check, and the loader verifies the SHA-256 before first load
        // (spec D4/D8) — an unknown hash is not a wrong hash.
        val result = missing(listOf(inventoryFor(GgufTier.LITE, sha256 = null)))
        assertFalse(result.any { it.tier == GgufTier.LITE })
    }

    @Test fun `hash comparison is case-insensitive`() {
        val result = missing(listOf(inventoryFor(GgufTier.LITE, sha256 = GgufTier.LITE.expectedSha256.uppercase())))
        assertFalse(result.any { it.tier == GgufTier.LITE })
    }

    @Test fun `wrong size takes precedence over wrong hash`() {
        val result = missing(
            listOf(inventoryFor(GgufTier.LITE, bytes = 1L, sha256 = "0".repeat(64))),
        )
        assertEquals(MissingReason.WRONG_SIZE, result.first { it.tier == GgufTier.LITE }.reason)
    }

    @Test fun `non-catalog inventory files are ignored`() {
        val result = missing(listOf(InventoryFile("some-other-model.gguf", 123L, "a".repeat(64))))
        assertEquals(listOf(GgufTier.LITE, GgufTier.BALANCED, GgufTier.PRO), result.map { it.tier })
    }

    @Test fun `fit info follows the spec section 6 math on the Moto G profile`() {
        val result = missing(emptyList())
        val lite = result.first { it.tier == GgufTier.LITE }
        val balanced = result.first { it.tier == GgufTier.BALANCED }
        val pro = result.first { it.tier == GgufTier.PRO }
        assertNotNull(lite.expectedRamMb)
        assertNotNull(balanced.expectedRamMb)
        assertNotNull(pro.expectedRamMb)
        assertTrue("LITE must fit the Moto G", lite.fits)
        assertTrue("BALANCED must fit the Moto G", balanced.fits)
        assertFalse("PRO must never fit a 4 GB device", pro.fits)
        assertTrue(lite.expectedRamMb!! < balanced.expectedRamMb!!)
        assertTrue(balanced.expectedRamMb!! < pro.expectedRamMb!!)
    }

    @Test fun `PRO fits a 16 GB device`() {
        val result = missing(emptyList(), profile = bigDevice)
        assertTrue(result.first { it.tier == GgufTier.PRO }.fits)
    }

    @Test fun `the recommended tier is flagged and only it is flagged`() {
        val result = missing(emptyList(), recommendedTier = GgufTier.BALANCED)
        assertTrue(result.first { it.tier == GgufTier.BALANCED }.recommended)
        assertFalse(result.first { it.tier == GgufTier.LITE }.recommended)
        assertFalse(result.first { it.tier == GgufTier.PRO }.recommended)
    }

    @Test fun `no recommendation flags nothing`() {
        val result = missing(emptyList(), recommendedTier = null)
        assertTrue(result.none { it.recommended })
    }
}
