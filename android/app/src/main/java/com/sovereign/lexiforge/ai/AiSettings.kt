// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import com.sovereign.lexiforge.studio.FlowPattern
import com.sovereign.lexiforge.ui.theme.AppBackgroundTheme

data class AiConfig(
    val engineMode: AiEngineMode = AiEngineMode.OFFLINE_FAST_PATH,
    val baseUrl: String = "https://api.openai.com/v1",
    val model: String = "gpt-4o-mini",
    val apiKey: String = "",
    val soundItOutRate: Float = 0.58f,
    /** .gguf filename the user picked in Settings; null means "largest installed tier that fits RAM". */
    val selectedGgufFile: String? = null,
)

/** SharedPreferences-backed runtime configuration for the AI engine and TTS rate. */
class AiSettings(context: Context, private val apiKeys: ApiKeyStore = KeystoreApiKeyStore(context)) {
    private val prefs = context.getSharedPreferences("lexiforge_settings", Context.MODE_PRIVATE)
    var apiKeyError: String? = null
        private set

    /**
     * Set by [load] when the stored engine mode could not be parsed (m9).
     * Read it via [takeSettingsResetNotice], which clears the pending flag so
     * the notice is shown once per corrupt-reset event, never on every launch.
     */
    var settingsResetNotice: String? = null
        private set

    private fun loadApiKey(): String {
        apiKeyError = null
        return runCatching {
            if (prefs.contains(KEY_API_KEY)) {
                val legacy = prefs.getString(KEY_API_KEY, "").orEmpty()
                if (apiKeys.hasStoredKey()) {
                    // Never let a stale legacy plaintext overwrite an existing encrypted key.
                    val existing = apiKeys.read()
                    // P9: apply(), not commit() — the removal is fire-and-
                    // forget (the value is already migrated to the keystore;
                    // a crash before flush just re-runs the idempotent
                    // migration on the next load). Same for the two removals
                    // below.
                    prefs.edit().remove(KEY_API_KEY).apply()
                    return@runCatching existing
                }
                if (legacy.isNotBlank()) {
                    apiKeys.write(legacy)
                    // Verify decryption/read succeeds before deleting the legacy plaintext fallback.
                    val verified = apiKeys.read()
                    check(verified.isNotBlank()) { "Migrated API key could not be verified" }
                    prefs.edit().remove(KEY_API_KEY).apply()
                    return@runCatching verified
                }
                prefs.edit().remove(KEY_API_KEY).apply()
            }
            apiKeys.read()
        }.getOrElse {
            apiKeyError = "Saved cloud key could not be opened securely. Re-enter it and tap Apply."
            ""
        }
    }

    fun load(): AiConfig {
        val stored = prefs.getString(KEY_MODE, null)
        val parsed = stored?.let { runCatching { AiEngineMode.valueOf(it) }.getOrNull() }
        // Fallback values unchanged (m9): legacy boost still selects cloud,
        // anything else still selects the offline fast path (StubOfflineLlmProvider).
        val fallback = if (prefs.getBoolean(LEGACY_KEY_BOOST, false)) AiEngineMode.CLOUD_AI
        else AiEngineMode.OFFLINE_FAST_PATH
        if (stored != null && parsed == null) {
            // m9: a corrupt stored mode used to fall back silently. Persist
            // the fallback so the corrupt value cannot re-trigger, and arm
            // the one-time notice; the effective config is the same fallback.
            prefs.edit()
                .putString(KEY_MODE, fallback.name)
                .putBoolean(KEY_CORRUPT_MODE_NOTICE_PENDING, true)
                .apply()
        }
        settingsResetNotice =
            if (prefs.getBoolean(KEY_CORRUPT_MODE_NOTICE_PENDING, false)) SETTINGS_RESET_NOTICE else null
        val mode = parsed ?: fallback
        return AiConfig(
            engineMode = mode,
            baseUrl = prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL,
            model = prefs.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL,
            apiKey = loadApiKey(),
            soundItOutRate = prefs.getFloat(KEY_RATE, DEFAULT_RATE),
            selectedGgufFile = prefs.getString(KEY_SELECTED_GGUF, null),
        )
    }

    /**
     * Returns the one-time corrupt-settings notice, if one is pending, and
     * clears it so it is never shown again for this event. A later
     * corruption re-arms it via [load]; a plain re-load does not.
     */
    fun takeSettingsResetNotice(): String? {
        if (!prefs.getBoolean(KEY_CORRUPT_MODE_NOTICE_PENDING, false)) return null
        prefs.edit().remove(KEY_CORRUPT_MODE_NOTICE_PENDING).apply()
        val notice = settingsResetNotice ?: SETTINGS_RESET_NOTICE
        settingsResetNotice = null
        return notice
    }

