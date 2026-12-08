// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.theme

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.sovereign.lexiforge.ai.AiSettings
import com.sovereign.lexiforge.ai.ApiKeyStore
import com.sovereign.lexiforge.ai.settingsDataStore
import io.mockk.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Background theme persistence, on the real Preferences DataStore.
 *
 * Rewritten for the P9 DataStore half (T1-10): the old version mocked
 * `Context`/`SharedPreferences` and asserted against the mock's in-memory
 * map, but AiSettings no longer reads SharedPreferences at all — the new
 * code touches `context.applicationContext.settingsDataStore`, which a
 * strict mockk Context cannot answer (MockKException on every test, CI run
 * 48029765151). The four tests keep their names and intent; the assertions
 * now read the real store instead of the mock map. Same isolation caveat
 * as AiSettingsTest: Robolectric reuses one sandbox per class, so the
 * DataStore delegate singleton is reset in [setUp] via
 * [resetSettingsDataStore].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackgroundThemeSettingsTest {
    private lateinit var context: Context
    private val secrets = mockk<ApiKeyStore>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        resetSettingsDataStore()
        context.getSharedPreferences("lexiforge_settings", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "datastore").deleteRecursively()
    }

    /**
     * Same reset as AiSettingsTest.resetSettingsDataStore: the
     * `preferencesDataStore` delegate is a process-wide singleton whose
     * instance survives across test methods in Robolectric's shared
     * sandbox, and LexiForgeApp.onCreate initializes it before each test.
     * The old instance is CLOSED before the singleton is nulled (see
     * AiSettingsTest.closeSettingsDataStore): nulling without closing was
     * the 74 failures of CI run 48036650284 — FileStorage's process-wide
     * `activeFiles` set still held the old instance's file, so the next
     * DataStore for the same file threw IllegalStateException at
     * FileStorage.kt:52. Fails loudly if the DataStore singleton shape
     * changes under us.
     */
    private fun resetSettingsDataStore() {
        try {
            val ktClass = Class.forName("com.sovereign.lexiforge.ai.AiSettingsKt")
            val delegateField = ktClass.declaredFields.firstOrNull { it.name == "settingsDataStore\$delegate" }
                ?: ktClass.declaredFields.firstOrNull { it.name.endsWith("\$delegate") }
                ?: throw NoSuchFieldException("no settingsDataStore delegate field in AiSettingsKt")
            delegateField.isAccessible = true
            val delegate = delegateField.get(null) ?: return
            val instanceField = delegate.javaClass.getDeclaredField("INSTANCE").apply { isAccessible = true }
            val oldInstance = instanceField.get(delegate) ?: return
            closeSettingsDataStore(oldInstance)
            instanceField.set(delegate, null)
        } catch (e: ReflectiveOperationException) {
            throw AssertionError(
                "Could not reset the settings DataStore singleton; the theme tests " +
                    "are not hermetic without it (see resetSettingsDataStore KDoc).",
                e,
            )
        }
    }

    /**
     * Same close as AiSettingsTest.closeSettingsDataStore: cancel the old
     * instance's scope (`PreferenceDataStore` wrapper -> `DataStoreImpl`
     * -> `scope` -> Job) and wait for it to close, so its file leaves
     * FileStorage's `activeFiles` set before a new DataStore for the same
     * file is created. Fails loudly on a shape change or a close that
     * does not finish within 10 s.
     */
    private fun closeSettingsDataStore(oldInstance: Any) {
        try {
            val impl = oldInstance.javaClass.declaredFields
                .firstOrNull { it.name == "delegate" }
                ?.apply { isAccessible = true }
                ?.get(oldInstance)
                ?: throw NoSuchFieldException("no delegate field on ${oldInstance.javaClass.name}")
            val scope = impl.javaClass.declaredFields
                .firstOrNull { it.name == "scope" }
                ?.apply { isAccessible = true }
                ?.get(impl) as? CoroutineScope
                ?: throw NoSuchFieldException("no scope field on ${impl.javaClass.name}")
            val job = scope.coroutineContext[Job]
                ?: throw IllegalStateException("settings DataStore scope has no Job")
            job.cancel()
            runBlocking {
                withTimeout(10_000) { job.join() }
            }
        } catch (e: ReflectiveOperationException) {
            throw AssertionError(
                "Could not close the old settings DataStore; the next DataStore for the " +
                    "same file would throw at FileStorage.kt:52 (see resetSettingsDataStore KDoc).",
                e,
            )
        } catch (e: TimeoutCancellationException) {
            throw AssertionError(
                "Old settings DataStore scope did not close within 10 s; the next DataStore " +
                    "for the same file would throw at FileStorage.kt:52.",
                e,
            )
        } catch (e: IllegalStateException) {
            throw AssertionError(
                "Could not close the old settings DataStore; the next DataStore for the " +
                    "same file would throw at FileStorage.kt:52 (see resetSettingsDataStore KDoc).",
                e,
            )
        }
    }

    /** Seeds the DataStore directly (post-migration state). */
    private fun seed(vararg pairs: Pair<String, Any>) {
        runBlocking {
            context.settingsDataStore.edit { prefs ->
                pairs.forEach { (key, value) ->
                    when (value) {
                        is String -> prefs[stringPreferencesKey(key)] = value
                        is Boolean -> prefs[booleanPreferencesKey(key)] = value
                        is Float -> prefs[floatPreferencesKey(key)] = value
                        else -> throw IllegalArgumentException("unsupported seed type: $value")
                    }
                }
            }
        }
    }

    private fun storedString(key: String): String? = runBlocking {
        context.settingsDataStore.data.first()[stringPreferencesKey(key)]
    }

    private fun storedKeys(): Set<String> = runBlocking {
        context.settingsDataStore.data.first().asMap().keys.map { it.name }.toSet()
    }

    @Test fun `new installs retain the plain dark background`() {
        assertEquals(AppBackgroundTheme.PURE_OBSIDIAN, AiSettings(context, secrets).loadBackgroundTheme())
        // Nothing written: the old test asserted preferences.edit() was never
        // called; the DataStore equivalent is that no key exists.
        assertNull(storedString("background_theme"))
        verify { secrets wasNot Called }
    }

    @Test fun `all picker choices survive a fresh settings instance`() {
        AppBackgroundTheme.entries.forEach { theme ->
            AiSettings(context, secrets).saveBackgroundTheme(theme)
            assertEquals(theme.name, storedString("background_theme"))
            assertEquals(theme, AiSettings(context, secrets).loadBackgroundTheme())
        }
        verify { secrets wasNot Called }
    }

    @Test fun `unknown or empty saved backgrounds fall back safely`() {
        listOf("REMOVED_THEME", "").forEach { invalid ->
            seed("background_theme" to invalid)
            assertEquals(AppBackgroundTheme.PURE_OBSIDIAN, AiSettings(context, secrets).loadBackgroundTheme())
        }
    }

    @Test fun `changing appearance leaves AI model and flow settings untouched`() {
        seed(
            "engine_mode" to "ONBOARD_GGUF",
            "selected_gguf_file" to "local-model.gguf",
            "flow_pattern" to "2-1-4-2",
        )
        AiSettings(context, secrets).saveBackgroundTheme(AppBackgroundTheme.COSMIC_ROOTS)
        assertEquals("ONBOARD_GGUF", storedString("engine_mode"))
        assertEquals("local-model.gguf", storedString("selected_gguf_file"))
        assertEquals("2-1-4-2", storedString("flow_pattern"))
        assertEquals("COSMIC_ROOTS", storedString("background_theme"))
        // Exactly the 3 seeded keys plus the theme: nothing else was written.
        assertEquals(4, storedKeys().size)
        verify { secrets wasNot Called }
    }
}
