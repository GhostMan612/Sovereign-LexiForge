// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class SpeakMode { NORMAL, SOUND_IT_OUT, CADENCE }

interface VoiceInputEngine {
    val isListening: StateFlow<Boolean>
    val partialTranscript: StateFlow<String>
    /** True while the engine is automatically retrying after a recoverable error. */
    val isReconnecting: StateFlow<Boolean>
    /**
     * Q2 (G1-2, m42): live mic level, normalised 0f (silence) .. 1f (loud),
     * from `RecognitionListener.onRmsChanged`. 0f when not listening. This is
     * the signal the Voice Orb glow (and any future Filament/Lottie orb)
     * reads — without it both would replay the idle timer at higher cost.
     */
    val audioLevel: StateFlow<Float>
        get() = MutableStateFlow(0f)
    fun startListening(onFinalResult: (String) -> Unit, onError: (String) -> Unit)
    fun stopListening()
    fun release() = Unit
}

interface VoiceOutputEngine {
    val activeSyllableIndex: StateFlow<Int>
    val activeBeatIndex: StateFlow<Int>
    val isSpeaking: StateFlow<Boolean>
    /** Latest speech failure (no TTS language, focus denied); null when speech is healthy. */
    val ttsError: StateFlow<String?>
        get() = MutableStateFlow<String?>(null)
    fun speakNormal(text: String)
    fun soundItOut(syllables: List<String>)
    fun speakCadence(lines: String)
    fun speakFlowBar(chunks: List<Pair<String, Float>>, bpm: Int = 92)
    fun stop()
    fun setSoundItOutRate(rate: Float) = Unit
    fun release() = Unit
}
