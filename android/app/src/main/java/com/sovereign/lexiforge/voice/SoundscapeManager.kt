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
    private val ready = mutableSetOf<Int>()
    private val pending = mutableMapOf<Int, Pair<Float, Float>>()
    private val soundLock = Any()
    private var released = false

    init {
        pool.setOnLoadCompleteListener { _, id, status ->
            synchronized(soundLock) {
                if (released) return@setOnLoadCompleteListener
                val cue = pending.remove(id)
                if (status == 0) {
                    ready += id
                    if (_sfxEnabled.value && !externalAudioActive && cue != null) pool.play(id, cue.second, cue.second, 1, 0, cue.first)
                } else {
                    loaded.entries.removeAll { it.value == id }
                }
            }
        }
    }

    private val _sfxEnabled = MutableStateFlow(true)
    val sfxEnabled: StateFlow<Boolean> = _sfxEnabled.asStateFlow()

    /**
     * True while another app holds audio focus (m37). Set by the voice output
     * engine on focus loss/gain and cleared when we next acquire focus, so
     * ticks/chimes never play over another app's audio — and so a latched
     * loss cannot silence SFX forever after we speak again.
     */
    @Volatile private var externalAudioActive = false

    fun setExternalAudioActive(active: Boolean) {
        externalAudioActive = active
    }

    private fun playRaw(name: String, rate: Float = 1.0f, volume: Float = 0.7f, queueIfLoading: Boolean = true) {
        synchronized(soundLock) {
        if (released || !_sfxEnabled.value || externalAudioActive) return
        val soundId = loaded.getOrPut(name) {
            val resId = context.resources.getIdentifier(name, "raw", context.packageName)
            if (resId == 0) 0 else pool.load(context, resId, 1)
        }
        if (soundId != 0) {
            if (soundId in ready) pool.play(soundId, volume, volume, 1, 0, rate)
            else if (queueIfLoading) pending[soundId] = rate to volume
        }
        }
    }

    fun setSfxEnabled(enabled: Boolean) {
        synchronized(soundLock) {
            _sfxEnabled.value = enabled
            if (!enabled) pending.clear()
        }
    }

    fun playWordOpen() = playRaw("sfx_word_open")
    fun playNodeBloom(depth: Int) = playRaw("sfx_node_bloom", rate = (0.95f + depth * 0.08f).coerceAtMost(1.4f))
    fun playPinSnap() = playRaw("sfx_pin_snap")
    fun playSyllableTick() = playRaw("sfx_syllable_tick", volume = 0.45f)
    fun playMetronomeTick(isDownbeat: Boolean) = playRaw(
        "sfx_syllable_tick",
        rate = if (isDownbeat) 1.35f else 1.0f,
        volume = if (isDownbeat) 0.65f else 0.45f,
        // A late loaded tick is no longer on the beat (and could arrive after Pause).
        queueIfLoading = false,
    )
    fun playVoiceWake() = playRaw("sfx_voice_wake")
    fun playVoiceDone() = playRaw("sfx_voice_done")

    fun release() {
        synchronized(soundLock) {
        released = true
        _sfxEnabled.value = false
        loaded.clear()
        ready.clear()
        pending.clear()
        pool.setOnLoadCompleteListener(null)
        pool.release()
        }
    }
}
