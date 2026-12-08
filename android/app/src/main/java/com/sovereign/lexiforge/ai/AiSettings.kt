// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.sovereign.lexiforge.studio.FlowPattern
import com.sovereign.lexiforge.ui.theme.AppBackgroundTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

/**
 * Preferences DataStore file name. The legacy SharedPreferences file that
 * [SharedPreferencesMigration] reads from has the same name.
 */
private const val SETTINGS_STORE_NAME = "lexiforge_settings"

/**
 * P9 DataStore half (T1-10, option A from PR #155): Preferences DataStore
 * for `lexiforge_settings`, with a one-time [SharedPreferencesMigration]
 * from the legacy SharedPreferences file of the same name. Keys migrate
 * one-for-one, same names, same types:
 *
 * - `engine_mode` (String), `corrupt_mode_notice_pending` (Boolean),
 *   `boost_enabled` (Boolean, legacy read-only fallback),
 *   `boost_base_url` (String), `boost_model` (String),
 *   `boost_api_key` (String, legacy plaintext — still migrated into the
 *   keystore by [load] and then removed, exactly as before),
 *   `sound_it_out_rate` (Float), `sfx_enabled` (Boolean),
 *   `auto_read_after_search` (Boolean), `selected_gguf_file` (String?),
 *   `background_theme` (String), `flow_pattern` (String).
 *
 * The Keystore API-key store (`lexiforge_secrets`) is untouched — the
 * audit's own note is that a DataStore migration would not change its
 * security shape.
 *
 * One DataStore instance per process: the delegate is keyed on the
 * application context, and [AiSettings] always uses the application
 * context, so a second instance for the same file is never created.
 */
internal val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SETTINGS_STORE_NAME,
    produceMigrations = { context ->
        listOf(SharedPreferencesMigration(context, SETTINGS_STORE_NAME))
    },
)

data class AiConfig(
    val engineMode: AiEngineMode = AiEngineMode.OFFLINE_FAST_PATH,
    val baseUrl: String = "https://api.openai.com/v1",
    val model: String = "gpt-4o-mini",
    val apiKey: String = "",
    val soundItOutRate: Float = 0.58f,
    /** .gguf filename the user picked in Settings; null means "largest installed tier that fits RAM". */
    val selectedGgufFile: String? = null,
)

/**
 * Preferences DataStore-backed runtime configuration for the AI engine and TTS rate.
 *
 * The public API stays synchronous on purpose: LexiForgeApp.initApp and
 * SettingsSheet both call load()/save() from Main today, and making load()
 * suspend would ripple through every call site (the big-bang PR #155 warned
 * about). Each call bridges to DataStore with runBlocking(Dispatchers.IO):
 * the first read does disk I/O on IO (the migration runs there too), later
 * reads are served from DataStore's in-memory cache, and every write is
 * durable before the call returns — stronger than the old apply(), whose
 * disk flush was async. The async path is [settingsFlow]; collecting it
 * from SettingsSheet instead of manual re-reads is the follow-up, not
 * this PR.
 */
class AiSettings(context: Context, private val apiKeys: ApiKeyStore = KeystoreApiKeyStore(context)) {
    private val dataStore = context.applicationContext.settingsDataStore
    private val appContext = context.applicationContext
    var apiKeyError: String? = null
        private set

    /**
     * Set by [load] when the stored engine mode could not be parsed (m9).
     * Read it via [takeSettingsResetNotice], which clears the pending flag so
     * the notice is shown once per corrupt-reset event, never on every launch.
     */
    var settingsResetNotice: String? = null
        private set

    /**
     * Option-A Flow surface: emits the persisted config on every DataStore
     * change. The API key is NOT part of this Flow — it lives in the
     * Keystore and is read via [load]. Emitting it here would either leak
     * the secret into collectors or emit a blank a collector could mistake
     * for "no key"; the Flow's [AiConfig.apiKey] is always "".
     */
    val settingsFlow: Flow<AiConfig> = dataStore.data.map { prefs -> toAiConfig(prefs, apiKey = "") }

    /**
     * Set once the legacy SharedPreferences file has been deleted (see
     * [snapshot]). A plain flag is enough: every [AiSettings] instance in
     * the process shares the same DataStore, and the delete is idempotent.
     */
    private var legacyPrefsRemoved = false

    /**
     * One consistent read of the store. The first call runs the
     * SharedPreferencesMigration (if a legacy file exists) before the first
     * emission, so readers never see a half-migrated state. After that
     * first read the legacy XML is dead data, so it is deleted — the
     * migration's own cleanup leaves the file behind on some DataStore
     * releases, and a stale `boost_api_key` plaintext must not linger on
     * disk after the key was migrated to the keystore and removed from the
     * store. Deleting only after the first read returns is what makes this
     * safe: deleting before the migration would destroy unmigrated values.
     */
    private fun snapshot(): Preferences {
        val prefs = runBlocking(Dispatchers.IO) { dataStore.data.first() }
        if (!legacyPrefsRemoved) {
            legacyPrefsRemoved = true
            appContext.deleteSharedPreferences(SETTINGS_STORE_NAME)
        }
        return prefs
    }

