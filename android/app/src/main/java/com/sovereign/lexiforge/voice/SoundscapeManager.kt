package com.sovereign.lexiforge.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/**
 * Zero-latency UI SFX + BGM manager wired for Toxic Creationz Studio .ogg assets in res/raw/.
 * Gracefully no-ops until .ogg cues are dropped into res/raw/.
 */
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
    var sfxEnabled: Boolean = true

    private fun playRaw(name: String, rate: Float = 1.0f, volume: Float = 0.7f) {
        if (!sfxEnabled) return
        val soundId = loaded.getOrPut(name) {
            val resId = context.resources.getIdentifier(name, "raw", context.packageName)
            if (resId == 0) 0 else pool.load(context, resId, 1)
        }
        if (soundId != 0) pool.play(soundId, volume, volume, 1, 0, rate)
    }

    fun playWordOpen() = playRaw("sfx_word_open")
    fun playNodeBloom(depth: Int) = playRaw("sfx_node_bloom", rate = (0.95f + depth * 0.08f).coerceAtMost(1.4f))
    fun playPinSnap() = playRaw("sfx_pin_snap")
    fun playSyllableTick() = playRaw("sfx_syllable_tick", volume = 0.45f)
    fun playVoiceWake() = playRaw("sfx_voice_wake")
    fun playVoiceDone() = playRaw("sfx_voice_done")

    /** Releases the SoundPool on process teardown. */
    fun release() {
        sfxEnabled = false
        loaded.clear()
        pool.release()
    }
}
