// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import android.content.SharedPreferences
import com.sovereign.lexiforge.studio.FlowPattern
import io.mockk.*
import org.junit.Assert.*
import org.junit.Test

class AiSettingsTest {
    private val values = mutableMapOf<String, Any>()
    private val prefs = mockk<SharedPreferences>()
    private val editor = mockk<SharedPreferences.Editor>()
    private val context = mockk<Context>()
    private val secrets = mockk<ApiKeyStore>()

    init {
        every { context.getSharedPreferences(any(), any()) } returns prefs
        every { prefs.contains(any()) } answers { values.containsKey(firstArg()) }
        every { prefs.getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg() }
        every { prefs.getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg() }
        every { prefs.getFloat(any(), any()) } answers { values[firstArg()] as? Float ?: secondArg() }
        every { prefs.edit() } returns editor
        every { editor.putString(any(), any()) } answers { values[firstArg()] = secondArg<String>(); editor }
        every { editor.putFloat(any(), any()) } answers { values[firstArg()] = secondArg<Float>(); editor }
        every { editor.putBoolean(any(), any()) } answers { values[firstArg()] = secondArg<Boolean>(); editor }
        every { editor.remove(any()) } answers { values.remove(firstArg<String>()); editor }
        every { editor.commit() } returns true
        every { editor.apply() } just Runs
        every { secrets.hasStoredKey() } returns false
        every { secrets.read() } returns "protected-key"
        every { secrets.write(any()) } just Runs
    }

    @Test fun `legacy plaintext is migrated and verified readable before removal`() {
        values["boost_api_key"] = "legacy-key"
        val settings = AiSettings(context, secrets)
        assertEquals("protected-key", settings.load().apiKey)
        verifyOrder {
            secrets.write("legacy-key")
            secrets.read()
            editor.remove("boost_api_key")
        }
        // P9: the legacy-key removal is apply(), not a synchronous commit().
        verify { editor.apply() }
        verify(exactly = 0) { editor.commit() }
        assertFalse(values.containsKey("boost_api_key"))
    }

    @Test fun `read failure after write preserves legacy plaintext during migration`() {
        values["boost_api_key"] = "legacy-key"
        every { secrets.read() } throws IllegalStateException("Keystore key invalidated")
        val settings = AiSettings(context, secrets)
        assertEquals("", settings.load().apiKey)
        assertNotNull(settings.apiKeyError)
        assertEquals("legacy-key", values["boost_api_key"])
        verify(exactly = 0) { editor.remove("boost_api_key") }
    }

    @Test fun `stale legacy plaintext never clobbers an existing encrypted key`() {
        values["boost_api_key"] = "stale-old-key"
        every { secrets.hasStoredKey() } returns true
        every { secrets.read() } returns "newer-encrypted-key"
        val settings = AiSettings(context, secrets)
        assertEquals("newer-encrypted-key", settings.load().apiKey)
        assertNull(settings.apiKeyError)
        verify(exactly = 0) { secrets.write(any()) }
        assertFalse(values.containsKey("boost_api_key"))
    }

    @Test fun `dirty check detects unchanged AI config and skips no-op rebuilds`() {
        val base = AiConfig(engineMode = AiEngineMode.ONBOARD_GGUF, baseUrl = "https://api.openai.com/v1", model = "gpt-4o-mini", apiKey = "")
        assertFalse(AiSettings.shouldApplyAiConfig(base, base))
        assertFalse(AiSettings.shouldApplyAiConfig(base, base.copy(soundItOutRate = 0.72f)))
        assertTrue(AiSettings.shouldApplyAiConfig(base, base.copy(engineMode = AiEngineMode.CLOUD_AI)))
        assertTrue(AiSettings.shouldApplyAiConfig(base, base.copy(model = "gpt-4.1-mini")))
        assertTrue(AiSettings.shouldApplyAiConfig(base, base.copy(apiKey = "sk-test")))
    }

    @Test fun `corrupt stored engine mode falls back to offline fast path and raises a one-time reset notice`() {
        values["engine_mode"] = "BOGUS_MODE"
        val settings = AiSettings(context, secrets)
        val config = settings.load()
        assertEquals(AiEngineMode.OFFLINE_FAST_PATH, config.engineMode)
        // The corrupt value is repaired to the fallback so it cannot re-trigger.
        assertEquals("OFFLINE_FAST_PATH", values["engine_mode"])
        // One-time: the first take returns the notice, the second returns null.
        assertEquals(AiSettings.SETTINGS_RESET_NOTICE, settings.takeSettingsResetNotice())
        assertNull(settings.takeSettingsResetNotice())
        // A later load does not re-arm the notice.
        settings.load()
        assertNull(settings.takeSettingsResetNotice())
    }

    @Test fun `corrupt stored mode with legacy boost falls back to cloud and still raises the notice`() {
        values["engine_mode"] = "NOPE"
        values["boost_enabled"] = true
        val settings = AiSettings(context, secrets)
        assertEquals(AiEngineMode.CLOUD_AI, settings.load().engineMode)
        assertEquals("CLOUD_AI", values["engine_mode"])
        assertEquals(AiSettings.SETTINGS_RESET_NOTICE, settings.takeSettingsResetNotice())
    }