    private fun update(block: (MutablePreferences) -> Unit) {
        runBlocking(Dispatchers.IO) { dataStore.edit(block) }
    }

    private fun loadApiKey(prefs: Preferences): String {
        apiKeyError = null
        return runCatching {
            if (prefs.contains(KEY_API_KEY)) {
                val legacy = prefs[KEY_API_KEY].orEmpty()
                if (apiKeys.hasStoredKey()) {
                    // Never let a stale legacy plaintext overwrite an existing encrypted key.
                    val existing = apiKeys.read()
                    // The removal is fire-and-forget (the value is already
                    // migrated to the keystore; a crash before flush just
                    // re-runs the idempotent migration on the next load).
                    // Same for the two removals below. DataStore edit()
                    // is durable before it returns, so unlike the old
                    // apply() there is no async-flush window here at all.
                    update { it.remove(KEY_API_KEY) }
                    return@runCatching existing
                }
                if (legacy.isNotBlank()) {
                    apiKeys.write(legacy)
                    // Verify decryption/read succeeds before deleting the legacy plaintext fallback.
                    val verified = apiKeys.read()
                    check(verified.isNotBlank()) { "Migrated API key could not be verified" }
                    update { it.remove(KEY_API_KEY) }
                    return@runCatching verified
                }
                update { it.remove(KEY_API_KEY) }
            }
            apiKeys.read()
        }.getOrElse {
            apiKeyError = "Saved cloud key could not be opened securely. Re-enter it and tap Apply."
            ""
        }
    }

    fun load(): AiConfig {
        var prefs = snapshot()
        val stored = prefs[KEY_MODE]
        val parsed = stored?.let { runCatching { AiEngineMode.valueOf(it) }.getOrNull() }
        if (stored != null && parsed == null) {
            // m9: a corrupt stored mode used to fall back silently. Persist
            // the fallback so the corrupt value cannot re-trigger, and arm
            // the one-time notice; the effective config is the same fallback.
            val fallback = if (prefs[KEY_BOOST] == true) AiEngineMode.CLOUD_AI
            else AiEngineMode.OFFLINE_FAST_PATH
            update {
                it[KEY_MODE] = fallback.name
                it[KEY_CORRUPT_MODE_NOTICE_PENDING] = true
            }
            prefs = snapshot()
        }
        settingsResetNotice =
            if (prefs[KEY_CORRUPT_MODE_NOTICE_PENDING] == true) SETTINGS_RESET_NOTICE else null
        return toAiConfig(prefs, apiKey = loadApiKey(prefs))
    }

    /**
     * Pure mapping from stored prefs to [AiConfig]. The corrupt-mode
     * fallback values are unchanged (m9): legacy boost still selects cloud,
     * anything else still selects the offline fast path
     * (StubOfflineLlmProvider). The repair write for a corrupt mode lives
     * in [load], not here — a Flow mapping must never write.
     */
    private fun toAiConfig(prefs: Preferences, apiKey: String): AiConfig {
        val stored = prefs[KEY_MODE]
        val parsed = stored?.let { runCatching { AiEngineMode.valueOf(it) }.getOrNull() }
        val fallback = if (prefs[KEY_BOOST] == true) AiEngineMode.CLOUD_AI
        else AiEngineMode.OFFLINE_FAST_PATH
        return AiConfig(
            engineMode = parsed ?: fallback,
            baseUrl = prefs[KEY_BASE_URL] ?: DEFAULT_BASE_URL,
            model = prefs[KEY_MODEL] ?: DEFAULT_MODEL,
            apiKey = apiKey,
            soundItOutRate = prefs[KEY_RATE] ?: DEFAULT_RATE,
            selectedGgufFile = prefs[KEY_SELECTED_GGUF],
        )
    }

    /**
     * Returns the one-time corrupt-settings notice, if one is pending, and
     * clears it so it is never shown again for this event. A later
     * corruption re-arms it via [load]; a plain re-load does not.
     */
    fun takeSettingsResetNotice(): String? {
        if (snapshot()[KEY_CORRUPT_MODE_NOTICE_PENDING] != true) return null
        update { it.remove(KEY_CORRUPT_MODE_NOTICE_PENDING) }
        val notice = settingsResetNotice ?: SETTINGS_RESET_NOTICE
        settingsResetNotice = null
        return notice
    }

