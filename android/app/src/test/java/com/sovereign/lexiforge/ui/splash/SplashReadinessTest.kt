// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.splash
import org.junit.runner.RunWith

import com.sovereign.lexiforge.ai.AiEngineMode
import com.sovereign.lexiforge.ai.GgufTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Splash gate, model half (audit M6 / m12 / m39): the mode-aware decision in
 * [checkModelReadiness] is pure, so it is covered here without Android.
 * The lexicon half ([checkSplashReadiness]) needs a real LexiForgeApp and is
 * covered by hosted CI compilation plus the on-device path only.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class SplashReadinessTest {
    private val lite = GgufTier.LITE.fileName to GgufTier.LITE.expectedBytes
    private val balanced = GgufTier.BALANCED.fileName to GgufTier.BALANCED.expectedBytes
    private val pro = GgufTier.PRO.fileName to GgufTier.PRO.expectedBytes

    @Test fun `offline fast path needs no model and no key`() {
        assertNull(
            checkModelReadiness(
                mode = AiEngineMode.OFFLINE_FAST_PATH,
                apiKey = "",
                apiKeyError = null,
                installedModels = emptyList(),
                selectedGgufFile = null,
                maxTier = GgufTier.LITE,
            ),
        )
    }

    @Test fun `onboard mode with no installed model is not ready`() {
        assertNotNull(
            checkModelReadiness(
                mode = AiEngineMode.ONBOARD_GGUF,
                apiKey = "",
                apiKeyError = null,
                installedModels = emptyList(),
                selectedGgufFile = null,
                maxTier = GgufTier.LITE,
            ),
        )
    }

    @Test fun `onboard mode is ready when a compatible model is installed`() {
        assertNull(
            checkModelReadiness(
                mode = AiEngineMode.ONBOARD_GGUF,
                apiKey = "",
                apiKeyError = null,
                installedModels = listOf(lite),
                selectedGgufFile = null,
                maxTier = GgufTier.LITE,
            ),
        )
    }

    @Test fun `onboard mode is ready when the selected model is installed`() {
        assertNull(
            checkModelReadiness(
                mode = AiEngineMode.ONBOARD_GGUF,
                apiKey = "",
                apiKeyError = null,
                installedModels = listOf(lite, balanced),
                selectedGgufFile = GgufTier.BALANCED.fileName,
                maxTier = GgufTier.BALANCED,
            ),
        )
    }

    @Test fun `onboard mode falls back to a compatible installed model when the selection is missing`() {
        assertNull(
            checkModelReadiness(
                mode = AiEngineMode.ONBOARD_GGUF,
                apiKey = "",
                apiKeyError = null,
                installedModels = listOf(lite),
                selectedGgufFile = GgufTier.PRO.fileName,
                maxTier = GgufTier.LITE,
            ),
        )
    }

    @Test fun `onboard mode follows the provider smallest-installed fallback when nothing fits RAM`() {
        // LocalGgufLlmProvider.selectModelFile returns the smallest installed
        // file rather than nothing when no tier fits RAM; the gate agrees
        // with turn time instead of inventing a stricter rule.
        assertNull(
            checkModelReadiness(
                mode = AiEngineMode.ONBOARD_GGUF,
                apiKey = "",
                apiKeyError = null,
                installedModels = listOf(pro),
                selectedGgufFile = null,
                maxTier = GgufTier.LITE,
            ),
        )
    }

    @Test fun `cloud mode with a saved key is ready`() {
        assertNull(
            checkModelReadiness(
                mode = AiEngineMode.CLOUD_AI,
                apiKey = "sk-test",
                apiKeyError = null,
                installedModels = emptyList(),
                selectedGgufFile = null,
                maxTier = GgufTier.LITE,
            ),
        )
    }

    @Test fun `cloud mode with a blank key is not ready`() {
        assertNotNull(
            checkModelReadiness(
                mode = AiEngineMode.CLOUD_AI,
                apiKey = "",
                apiKeyError = null,
                installedModels = emptyList(),
                selectedGgufFile = null,
                maxTier = GgufTier.LITE,
            ),
        )
    }

    @Test fun `cloud mode surfaces the unreadable-key error instead of the generic message`() {
        assertEquals(
            "Saved cloud key could not be opened securely. Re-enter it and tap Apply.",
            checkModelReadiness(
                mode = AiEngineMode.CLOUD_AI,
                apiKey = "",
                apiKeyError = "Saved cloud key could not be opened securely. Re-enter it and tap Apply.",
                installedModels = emptyList(),
                selectedGgufFile = null,
                maxTier = GgufTier.LITE,
            ),
        )
    }
}