    @Test fun `valid stored engine mode raises no reset notice`() {
        values["engine_mode"] = "CLOUD_AI"
        val settings = AiSettings(context, secrets)
        assertEquals(AiEngineMode.CLOUD_AI, settings.load().engineMode)
        assertNull(settings.takeSettingsResetNotice())
    }

    @Test fun `sfx toggle persists across loads`() {
        val settings = AiSettings(context, secrets)
        assertTrue(settings.isSfxEnabled())
        settings.saveSfxEnabled(false)
        assertFalse(settings.isSfxEnabled())
        settings.saveSfxEnabled(true)
        assertTrue(settings.isSfxEnabled())
    }

    @Test fun `flow pattern persists 2-1-4-2 independently of AI configuration and secrets`() {
        val settings = AiSettings(context, secrets)
        settings.saveFlowPattern(FlowPattern.CHOPPER_SURGE)
        assertEquals("2-1-4-2", values["flow_pattern"])
        assertEquals(FlowPattern.CHOPPER_SURGE, AiSettings(context, secrets).loadFlowPattern())
        verify(exactly = 0) { secrets.read() }
        verify(exactly = 0) { secrets.write(any()) }
    }

    @Test fun `custom targets persist and malformed flow settings recover to chopper`() {
        val settings = AiSettings(context, secrets)
        settings.saveFlowPattern(FlowPattern("Custom", listOf(0, 1, 6, 3)))
        assertEquals(listOf(0, 1, 6, 3), settings.loadFlowPattern().beats)
        values["flow_pattern"] = "2-1-9-2"
        assertEquals(FlowPattern.CHOPPER_SURGE, settings.loadFlowPattern())
    }

    @Test fun `autoReadAfterSearch defaults to false and persists across loads without touching secrets`() {
        val settings = AiSettings(context, secrets)
        assertFalse(settings.isAutoReadAfterSearchEnabled())
        settings.saveAutoReadAfterSearch(true)
        assertTrue(settings.isAutoReadAfterSearchEnabled())
        assertEquals(true, values["auto_read_after_search"])
        settings.saveAutoReadAfterSearch(false)
        assertFalse(settings.isAutoReadAfterSearchEnabled())
        verify(exactly = 0) { secrets.write(any()) }
    }

    @Test fun `save does not put API key in ordinary preferences`() {
        AiSettings(context, secrets).save(AiConfig(apiKey = "new-key"))
        verify { secrets.write("new-key") }
        verify(exactly = 0) { editor.putString("boost_api_key", any()) }
    }

    @Test fun `save persists via apply and never commits synchronously`() {
        // P9: a full save() used to do synchronous disk I/O on Main on
        // every Apply. apply() updates the in-memory map synchronously,
        // so the new values are visible to a load() right after save().
        AiSettings(context, secrets).save(AiConfig(model = "gpt-4.1-mini"))
        verify { editor.apply() }
        verify(exactly = 0) { editor.commit() }
        assertEquals("gpt-4.1-mini", values["boost_model"])
    }

    @Test fun `encryption failure does not delete unmigrated legacy key`() {
        values["boost_api_key"] = "legacy-key"
        every { secrets.write(any()) } throws IllegalStateException("Keystore unavailable")
        val settings = AiSettings(context, secrets)
        assertEquals("", settings.load().apiKey)
        assertNotNull(settings.apiKeyError)
        assertEquals("legacy-key", values["boost_api_key"])
    }

    @Test fun `rate save never writes secrets`() {
        AiSettings(context, secrets).saveSoundItOutRate(0.7f)
        assertEquals(0.7f, values["sound_it_out_rate"])
        verify(exactly = 0) { secrets.write(any()) }
    }

    @Test fun `applying unrelated settings after migration failure preserves the recoverable key`() {
        values["boost_api_key"] = "recoverable-key"
        every { secrets.write(any()) } throws IllegalStateException("Keystore unavailable")
        val settings = AiSettings(context, secrets)
        val config = settings.load()
        settings.save(config.copy(model = "different-model"))
        assertEquals("recoverable-key", values["boost_api_key"])
        assertEquals("different-model", values["boost_model"])
        assertNotNull(settings.apiKeyError)
        verify(exactly = 0) { secrets.write("") }
    }

    @Test fun `selected GGUF file round-trips through settings`() {
        values["selected_gguf_file"] = "qwen2.5-1.5b-instruct-q4_k_m.gguf"
        val settings = AiSettings(context, secrets)
        assertEquals("qwen2.5-1.5b-instruct-q4_k_m.gguf", settings.load().selectedGgufFile)
        settings.saveSelectedGgufFile("qwen2.5-0.5b-instruct-q4_k_m.gguf")
        assertEquals("qwen2.5-0.5b-instruct-q4_k_m.gguf", settings.load().selectedGgufFile)
        settings.saveSelectedGgufFile(null)
        assertNull(settings.load().selectedGgufFile)
        assertFalse(values.containsKey("selected_gguf_file"))
    }

    @Test fun `dirty check detects a changed selected model`() {
        val base = AiConfig()
        assertTrue(AiSettings.shouldApplyAiConfig(base, base.copy(selectedGgufFile = "qwen2.5-1.5b-instruct-q4_k_m.gguf")))
    }
}
