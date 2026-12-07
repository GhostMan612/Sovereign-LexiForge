// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.app.Application
import androidx.annotation.Keep
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.voice.VoiceInputEngine
import kotlinx.coroutines.flow.SharedFlow
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the voice turn lifecycle: speech input -> offline fast-path / AI -> speech output.
 * Kept activity-scoped so state survives configuration changes (not process death).
 */
@Keep
class AiVoiceViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LexiForgeApp
    private val voiceInput: VoiceInputEngine = app.voiceInput
    private val voiceOutput: VoiceOutputEngine = app.voiceOutput
    // Reads the app's current orchestrator so live AI engine changes take effect immediately.
    private val orchestrator: AiOrchestrator get() = app.orchestrator
    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    /** Lemma open on screen (the Dossier word), used to resolve "this word" / "it". */
    private var activeWord: String? = null

    fun setActiveWord(word: String?) {
        activeWord = word?.trim()?.takeIf { it.isNotBlank() }
    }

    /** Navigation requested by the LLM's open_word tool (Dossier or Root Map). */
    val navigationEvents: SharedFlow<NavigationEvent> = app.navigationEvents
    private var awaitingSpeechCompletion = false
    private var utteranceJob: Job? = null
    /**
     * True while a voice turn is in flight. OR-ed with [LexiForgeApp.engineBusy]
     * for [VoiceUiState.isGenerating]: engineBusy only ever fires for the
     * onboard GGUF provider, so the turn flag is what makes the orb spinner
     * show in cloud/offline mode.
     */
    private val turnActive = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            voiceInput.isListening.collect { listening ->
                _uiState.update { it.copy(isListening = listening) }
            }
        }
        viewModelScope.launch {
            voiceInput.partialTranscript.collect { text ->
                _uiState.update { it.copy(transcript = text) }
            }
        }
        viewModelScope.launch {
            voiceInput.isReconnecting.collect { reconnecting ->
                _uiState.update { it.copy(isReconnecting = reconnecting) }
            }
        }
        // Q2 (G1-2, m42): surface the live mic level so the orb glow can
        // track it. Collected like every other engine flow here.
        viewModelScope.launch {
            voiceInput.audioLevel.collect { level ->
                _uiState.update { it.copy(audioLevel = level) }
            }
        }
        viewModelScope.launch {
            combine(app.engineBusy, turnActive) { busy, active -> busy || active }
                .collect { generating ->
                    _uiState.update { it.copy(isGenerating = generating) }
                }
        }
        viewModelScope.launch {
            app.voiceErrorEvents.collect { message ->
                _uiState.update { it.copy(error = message) }
            }
        }
        viewModelScope.launch {
            var wasSpeaking = false
            voiceOutput.isSpeaking.collect { speaking ->
                if (wasSpeaking && !speaking && awaitingSpeechCompletion) {
                    awaitingSpeechCompletion = false
                    app.soundscape.playVoiceDone()
                }
                wasSpeaking = speaking
            }
        }
    }

    fun startListening() {
        utteranceJob?.cancel()
        utteranceJob = null
        turnActive.value = false
        awaitingSpeechCompletion = false
        voiceOutput.stop() // Barge-in: stop any in-flight TTS before listening.
        app.soundscape.playVoiceWake()
        _uiState.update {
            it.copy(
                transcript = "",
                reply = "",
                suggestedWords = emptyList(),
                toolEvents = emptyList(),
                error = null,
                errorOpensSettings = false,
                requiresModelSetup = false,
            )
        }
        voiceInput.startListening(
            onFinalResult = { text ->
                _uiState.update { it.copy(transcript = text) }
                handleUtterance(text)
            },
            onError = { message ->
                _uiState.update { it.copy(isListening = false, error = message) }
            },
        )
    }

    fun stopListening() {
        voiceInput.stopListening()
        _uiState.update { it.copy(isListening = false) }
    }

    /** Stops STT, TTS, and any in-flight utterance turn (called on Activity pause or VM clear). */
    fun stopAll() {
        utteranceJob?.cancel()
        utteranceJob = null
        // SW-K2: a cancelled coroutine cannot interrupt the blocking JNI
        // call, so ask the provider to stop the native decode itself. The
        // engine stays loaded — this is a turn-cancel, not an engine destroy.
        orchestrator.cancelGeneration()
        turnActive.value = false
        awaitingSpeechCompletion = false
        voiceInput.stopListening()
        voiceOutput.stop()
        _uiState.update { it.copy(isListening = false, isGenerating = false) }
    }

    /** Debug/QA hook: routes a typed utterance through the same fast-path/AI turn as speech. */
    fun submitText(text: String, activeWord: String? = this.activeWord) {
        if (text.isBlank()) return
        awaitingSpeechCompletion = false
        // A typed/hint turn must not race a still-live microphone turn.
        voiceInput.stopListening()
        voiceOutput.stop()
        app.soundscape.playVoiceWake()
        _uiState.update {
            it.copy(transcript = text, reply = "", error = null, errorOpensSettings = false, requiresModelSetup = false, isListening = false)
        }
        handleUtterance(text, activeWord)
    }

    fun onPermissionDenied() {
        _uiState.update {
            it.copy(error = "Microphone permission is required for voice input.")
        }
    }

    private fun handleUtterance(text: String, activeWord: String? = this.activeWord) {
        // SW-K2: superseding a turn must stop its native decode, not just its
        // coroutine — the audit lists "submit a new turn" as a cancel gesture,
        // and a cancelled coroutine cannot interrupt the blocking JNI call.
        // The native cancel is keyed to the running generation, so it can
        // never spill onto the new turn starting below.
        if (utteranceJob != null) {
            orchestrator.cancelGeneration()
        }
        utteranceJob?.cancel()
        utteranceJob = null
        // Mirror isGenerating around the turn itself: engineBusy only ever
        // fires for the onboard GGUF provider, so without this the orb
        // spinner never shows in cloud/offline mode. turnActive is OR-ed
        // with engineBusy (see init) rather than written to isGenerating
        // directly, so a late engineBusy replay cannot clobber the flag.
        turnActive.value = true
        utteranceJob = viewModelScope.launch(ioDispatcher) {
            try {
                val turn = try {
                    ensureActive()
                    orchestrator.handleUserUtterance(text, activeWord)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: LlmFailureException) {
                    // R1: typed transport failure — the orb shows the typed
                    // message, never a raw `LLM HTTP …` dump; a 401 also
                    // offers the "Open Settings" action (X-m1).
                    ensureActive()
                    _uiState.update {
                        it.copy(
                            reply = "",
                            error = error.failure.userMessage,
                            errorOpensSettings = error.failure.opensSettings,
                        )
                    }
                    return@launch
                } catch (error: Exception) {
                    ensureActive()
                    _uiState.update { it.copy(reply = "", error = error.orUnknown()) }
                    return@launch
                }
                ensureActive()
                withContext(Dispatchers.Main) {
                    ensureActive()
                    _uiState.update { state ->
                        state.copy(
                            reply = turn.spokenReply,
                            suggestedWords = turn.suggestedWords,
                            toolEvents = turn.toolEvents,
                            error = null,
                            requiresModelSetup = turn.requiresModelSetup,
                        )
                    }
                    if (turn.spokenReply.isNotBlank()) {
                        awaitingSpeechCompletion = true
                        if (!voiceOutput.isSpeaking.value) {
                            voiceOutput.speakNormal(turn.spokenReply)
                        }
                        // Else the fast path already spoke (Sound It Out): a
                        // speakNormal here would stop the in-flight syllables
                        // via enqueue, so the done cue is armed instead and
                        // the reply text is shown without re-speaking.
                    }
                }
            } finally {
                // Only the latest turn may clear the flag: a superseded turn
                // finishing (or being cancelled) must not hide a newer turn.
                if (utteranceJob === coroutineContext[Job]) {
                    turnActive.value = false
                }
            }
        }
    }

    override fun onCleared() {
        stopAll()
        super.onCleared()
    }
}

private fun Throwable.orUnknown(): String = message ?: "unknown error"