    fun save(config: AiConfig) {
        // T1-3 (SE-m6 / LX-4b remainder): the https check lived only in the
        // Settings UI (SettingsSheet updateConfig). Enforce it here, in the
        // persistence path, so every saver — UI or otherwise — fails closed
        // on http. Same predicate and message as the UI: cloud mode
        // requires an https URL with a host. Checked FIRST, before the
        // keystore write, so a rejected save has no partial side effects.
        // Offline modes keep whatever base URL is stored (it is never
        // dialled); flipping to cloud with an http URL is rejected by this
        // same check. load() stays lenient: a previously stored http URL
        // still loads, it just cannot be re-saved under cloud mode.
        if (config.engineMode == AiEngineMode.CLOUD_AI) {
            require(Uri.parse(config.baseUrl).let { it.scheme == "https" && !it.host.isNullOrBlank() }) {
                "Cloud Base URL must use HTTPS."
            }
        }
        // A blank recovery draft is not permission to erase an unreadable saved key.
        val preserveUnavailableKey = apiKeyError != null && config.apiKey.isBlank()
        if (!preserveUnavailableKey) apiKeys.write(config.apiKey)
        update {
            it[KEY_MODE] = config.engineMode.name
            it[KEY_BASE_URL] = config.baseUrl
            it[KEY_MODEL] = config.model
            it[KEY_RATE] = config.soundItOutRate
            if (config.selectedGgufFile == null) it.remove(KEY_SELECTED_GGUF)
            else it[KEY_SELECTED_GGUF] = config.selectedGgufFile
            if (!preserveUnavailableKey) it.remove(KEY_API_KEY)
        }
        if (!preserveUnavailableKey) apiKeyError = null
    }

    /** Model-only save: must not rewrite cloud secrets or rebuild the AI provider. */
    fun saveSelectedGgufFile(fileName: String?) {
        update {
            if (fileName == null) it.remove(KEY_SELECTED_GGUF) else it[KEY_SELECTED_GGUF] = fileName
        }
    }

    /** Rate-only saves must not rewrite cloud secrets or rebuild the AI provider. */
    fun saveSoundItOutRate(rate: Float) {
        update { it[KEY_RATE] = rate.coerceIn(0.45f, 0.80f) }
    }

    fun isSfxEnabled(): Boolean = snapshot()[KEY_SFX_ENABLED] ?: true

    fun saveSfxEnabled(enabled: Boolean) {
        update { it[KEY_SFX_ENABLED] = enabled }
    }

    fun isAutoReadAfterSearchEnabled(): Boolean = snapshot()[KEY_AUTO_READ_AFTER_SEARCH] ?: false

    fun saveAutoReadAfterSearch(enabled: Boolean) {
        update { it[KEY_AUTO_READ_AFTER_SEARCH] = enabled }
    }

    /** App background theme (Asset Pack 13). Plain UI preference, not part of AiConfig. */
    fun loadBackgroundTheme(): AppBackgroundTheme =
        snapshot()[KEY_BACKGROUND_THEME]
            ?.let { runCatching { AppBackgroundTheme.valueOf(it) }.getOrNull() }
            ?: AppBackgroundTheme.PURE_OBSIDIAN

    fun saveBackgroundTheme(theme: AppBackgroundTheme) {
        update { it[KEY_BACKGROUND_THEME] = theme.name }
    }

    fun loadFlowPattern(): FlowPattern = FlowPattern.fromEncoded(snapshot()[KEY_FLOW_PATTERN])

    /** Flow-only persistence never reads/writes cloud keys or reconfigures the AI provider. */
    fun saveFlowPattern(pattern: FlowPattern) {
        update { it[KEY_FLOW_PATTERN] = pattern.encoded }
    }

    companion object {
        private val KEY_MODE = stringPreferencesKey("engine_mode")
        private val KEY_CORRUPT_MODE_NOTICE_PENDING = booleanPreferencesKey("corrupt_mode_notice_pending")
        /** Copy shown once when a stored AI mode could not be read (m9). */
        const val SETTINGS_RESET_NOTICE =
            "Your AI settings couldn't be read, so they were reset to defaults."
        private val KEY_BOOST = booleanPreferencesKey("boost_enabled")
        private val KEY_BASE_URL = stringPreferencesKey("boost_base_url")
        private val KEY_MODEL = stringPreferencesKey("boost_model")
        private val KEY_API_KEY = stringPreferencesKey("boost_api_key")
        private val KEY_RATE = floatPreferencesKey("sound_it_out_rate")
        private val KEY_SFX_ENABLED = booleanPreferencesKey("sfx_enabled")
        private val KEY_AUTO_READ_AFTER_SEARCH = booleanPreferencesKey("auto_read_after_search")
        private val KEY_SELECTED_GGUF = stringPreferencesKey("selected_gguf_file")
        private val KEY_BACKGROUND_THEME = stringPreferencesKey("background_theme")
        private val KEY_FLOW_PATTERN = stringPreferencesKey("flow_pattern")
        private const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
        private const val DEFAULT_MODEL = "gpt-4o-mini"
        private const val DEFAULT_RATE = 0.58f

        fun shouldApplyAiConfig(current: AiConfig, candidate: AiConfig): Boolean =
            current.engineMode != candidate.engineMode ||
                current.baseUrl != candidate.baseUrl ||
                current.model != candidate.model ||
                current.apiKey != candidate.apiKey ||
                current.selectedGgufFile != candidate.selectedGgufFile
    }
}