    fun save(config: AiConfig) {
        // A blank recovery draft is not permission to erase an unreadable saved key.
        val preserveUnavailableKey = apiKeyError != null && config.apiKey.isBlank()
        if (!preserveUnavailableKey) apiKeys.write(config.apiKey)
        val edit = prefs.edit()
            .putString(KEY_MODE, config.engineMode.name)
            .putString(KEY_BASE_URL, config.baseUrl)
            .putString(KEY_MODEL, config.model)
            .putFloat(KEY_RATE, config.soundItOutRate)
        if (config.selectedGgufFile == null) edit.remove(KEY_SELECTED_GGUF)
        else edit.putString(KEY_SELECTED_GGUF, config.selectedGgufFile)
        if (!preserveUnavailableKey) edit.remove(KEY_API_KEY)
        // P9: apply(), not commit() — a full save() used to do synchronous
        // disk I/O on Main on every Apply (SettingsSheet onClick). apply()
        // updates the in-memory map synchronously, so a load() right after
        // save() still sees the new values; only the disk flush is async.
        // A failed flush is logged by the framework instead of throwing
        // here (the sheet's runCatching still covers keystore/configureAi
        // failures). Same trade-off as the single-field setters, which
        // already used apply().
        edit.apply()
        if (!preserveUnavailableKey) apiKeyError = null
    }

    /** Model-only save: must not rewrite cloud secrets or rebuild the AI provider. */
    fun saveSelectedGgufFile(fileName: String?) {
        val edit = prefs.edit()
        if (fileName == null) edit.remove(KEY_SELECTED_GGUF) else edit.putString(KEY_SELECTED_GGUF, fileName)
        edit.apply()
    }

    /** Rate-only saves must not rewrite cloud secrets or rebuild the AI provider. */
    fun saveSoundItOutRate(rate: Float) {
        prefs.edit().putFloat(KEY_RATE, rate.coerceIn(0.45f, 0.80f)).apply()
    }

    fun isSfxEnabled(): Boolean = prefs.getBoolean(KEY_SFX_ENABLED, true)

    fun saveSfxEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SFX_ENABLED, enabled).apply()
    }

    fun isAutoReadAfterSearchEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_READ_AFTER_SEARCH, false)

    fun saveAutoReadAfterSearch(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_READ_AFTER_SEARCH, enabled).apply()
    }

    /** App background theme (Asset Pack 13). Plain UI preference, not part of AiConfig. */
    fun loadBackgroundTheme(): AppBackgroundTheme =
        prefs.getString(KEY_BACKGROUND_THEME, null)
            ?.let { runCatching { AppBackgroundTheme.valueOf(it) }.getOrNull() }
            ?: AppBackgroundTheme.PURE_OBSIDIAN

    fun saveBackgroundTheme(theme: AppBackgroundTheme) {
        prefs.edit().putString(KEY_BACKGROUND_THEME, theme.name).apply()
    }

    fun loadFlowPattern(): FlowPattern = FlowPattern.fromEncoded(prefs.getString("flow_pattern", null))

    /** Flow-only persistence never reads/writes cloud keys or reconfigures the AI provider. */
    fun saveFlowPattern(pattern: FlowPattern) {
        prefs.edit().putString("flow_pattern", pattern.encoded).apply()
    }

    companion object {
        private const val KEY_MODE = "engine_mode"
        private const val KEY_CORRUPT_MODE_NOTICE_PENDING = "corrupt_mode_notice_pending"
        /** Copy shown once when a stored AI mode could not be read (m9). */
        const val SETTINGS_RESET_NOTICE =
            "Your AI settings couldn't be read, so they were reset to defaults."
        private const val LEGACY_KEY_BOOST = "boost_enabled"
        private const val KEY_BASE_URL = "boost_base_url"
        private const val KEY_MODEL = "boost_model"
        private const val KEY_API_KEY = "boost_api_key"
        private const val KEY_RATE = "sound_it_out_rate"
        private const val KEY_SFX_ENABLED = "sfx_enabled"
        private const val KEY_AUTO_READ_AFTER_SEARCH = "auto_read_after_search"
        private const val KEY_SELECTED_GGUF = "selected_gguf_file"
        private const val KEY_BACKGROUND_THEME = "background_theme"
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
