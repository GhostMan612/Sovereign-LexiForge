// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fit math and suggestion order. The Moto G 2025 profile (4 GB total,
 * ~1.8 GB available) is the hard case: LITE and BALANCED fit, PRO never
 * does. An 8 GB device may take PRO.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ModelSuggesterTest {

    /** Moto G 2025: 4 GB RAM, Dimensity 6300, 2 performance cores. */
    private val motoG = DeviceProfile(totalRamMb = 3900L, availableRamMb = 1800L, cpuCores = 8)
    private val eightGb = DeviceProfile(totalRamMb = 8192L, availableRamMb = 6000L, cpuCores = 8)

    private fun catalog() = GgufTier.catalogCandidates()

    private fun presentVerified(tier: GgufTier) = ModelCandidate(
        file = tier.fileName,
        name = tier.label,
        paramsB = tier.paramsB,
        bytes = tier.expectedBytes,
        quant = "Q4_K_M",
        fileType = 15,
        verified = true,
        present = true,
        tier = tier,
    )

    @Test
    fun `maxParamsB caps at 2B on 4GB and opens above 8GB`() {
        assertEquals(2.0, ModelSuggester.maxParamsB(3900L), 0.0)
        assertEquals(2.0, ModelSuggester.maxParamsB(7168L), 0.0)
        assertEquals(Double.MAX_VALUE, ModelSuggester.maxParamsB(8192L), 0.0)
    }

    @Test
    fun `expectedRamMb for LITE at nCtx 1024 is about 460 MB`() {
        val lite = GgufTier.catalogCandidates().first { it.tier == GgufTier.LITE }
        assertEquals(460L, ModelSuggester.expectedRamMb(lite, 1024))
    }

    @Test
    fun `expectedRamMb is null without a param count`() {
        val unknown = ModelCandidate("x.gguf", null, null, null, null, null, false, true, null)
        assertEquals(null, ModelSuggester.expectedRamMb(unknown, 2048))
    }

    @Test
    fun `fits rejects 3B on the Moto G and accepts it on 8GB`() {
        // PRO is shelved (LC-D1) so it is no longer a catalog candidate;
        // build the candidate by hand to keep testing the fit math itself.
        val pro = ModelCandidate(
            file = GgufTier.PRO.fileName,
            name = GgufTier.PRO.label,
            paramsB = GgufTier.PRO.paramsB,
            bytes = GgufTier.PRO.expectedBytes,
            quant = "Q4_K_M",
            fileType = 15,
            verified = false,
            present = false,
            tier = GgufTier.PRO,
        )
        assertFalse(ModelSuggester.fits(pro, motoG))
        assertTrue(ModelSuggester.fits(pro, eightGb))
    }

    @Test
    fun `shelved PRO tier is never a catalog candidate or suggestion`() {
        assertFalse(GgufTier.PRO.offered)
        assertTrue(catalog().none { it.tier == GgufTier.PRO })
        // Even with a verified PRO file present on an 8GB device, the
        // suggester must not pick it while shelved.
        val suggestion = ModelSuggester.suggest(catalog() + presentVerified(GgufTier.PRO), eightGb)
        assertTrue(suggestion is Suggestion.Recommended)
        assert(GgufTier.PRO != (suggestion as Suggestion.Recommended).candidate.tier) {
            "shelved PRO must never be suggested"
        }
    }

    @Test
    fun `fits rejects a model larger than available RAM`() {
        val lite = catalog().first { it.tier == GgufTier.LITE }
        assertFalse(ModelSuggester.fits(lite, motoG.copy(availableRamMb = 100L)))
        assertTrue(ModelSuggester.fits(lite, motoG))
    }

    @Test
    fun `fits rejects a candidate with no param count`() {
        val unknown = ModelCandidate("x.gguf", null, null, null, null, null, false, true, null)
        assertFalse(ModelSuggester.fits(unknown, eightGb))
    }

    @Test
    fun `moto G with verified LITE present suggests LITE present`() {
        val suggestion = ModelSuggester.suggest(catalog() + presentVerified(GgufTier.LITE), motoG)
        assertTrue(suggestion is Suggestion.Recommended)
        val recommended = suggestion as Suggestion.Recommended
        assertEquals(GgufTier.LITE.fileName, recommended.candidate.file)
        assertTrue(recommended.candidate.present)
        assertTrue(recommended.candidate.verified)
    }

    @Test
    fun `moto G with verified BALANCED present suggests BALANCED over LITE`() {
        val suggestion = ModelSuggester.suggest(
            catalog() + presentVerified(GgufTier.LITE) + presentVerified(GgufTier.BALANCED),
            motoG,
        )
        assertTrue(suggestion is Suggestion.Recommended)
        assertEquals(GgufTier.BALANCED.fileName, (suggestion as Suggestion.Recommended).candidate.file)
    }

    @Test
    fun `moto G with nothing present suggests the smallest fitting download LITE`() {
        val suggestion = ModelSuggester.suggest(catalog(), motoG)
        assertTrue(suggestion is Suggestion.Recommended)
        val recommended = suggestion as Suggestion.Recommended
        assertEquals(GgufTier.LITE.fileName, recommended.candidate.file)
        assertFalse(recommended.candidate.present)
    }

    @Test
    fun `8GB device with verified PRO present does not suggest shelved PRO`() {
        // LC-D1: PRO is shelved, so the suggestion falls back to the
        // smallest fitting downloadable tier (LITE) even when a verified
        // PRO file sits in the shared folder.
        val suggestion = ModelSuggester.suggest(catalog() + presentVerified(GgufTier.PRO), eightGb)
        assertTrue(suggestion is Suggestion.Recommended)
        assertEquals(GgufTier.LITE.fileName, (suggestion as Suggestion.Recommended).candidate.file)
    }

    @Test
    fun `nothing fits yields NoneAvailable and says so plainly`() {
        val suggestion = ModelSuggester.suggest(catalog(), motoG.copy(availableRamMb = 100L))
        assertTrue(suggestion is Suggestion.NoneAvailable)
        assertTrue((suggestion as Suggestion.NoneAvailable).reason.contains("available RAM"))
    }

    @Test
    fun `no candidates yields NoneAvailable`() {
        val suggestion = ModelSuggester.suggest(emptyList(), motoG)
        assertTrue(suggestion is Suggestion.NoneAvailable)
    }

    @Test
    fun `unverified present model is not suggested over a fitting download`() {
        val unverified = presentVerified(GgufTier.BALANCED).copy(verified = false)
        val suggestion = ModelSuggester.suggest(catalog() + unverified, motoG)
        assertTrue(suggestion is Suggestion.Recommended)
        // The only verified present model is none, so the recommendation is
        // the smallest fitting download — LITE — not the unverified file.
        val recommended = suggestion as Suggestion.Recommended
        assertEquals(GgufTier.LITE.fileName, recommended.candidate.file)
        assertFalse(recommended.candidate.present)
    }
}
