// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.theme

import android.content.Context
import android.content.SharedPreferences
import com.sovereign.lexiforge.ai.AiSettings
import com.sovereign.lexiforge.ai.ApiKeyStore
import io.mockk.*
import org.junit.Assert.*
import org.junit.Test

class BackgroundThemeSettingsTest {
    private val values = mutableMapOf<String, String>()
    private val preferences = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>()
    private val context = mockk<Context>()
    private val secrets = mockk<ApiKeyStore>()

    init {
        every { context.getSharedPreferences("lexiforge_settings", Context.MODE_PRIVATE) } returns preferences
        every { preferences.getString(any(), any()) } answers { values[firstArg()] ?: secondArg() }
        every { preferences.edit() } returns editor
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg<String>()
            editor
        }
        every { editor.apply() } just Runs
    }

    @Test fun `new installs retain the plain dark background`() {
        assertEquals(AppBackgroundTheme.PURE_OBSIDIAN, AiSettings(context, secrets).loadBackgroundTheme())
        verify(exactly = 0) { preferences.edit() }
    }

    @Test fun `all picker choices survive a fresh settings instance`() {
        AppBackgroundTheme.entries.forEach { theme ->
            AiSettings(context, secrets).saveBackgroundTheme(theme)
            assertEquals(theme.name, values["background_theme"])
            assertEquals(theme, AiSettings(context, secrets).loadBackgroundTheme())
        }
        verify { secrets wasNot Called }
    }

    @Test fun `unknown or empty saved backgrounds fall back safely`() {
        listOf("REMOVED_THEME", "").forEach { invalid ->
            values["background_theme"] = invalid
            assertEquals(AppBackgroundTheme.PURE_OBSIDIAN, AiSettings(context, secrets).loadBackgroundTheme())
        }
    }

    @Test fun `changing appearance leaves AI model and flow settings untouched`() {
        val original = mapOf(
            "engine_mode" to "ONBOARD_GGUF",
            "selected_gguf_file" to "local-model.gguf",
            "flow_pattern" to "2-1-4-2",
        )
        values.putAll(original)
        AiSettings(context, secrets).saveBackgroundTheme(AppBackgroundTheme.COSMIC_ROOTS)
        original.forEach { (key, value) -> assertEquals(value, values[key]) }
        assertEquals(original.size + 1, values.size)
        verify(exactly = 1) { editor.putString("background_theme", "COSMIC_ROOTS") }
        verify { secrets wasNot Called }
    }
}
