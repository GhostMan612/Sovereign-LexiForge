package com.sovereign.lexiforge.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Zero-latency UI SFX for the Toxic Creationz Studio cues in res/raw/. */
class SoundscapeManager(private val context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val loaded = mutableMapOf<String, Int>()

    private val _sfxEnabled = MutableStateFlow(true)
    val sfxEnabled: StateFlow<Boolean> = _sfxEnabled.asStateFlow()

    private fun playRaw(name: String, rate: Float = 1.0f, volume: Float = 0.7f) {
        if (!_sfxEnabled.value) return
        val soundId = loaded.getOrPut(name) {
            val resId = context.resources.getIdentifier(name, "raw", context.packageName)
            if (resId == 0) 0 else pool.load(context, resId, 1)
        }
        if (soundId != 0) pool.play(soundId, volume, volume, 1, 0, rate)
    }

    fun setSfxEnabled(enabled: Boolean) {
        _sfxEnabled.value = enabled
    }

    fun playWordOpen() = playRaw("sfx_word_open")
    fun playNodeBloom(depth: Int) = playRaw("sfx_node_bloom", rate = (0.95f + depth * 0.08f).coerceAtMost(1.4f))
    fun playPinSnap() = playRaw("sfx_pin_snap")
    fun playSyllableTick() = playRaw("sfx_syllable_tick", volume = 0.45f)
    fun playVoiceWake() = playRaw("sfx_voice_wake")
    fun playVoiceDone() = playRaw("sfx_voice_done")

    fun release() {
        _sfxEnabled.value = false
        loaded.clear()
        pool.release()
    }
}
