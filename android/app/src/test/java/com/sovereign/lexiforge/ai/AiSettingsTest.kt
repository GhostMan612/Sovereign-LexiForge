// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.cash.turbine.test
import com.sovereign.lexiforge.studio.FlowPattern
import com.sovereign.lexiforge.ui.theme.AppBackgroundTheme
import io.mockk.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * P9 DataStore half (T1-10): the store under test is now a real Preferences
 * DataStore on a Robolectric Application context — the old mockk
 * SharedPreferences map cannot exercise the migration, so every case seeds
 * through the real store ([seed]) or, for the migration case, through a
 * real legacy SharedPreferences file ([seedLegacy]).
 *
 * Isolation is NOT free here, and the original KDoc claimed otherwise:
 * Robolectric 4.14.1 reuses one sandbox (one classloader) for every method
 * of this class — SandboxManager caches AndroidSandbox keyed by
 * (InstrumentationConfiguration, Sdk, modes) — so the
 * `preferencesDataStore` delegate's singleton DataStore survives across
 * tests, and the manifest Application (LexiForgeApp) has its onCreate run
 * before each test, which loads AiSettings and initializes the DataStore
 * with an empty legacy store before any test seeds anything. The
 * SharedPreferencesMigration therefore runs exactly once per class run, sees
 * no legacy keys, and never runs again (DataStore init tasks are RunOnce);
 * deleting the datastore dir in setUp cannot reset the live instance's
 * in-memory cache. [resetSettingsDataStore] nulls the delegate singleton in
 * setUp so each test gets a fresh DataStore and a fresh migration bound to
 * this test's Application — that is what makes the migration tests hermetic.
 * Nulling alone is NOT enough: DataStore 1.3.0's FileStorage keeps a
 * process-wide `activeFiles` set and its createConnection does
 * `check(!activeFiles.contains(path))`, so a second DataStore for the same
 * file throws IllegalStateException at FileStorage.kt:52 while the first
 * instance is still registered — CI run 48036650284 (74 failures across
 * AiSettingsTest, BackgroundThemeSettingsTest, and every Room DAO test
 * class sharing the sandbox, whose onCreate also loads settings).
 * [resetSettingsDataStore] therefore also removes the settings file from
 * `activeFiles` (see [clearSettingsDataStoreRegistration]) before nulling
 * the singleton. Cancelling the old instance's scope is NOT the way to
 * clear it: the singleton delegate shares one scope Job with every
 * DataStore it builds (getContextFromScope passes the delegate's Job
 * through), so cancelling it would poison every later instance, which
 * would be born with a cancelled scope.
 */
