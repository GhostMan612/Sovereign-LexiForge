// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.settings
import org.junit.runner.RunWith

import com.sovereign.lexiforge.ai.AiConfig
import com.sovereign.lexiforge.ai.AiEngineMode
import org.junit.Assert.assertEquals
import org.junit.Test

/** SW-l9: a mode-chip tap must not silently apply or discard unapplied text drafts. */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class SettingsDraftTest {
    private val saved = AiConfig(
        engineMode = AiEngineMode.OFFLINE_FAST_PATH,
        baseUrl = "https://api.openai.com/v1",
        model = "gpt-4o-mini",
        apiKey = "",
    )

    @Test fun `mode change keeps the saved url model and key and ignores drafts`() {
        val resolved = resolveSettingsUpdate(
            current = saved,
            next = saved.copy(engineMode = AiEngineMode.CLOUD_AI),
            draftBaseUrl = "http://not-https.example",
            draftModel = "half-typed-model",
            draftApiKey = "sk-draft",
            foldDrafts = false,
            freshSelectedGgufFile = null,
        )
        assertEquals(AiEngineMode.CLOUD_AI, resolved.engineMode)
        assertEquals("https://api.openai.com/v1", resolved.baseUrl)
        assertEquals("gpt-4o-mini", resolved.model)
        assertEquals("", resolved.apiKey)
    }

    @Test fun `apply folds trimmed drafts in`() {
        val resolved = resolveSettingsUpdate(
            current = saved,
            next = saved.copy(engineMode = AiEngineMode.CLOUD_AI),
            draftBaseUrl = "  https://proxy.example/v1  ",
            draftModel = "  gpt-4.1-mini ",
            draftApiKey = " sk-live ",
            foldDrafts = true,
            freshSelectedGgufFile = null,
        )
        assertEquals(AiEngineMode.CLOUD_AI, resolved.engineMode)
        assertEquals("https://proxy.example/v1", resolved.baseUrl)
        assertEquals("gpt-4.1-mini", resolved.model)
        assertEquals("sk-live", resolved.apiKey)
    }

    @Test fun `freshest gguf selection always wins over the stale copy`() {
        val stale = saved.copy(selectedGgufFile = "old-tier.gguf")
        val resolved = resolveSettingsUpdate(
            current = stale,
            next = stale.copy(engineMode = AiEngineMode.ONBOARD_GGUF),
            draftBaseUrl = saved.baseUrl,
            draftModel = saved.model,
            draftApiKey = saved.apiKey,
            foldDrafts = false,
            freshSelectedGgufFile = "new-tier.gguf",
        )
        assertEquals("new-tier.gguf", resolved.selectedGgufFile)
    }
}
