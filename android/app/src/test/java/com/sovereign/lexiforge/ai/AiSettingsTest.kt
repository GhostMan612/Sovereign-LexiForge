package com.sovereign.lexiforge.ai

import android.content.Context
import android.content.SharedPreferences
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
        every { editor.remove(any()) } answers { values.remove(firstArg<String>()); editor }
        every { editor.commit() } returns true
        every { editor.apply() } just Runs
        every { secrets.read() } returns "protected-key"
        every { secrets.write(any()) } just Runs
    }

    @Test fun `legacy plaintext is migrated before removal`() {
        values["boost_api_key"] = "legacy-key"
        val settings = AiSettings(context, secrets)
        assertEquals("protected-key", settings.load().apiKey)
        verifyOrder { secrets.write("legacy-key"); editor.remove("boost_api_key") }
        assertFalse(values.containsKey("boost_api_key"))
    }

    @Test fun `save does not put API key in ordinary preferences`() {
        AiSettings(context, secrets).save(AiConfig(apiKey = "new-key"))
        verify { secrets.write("new-key") }
        verify(exactly = 0) { editor.putString("boost_api_key", any()) }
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
}