@Config(sdk = [34])
@RunWith(RobolectricTestRunner::class)
class AiSettingsTest {
    private lateinit var context: Context
    private val secrets = mockk<ApiKeyStore>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        resetSettingsDataStore()
        context.getSharedPreferences("lexiforge_settings", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "datastore").deleteRecursively()
        every { secrets.hasStoredKey() } returns false
        every { secrets.read() } returns "protected-key"
        every { secrets.write(any()) } just Runs
    }

    /**
     * Drops the process-wide DataStore singleton so the next access builds a
     * fresh DataStore (and a fresh SharedPreferencesMigration) bound to this
     * test's Application. Without this, the first test to touch the store
     * (in practice LexiForgeApp.onCreate, which Robolectric runs before
     * every test method) initializes the one-shot migration against an
     * empty legacy store, and every later migration test observes an
     * unmigrated store no matter what it seeds — the 5 failures of CI run
     * 48029765151. The delegate is a `PreferenceDataStoreSingletonDelegate`
     * (DataStore 1.3.0) holding one `@Volatile INSTANCE`; the delegate
     * object itself is the `settingsDataStore$delegate` static of
     * AiSettingsKt. This fails loudly if either field is renamed, so a
     * DataStore upgrade that changes the singleton shape breaks the test
     * instead of silently re-introducing order dependence.
     *
     * Nulling the singleton also requires clearing the old instance's
     * registration — see [clearSettingsDataStoreRegistration]. Nulling
     * without clearing was the 74 failures of CI run 48036650284:
     * FileStorage's process-wide `activeFiles` set still held the old
     * instance's file, so the next DataStore for `lexiforge_settings`
     * threw IllegalStateException at FileStorage.kt:52
     * (`check(!activeFiles.contains(path))`), in this class and in every
     * other class sharing the Robolectric sandbox (including the Room DAO
     * tests, whose onCreate loads settings).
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
            if (instanceField.get(delegate) == null) return
            clearSettingsDataStoreRegistration()
            instanceField.set(delegate, null)
        } catch (e: ReflectiveOperationException) {
            throw AssertionError(
                "Could not reset the settings DataStore singleton; the migration tests " +
                    "are not hermetic without it (see resetSettingsDataStore KDoc).",
                e,
            )
        }
    }

    /**
     * Removes the settings file from DataStore 1.3.0 FileStorage's
     * process-wide `activeFiles` set, so the next DataStore for the same
     * file can be created after [resetSettingsDataStore] nulls the
     * singleton. FileStorage.createConnection registers
     * `produceFile().canonicalFile.absolutePath` on first use and refuses
     * a second DataStore for a registered path (`check` at
     * FileStorage.kt:52); the old instance's connection is never closed
     * (DataStore has no public close API), so the registration must be
     * dropped explicitly. The old instance is unreachable garbage after
     * this test method's Application is discarded — it holds no open file
     * handle (FileStorage opens files per read/write) and its `data` flow
     * is never collected again — so dropping the registration cannot let
     * a live second writer touch the file.
     *
     * Why not cancel the old instance's scope instead (the remedy the
     * FileStorage error message suggests)? The singleton delegate shares
     * ONE scope Job with every DataStore it builds — the factory passes
     * the delegate's Job through getContextFromScope into DataStoreImpl —
     * so cancelling it would leave the delegate's scope cancelled and
     * every later DataStore born dead. That was the first attempt at this
     * fix (CI run 48041083037, attempt 1); it never got past its own
     * reflection — the factory double-wraps the impl
     * (`PreferenceDataStore(PreferenceDataStore(DataStoreImpl))`), so the
     * unwrap chain was wrong — and even with the chain fixed it would
     * have poisoned the shared Job.
     *
     * The path is computed exactly as FileStorage does: the preferences
     * file is `filesDir/datastore/lexiforge_settings.preferences_pb`
     * (preferencesDataStoreFile), canonicalized. The removal runs under
     * FileStorage's own `activeFilesLock`, and the post-condition is
     * checked — a path that cannot be cleared fails the test here
     * instead of surfacing as a FileStorage throw in the next test.
     * Fails loudly if the FileStorage statics are renamed.
     */
    private fun clearSettingsDataStoreRegistration() {
        try {
            val fileStorageClass = Class.forName("androidx.datastore.core.FileStorage")
            val activeFilesField = fileStorageClass.getDeclaredField("activeFiles").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val activeFiles = activeFilesField.get(null) as MutableSet<String>
            val lockField = fileStorageClass.getDeclaredField("activeFilesLock").apply { isAccessible = true }
            val lock = lockField.get(null)
                ?: throw IllegalStateException("FileStorage.activeFilesLock is null")
            val path = File(File(context.filesDir, "datastore"), "lexiforge_settings.preferences_pb")
                .canonicalFile.absolutePath
            synchronized(lock) {
                activeFiles.remove(path)
                check(!activeFiles.contains(path)) {
                    "Settings DataStore file is still registered in FileStorage.activeFiles: $path"
                }
            }
        } catch (e: ReflectiveOperationException) {
            throw AssertionError(
                "Could not clear the settings DataStore file registration; the next DataStore " +
                    "for the same file would throw at FileStorage.kt:52 (see resetSettingsDataStore KDoc).",
                e,
            )
        } catch (e: IllegalStateException) {
            throw AssertionError(
                "Could not clear the settings DataStore file registration; the next DataStore " +
                    "for the same file would throw at FileStorage.kt:52 (see resetSettingsDataStore KDoc).",
                e,
            )
        } catch (e: IOException) {
            throw AssertionError(
                "Could not clear the settings DataStore file registration; the next DataStore " +
                    "for the same file would throw at FileStorage.kt:52 (see resetSettingsDataStore KDoc).",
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

    /** Seeds the legacy SharedPreferences file exactly as the old build stored it. */
    private fun seedLegacy(vararg pairs: Pair<String, Any>) {
        val edit = context.getSharedPreferences("lexiforge_settings", Context.MODE_PRIVATE).edit()
        pairs.forEach { (key, value) ->
            when (value) {
                is String -> edit.putString(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Float -> edit.putFloat(key, value)
                else -> throw IllegalArgumentException("unsupported seed type: $value")
            }
        }
        assertTrue(edit.commit())
    }

    private fun storedString(key: String): String? = runBlocking {
        context.settingsDataStore.data.first()[stringPreferencesKey(key)]
    }

    @Test fun `legacy SharedPreferences migrate one-for-one into DataStore`() {
        seedLegacy(
            "engine_mode" to "CLOUD_AI",
            "boost_base_url" to "https://example.invalid/v1",
            "boost_model" to "gpt-4.1-mini",
            "boost_api_key" to "legacy-key",
            "sound_it_out_rate" to 0.7f,
            "sfx_enabled" to false,
            "auto_read_after_search" to true,
            "selected_gguf_file" to "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "background_theme" to "PURE_OBSIDIAN",
            "flow_pattern" to "2-1-4-2",
        )
        val legacyFile = File(context.filesDir, "../shared_prefs/lexiforge_settings.xml").canonicalFile
        assertTrue("legacy prefs file must exist before migration", legacyFile.exists())

        val settings = AiSettings(context, secrets)
        val config = settings.load()

        assertEquals(AiEngineMode.CLOUD_AI, config.engineMode)
        assertEquals("https://example.invalid/v1", config.baseUrl)
        assertEquals("gpt-4.1-mini", config.model)
        assertEquals(0.7f, config.soundItOutRate)
        assertEquals("qwen2.5-1.5b-instruct-q4_k_m.gguf", config.selectedGgufFile)
        assertFalse(settings.isSfxEnabled())
        assertTrue(settings.isAutoReadAfterSearchEnabled())
        assertEquals(AppBackgroundTheme.PURE_OBSIDIAN, settings.loadBackgroundTheme())
        assertEquals(FlowPattern.CHOPPER_SURGE, settings.loadFlowPattern())
        // The legacy plaintext key migrates to the keystore, not to the store.
        assertEquals("protected-key", config.apiKey)
        verify { secrets.write("legacy-key") }
        assertNull(storedString("boost_api_key"))
        // A second load must not re-migrate the legacy key.
        settings.load()
        verify(exactly = 1) { secrets.write("legacy-key") }
        // The dead legacy file is deleted so no stale plaintext lingers on disk.
        assertFalse("legacy prefs file must be deleted after migration", legacyFile.exists())
    }

    @Test fun `legacy plaintext is migrated and verified readable before removal`() {
        seedLegacy("boost_api_key" to "legacy-key")
        val settings = AiSettings(context, secrets)
        assertEquals("protected-key", settings.load().apiKey)
        verifyOrder {
            secrets.write("legacy-key")
            secrets.read()
        }
        assertNull(storedString("boost_api_key"))
        settings.load()
        verify(exactly = 1) { secrets.write("legacy-key") }
    }

    @Test fun `read failure after write preserves legacy plaintext during migration`() {
        seedLegacy("boost_api_key" to "legacy-key")
        every { secrets.read() } throws IllegalStateException("Keystore key invalidated")
        val settings = AiSettings(context, secrets)
        assertEquals("", settings.load().apiKey)
        assertNotNull(settings.apiKeyError)
        assertEquals("legacy-key", storedString("boost_api_key"))
    }

    @Test fun `stale legacy plaintext never clobbers an existing encrypted key`() {
        seedLegacy("boost_api_key" to "stale-old-key")
        every { secrets.hasStoredKey() } returns true
        every { secrets.read() } returns "newer-encrypted-key"
        val settings = AiSettings(context, secrets)
        assertEquals("newer-encrypted-key", settings.load().apiKey)
        assertNull(settings.apiKeyError)
        verify(exactly = 0) { secrets.write(any()) }
        assertNull(storedString("boost_api_key"))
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
        seed("engine_mode" to "BOGUS_MODE")
        val settings = AiSettings(context, secrets)
        val config = settings.load()
        assertEquals(AiEngineMode.OFFLINE_FAST_PATH, config.engineMode)
        // The corrupt value is repaired to the fallback so it cannot re-trigger.
        assertEquals("OFFLINE_FAST_PATH", storedString("engine_mode"))
        // One-time: the first take returns the notice, the second returns null.
        assertEquals(AiSettings.SETTINGS_RESET_NOTICE, settings.takeSettingsResetNotice())
        assertNull(settings.takeSettingsResetNotice())
        // A later load does not re-arm the notice.
        settings.load()
        assertNull(settings.takeSettingsResetNotice())
    }

    @Test fun `corrupt stored mode with legacy boost falls back to cloud and still raises the notice`() {
        seed("engine_mode" to "NOPE", "boost_enabled" to true)
        val settings = AiSettings(context, secrets)
        assertEquals(AiEngineMode.CLOUD_AI, settings.load().engineMode)
        assertEquals("CLOUD_AI", storedString("engine_mode"))
        assertEquals(AiSettings.SETTINGS_RESET_NOTICE, settings.takeSettingsResetNotice())
    }

    @Test fun `valid stored engine mode raises no reset notice`() {
        seed("engine_mode" to "CLOUD_AI")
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
        assertEquals("2-1-4-2", storedString("flow_pattern"))
        assertEquals(FlowPattern.CHOPPER_SURGE, AiSettings(context, secrets).loadFlowPattern())
        verify(exactly = 0) { secrets.read() }
        verify(exactly = 0) { secrets.write(any()) }
    }

    @Test fun `custom targets persist and malformed flow settings recover to chopper`() {
        val settings = AiSettings(context, secrets)
        settings.saveFlowPattern(FlowPattern("Custom", listOf(0, 1, 6, 3)))
        assertEquals(listOf(0, 1, 6, 3), settings.loadFlowPattern().beats)
        seed("flow_pattern" to "2-1-9-2")
        assertEquals(FlowPattern.CHOPPER_SURGE, settings.loadFlowPattern())
    }

    @Test fun `autoReadAfterSearch defaults to false and persists across loads without touching secrets`() {
        val settings = AiSettings(context, secrets)
        assertFalse(settings.isAutoReadAfterSearchEnabled())
        settings.saveAutoReadAfterSearch(true)
        assertTrue(settings.isAutoReadAfterSearchEnabled())
        settings.saveAutoReadAfterSearch(false)
        assertFalse(settings.isAutoReadAfterSearchEnabled())
        verify(exactly = 0) { secrets.write(any()) }
    }

    @Test fun `save does not put API key in ordinary preferences`() {
        AiSettings(context, secrets).save(AiConfig(apiKey = "new-key"))
        verify { secrets.write("new-key") }
        assertNull(storedString("boost_api_key"))
    }

    @Test fun `save is durable before it returns and visible to an immediate load`() {
        // P9 DataStore half: DataStore edit() completes before save()
        // returns, so — unlike the old apply(), whose disk flush was
        // async — a load() right after save() and a fresh instance both
        // see the new values.
        AiSettings(context, secrets).save(AiConfig(model = "gpt-4.1-mini"))
        assertEquals("gpt-4.1-mini", AiSettings(context, secrets).load().model)
        assertEquals("gpt-4.1-mini", storedString("boost_model"))
    }

    @Test fun `encryption failure does not delete unmigrated legacy key`() {
        seedLegacy("boost_api_key" to "legacy-key")
        every { secrets.write(any()) } throws IllegalStateException("Keystore unavailable")
        val settings = AiSettings(context, secrets)
        assertEquals("", settings.load().apiKey)
        assertNotNull(settings.apiKeyError)
        assertEquals("legacy-key", storedString("boost_api_key"))
    }

    @Test fun `rate save never writes secrets`() {
        AiSettings(context, secrets).saveSoundItOutRate(0.7f)
        assertEquals(0.7f, AiSettings(context, secrets).load().soundItOutRate)
        verify(exactly = 0) { secrets.write(any()) }
    }

    @Test fun `applying unrelated settings after migration failure preserves the recoverable key`() {
        seedLegacy("boost_api_key" to "recoverable-key")
        every { secrets.write(any()) } throws IllegalStateException("Keystore unavailable")
        val settings = AiSettings(context, secrets)
        val config = settings.load()
        settings.save(config.copy(model = "different-model"))
        assertEquals("recoverable-key", storedString("boost_api_key"))
        assertEquals("different-model", storedString("boost_model"))
        assertNotNull(settings.apiKeyError)
        verify(exactly = 0) { secrets.write("") }
    }

    @Test fun `selected GGUF file round-trips through settings`() {
        seed("selected_gguf_file" to "qwen2.5-1.5b-instruct-q4_k_m.gguf")
        val settings = AiSettings(context, secrets)
        assertEquals("qwen2.5-1.5b-instruct-q4_k_m.gguf", settings.load().selectedGgufFile)
        settings.saveSelectedGgufFile("qwen2.5-0.5b-instruct-q4_k_m.gguf")
        assertEquals("qwen2.5-0.5b-instruct-q4_k_m.gguf", settings.load().selectedGgufFile)
        settings.saveSelectedGgufFile(null)
        assertNull(settings.load().selectedGgufFile)
        assertNull(storedString("selected_gguf_file"))
    }

    @Test fun `dirty check detects a changed selected model`() {
        val base = AiConfig()
        assertTrue(AiSettings.shouldApplyAiConfig(base, base.copy(selectedGgufFile = "qwen2.5-1.5b-instruct-q4_k_m.gguf")))
    }

    // T1-3: https is enforced in the persistence path, not only in the UI.

    @Test fun `saving a cloud config with an http base URL is rejected before any write`() {
        val settings = AiSettings(context, secrets)
        settings.save(AiConfig(engineMode = AiEngineMode.OFFLINE_FAST_PATH, model = "gpt-4o-mini"))
        val rejected = assertThrows(IllegalArgumentException::class.java) {
            settings.save(
                AiConfig(
                    engineMode = AiEngineMode.CLOUD_AI,
                    baseUrl = "http://example.invalid/v1",
                    apiKey = "sk-should-not-be-written",
                ),
            )
        }
        assertEquals("Cloud Base URL must use HTTPS.", rejected.message)
        // Nothing persisted: the stored config is still the offline one,
        // and the rejected key never reached the keystore.
        assertEquals(AiEngineMode.OFFLINE_FAST_PATH, settings.load().engineMode)
        assertEquals("https://api.openai.com/v1", settings.load().baseUrl)
        verify(exactly = 0) { secrets.write("sk-should-not-be-written") }
    }

    @Test fun `saving a cloud config with an https base URL succeeds`() {
        val settings = AiSettings(context, secrets)
        settings.save(AiConfig(engineMode = AiEngineMode.CLOUD_AI, baseUrl = "https://example.invalid/v1", model = "gpt-4.1-mini"))
        val config = settings.load()
        assertEquals(AiEngineMode.CLOUD_AI, config.engineMode)
        assertEquals("https://example.invalid/v1", config.baseUrl)
        assertEquals("gpt-4.1-mini", config.model)
    }

    @Test fun `offline config keeps a stored http base URL because it is never dialled`() {
        // Same predicate as the UI (SettingsSheet updateConfig): the check
        // guards cloud mode only, so a legacy http URL in an offline config
        // loads and re-saves; flipping that config to cloud is rejected.
        val settings = AiSettings(context, secrets)
        settings.save(AiConfig(engineMode = AiEngineMode.OFFLINE_FAST_PATH, baseUrl = "http://example.invalid/v1"))
        assertEquals("http://example.invalid/v1", settings.load().baseUrl)
        assertThrows(IllegalArgumentException::class.java) {
            settings.save(AiConfig(engineMode = AiEngineMode.CLOUD_AI, baseUrl = "http://example.invalid/v1"))
        }
    }

    @Test fun `settingsFlow emits the saved config without the API key`() = runBlocking {
        val settings = AiSettings(context, secrets)
        settings.settingsFlow.test {
            assertEquals(AiEngineMode.OFFLINE_FAST_PATH, awaitItem().engineMode)
            settings.save(
                AiConfig(
                    engineMode = AiEngineMode.CLOUD_AI,
                    baseUrl = "https://example.invalid/v1",
                    apiKey = "sk-secret",
                ),
            )
            val updated = awaitItem()
            assertEquals(AiEngineMode.CLOUD_AI, updated.engineMode)
            assertEquals("https://example.invalid/v1", updated.baseUrl)
            // Secrets never flow through settingsFlow (see AiSettings).
            assertEquals("", updated.apiKey)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
