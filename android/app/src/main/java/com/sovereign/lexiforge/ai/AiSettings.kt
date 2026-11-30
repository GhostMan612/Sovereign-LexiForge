package com.sovereign.lexiforge.ai

import android.content.Context

data class AiConfig(
    val engineMode: AiEngineMode = AiEngineMode.OFFLINE_FAST_PATH,
    val baseUrl: String = "https://api.openai.com/v1",
    val model: String = "gpt-4o-mini",
    val apiKey: String = "",
    val soundItOutRate: Float = 0.58f,
)

/** SharedPreferences-backed runtime configuration for the AI engine and TTS rate. */
class AiSettings(context: Context) {
    private val prefs = context.getSharedPreferences("lexiforge_settings", Context.MODE_PRIVATE)

    fun load(): AiConfig {
        val stored = prefs.getString(KEY_MODE, null)
        val mode = stored?.let { runCatching { AiEngineMode.valueOf(it) }.getOrNull() }
            ?: if (prefs.getBoolean(LEGACY_KEY_BOOST, false)) AiEngineMode.CLOUD_AI
            else AiEngineMode.OFFLINE_FAST_PATH
        return AiConfig(
            engineMode = mode,
            baseUrl = prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL,
            model = prefs.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL,
            apiKey = prefs.getString(KEY_API_KEY, "") ?: "",
            soundItOutRate = prefs.getFloat(KEY_RATE, DEFAULT_RATE),
        )
    }

    fun save(config: AiConfig) {
        prefs.edit()
            .putString(KEY_MODE, config.engineMode.name)
            .putString(KEY_BASE_URL, config.baseUrl)
            .putString(KEY_MODEL, config.model)
            .putString(KEY_API_KEY, config.apiKey)
            .putFloat(KEY_RATE, config.soundItOutRate)
            .apply()
    }

    private companion object {
        const val KEY_MODE = "engine_mode"
        const val LEGACY_KEY_BOOST = "boost_enabled"
        const val KEY_BASE_URL = "boost_base_url"
        const val KEY_MODEL = "boost_model"
        const val KEY_API_KEY = "boost_api_key"
        const val KEY_RATE = "sound_it_out_rate"
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_MODEL = "gpt-4o-mini"
        const val DEFAULT_RATE = 0.58f
    }
}
