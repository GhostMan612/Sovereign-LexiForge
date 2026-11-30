package com.sovereign.lexiforge.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.util.Log
import com.sovereign.lexiforge.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Zero-latency UI SFX + looping ambient BGM manager for the Toxic Creationz Studio
 * cues in res/raw/. No-ops gracefully until the .ogg cues are present.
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

    private val _sfxEnabled = MutableStateFlow(true)
    val sfxEnabled: StateFlow<Boolean> = _sfxEnabled.asStateFlow()

    private val _bgmEnabled = MutableStateFlow(true)
    val bgmEnabled: StateFlow<Boolean> = _bgmEnabled.asStateFlow()

    private var bgm: MediaPlayer? = null
    private var bgmResId: Int = R.raw.bgm_title_ambient
    private var voiceActive = false
    private var pausedByLifecycle = false

    private fun playRaw(name: String, rate: Float = 1.0f, volume: Float = 0.7f) {
        if (!_sfxEnabled.value) return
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

    fun setSfxEnabled(enabled: Boolean) {
        _sfxEnabled.value = enabled
    }

    fun setBgmEnabled(enabled: Boolean) {
        _bgmEnabled.value = enabled
        if (enabled) startBgm() else stopBgm()
    }

    /** Switch between manifest BGM cues; calling with the current track is a no-op. */
    fun setBgm(assetName: String) {
        val resId = context.resources.getIdentifier(assetName, "raw", context.packageName)
        if (resId == 0 || resId == bgmResId) return
        bgmResId = resId
        if (_bgmEnabled.value && !pausedByLifecycle) startBgm()
    }

    private fun startBgm() {
        if (!_bgmEnabled.value || pausedByLifecycle) return
        stopBgm()
        bgm = runCatching {
            MediaPlayer.create(context, bgmResId)?.apply {
                isLooping = true
                applyVolume()
                start()
            }
        }.onFailure { Log.w("SoundscapeManager", "Could not start ambient BGM: ${it.message}") }.getOrNull()
    }

    private fun stopBgm() {
        bgm?.runCatching {
            stop()
            release()
        }
        bgm = null
    }

    /** Duck ambient music to 15% while STT or TTS is active. */
    fun setVoiceActive(active: Boolean) {
        if (voiceActive == active) return
        voiceActive = active
        applyVolume()
    }

    private fun applyVolume() {
        val volume = if (voiceActive) 0.15f else 1f
        bgm?.setVolume(volume, volume)
    }

    fun pause() {
        pausedByLifecycle = true
        bgm?.pause()
    }

    fun resume() {
        pausedByLifecycle = false
        if (!_bgmEnabled.value) return
        if (bgm == null) startBgm() else bgm?.start()
    }

    /** Releases SoundPool and MediaPlayer on process teardown. */
    fun release() {
        _sfxEnabled.value = false
        _bgmEnabled.value = false
        stopBgm()
        loaded.clear()
        pool.release()
    }
}
