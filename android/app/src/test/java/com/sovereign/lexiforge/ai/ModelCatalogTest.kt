// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {
    @Test
    fun `catalog sha lookup is content based and case insensitive`() {
        val lite = GgufTier.LITE.expectedSha256
        assertTrue(GgufTier.isCatalogSha256(lite))
        assertTrue(GgufTier.isCatalogSha256(lite.uppercase()))
        assertTrue(GgufTier.isCatalogSha256(GgufTier.BALANCED.expectedSha256))
        assertFalse(GgufTier.isCatalogSha256("00".repeat(32)))
    }
}
