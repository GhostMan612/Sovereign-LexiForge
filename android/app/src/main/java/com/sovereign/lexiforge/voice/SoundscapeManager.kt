// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.sovereign.lexiforge.R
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

    // Static resource map (no reflection): R8/resource shrinking can never
    // silently strip a cue that is looked up by string name at runtime.
    private val rawSounds: Map<String, Int> = mapOf(
        "sfx_word_open" to R.raw.sfx_word_open,
        "sfx_node_bloom" to R.raw.sfx_node_bloom,
        "sfx_pin_snap" to R.raw.sfx_pin_snap,
        "sfx_syllable_tick" to R.raw.sfx_syllable_tick,
        "sfx_voice_wake" to R.raw.sfx_voice_wake,
        "sfx_voice_done" to R.raw.sfx_voice_done,
    )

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
        val resId = rawSounds[name] ?: return
        val soundId = loaded[name] ?: pool.load(context, resId, 1).also { if (it != 0) loaded[name] = it }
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
