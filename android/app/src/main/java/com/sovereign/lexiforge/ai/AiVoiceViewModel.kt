// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.app.Application
import androidx.annotation.Keep
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.voice.VoiceInputEngine
import kotlinx.coroutines.flow.Flow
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

    private val _uiState: MutableStateFlow<VoiceUiState> = MutableStateFlow(VoiceUiState.Idle())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    // P5: phase transitions for the sealed VoiceUiState. Each engine signal
    // maps to a phase change, and a signal that is irrelevant in the
    // current phase is dropped (it must not resurrect a superseded phase):
    // a late `isListening=false` after a turn started must not end the
    // turn, and a late `isGenerating=false` after the turn already settled
    // must not clear the new Idle/Error.
    /** Replaces the turn record in any phase (heard text, reply, suggestions). */
    private fun VoiceUiState.withContent(transform: VoiceUiState.Content.() -> VoiceUiState.Content): VoiceUiState =
        when (this) {
            is VoiceUiState.Idle -> copy(content = content.transform())
            is VoiceUiState.Listening -> copy(content = content.transform())
            is VoiceUiState.Generating -> copy(content = content.transform())
            is VoiceUiState.Error -> copy(content = content.transform())
        }

    /** Engine STT signal: true starts Listening (a fresh listen supersedes
     * an error, as startListening does); false ends Listening only. */
    private fun VoiceUiState.withListening(listening: Boolean): VoiceUiState =
        when {
            listening -> when (this) {
                is VoiceUiState.Idle -> VoiceUiState.Listening(content)
                is VoiceUiState.Error -> VoiceUiState.Listening(content)
                is VoiceUiState.Listening, is VoiceUiState.Generating -> this
            }
            else -> when (this) {
                is VoiceUiState.Listening -> VoiceUiState.Idle(content)
                else -> this
            }
        }

    /** Live mic level; only meaningful while Listening. */
    private fun VoiceUiState.withAudioLevel(level: Float): VoiceUiState =
        if (this is VoiceUiState.Listening) copy(audioLevel = level) else this

    /** STT auto-retry flag; only meaningful while Listening. */
    private fun VoiceUiState.withReconnecting(reconnecting: Boolean): VoiceUiState =
        if (this is VoiceUiState.Listening) copy(isReconnecting = reconnecting) else this

    /** Turn-active signal: true starts Generating from any phase (a new
     * turn supersedes an error); false ends Generating only. */
    private fun VoiceUiState.withGenerating(generating: Boolean): VoiceUiState =
        when {
            generating -> when (this) {
                is VoiceUiState.Generating -> this
                else -> VoiceUiState.Generating(content)
            }
            else -> when (this) {
                is VoiceUiState.Generating -> VoiceUiState.Idle(content)
                else -> this
            }
        }

    /** A turn or playback failed: Error over the current turn record. The
     * flat state's `requiresModelSetup` is preserved from the phase that
     * held it (it was never cleared by a failure). */
    private fun VoiceUiState.asError(message: String, opensSettings: Boolean = false): VoiceUiState =
        when (this) {
            is VoiceUiState.Error -> copy(message = message, opensSettings = opensSettings)
            else -> VoiceUiState.Error(message, content, opensSettings, requiresModelSetup)
        }

    /** Lemma open on screen (the Dossier word), used to resolve "this word" / "it". */
    private var activeWord: String? = null

    fun setActiveWord(word: String?) {
        activeWord = word?.trim()?.takeIf { it.isNotBlank() }
    }

    /** Navigation requested by the LLM's open_word tool (Dossier or Root Map). */
    val navigationEvents: Flow<NavigationEvent> = app.navigationEvents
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
                _uiState.update { it.withListening(listening) }
            }
        }
        viewModelScope.launch {
            voiceInput.partialTranscript.collect { text ->
                _uiState.update { it.withContent { copy(transcript = text) } }
            }
        }
        viewModelScope.launch {
            voiceInput.isReconnecting.collect { reconnecting ->
                _uiState.update { it.withReconnecting(reconnecting) }
            }
        }
        // Q2 (G1-2, m42): surface the live mic level so the orb glow can
        // track it. Collected like every other engine flow here.
        viewModelScope.launch {
            voiceInput.audioLevel.collect { level ->
                _uiState.update { it.withAudioLevel(level) }
            }
        }
        viewModelScope.launch {
            combine(app.engineBusy, turnActive) { busy, active -> busy || active }
                .collect { generating ->
                    _uiState.update { it.withGenerating(generating) }
                }
        }
        viewModelScope.launch {
            app.voiceErrorEvents.collect { message ->
                _uiState.update { it.asError(message) }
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
        // A fresh listen clears the previous turn and any error, as before.
        _uiState.update { VoiceUiState.Listening() }
        voiceInput.startListening(
            onFinalResult = { text ->
                _uiState.update { it.withContent { copy(transcript = text) } }
                handleUtterance(text)
            },
            onError = { message ->
                _uiState.update { it.asError(message) }
            },
        )
    }

    fun stopListening() {
        voiceInput.stopListening()
        _uiState.update { if (it is VoiceUiState.Listening) VoiceUiState.Idle(it.content) else it }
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
        // A stop clears a live listen / a running turn, but never the
        // error banner — exactly as the flat state behaved (it never
        // cleared `error` here).
        _uiState.update {
            when (it) {
                is VoiceUiState.Error -> it
                is VoiceUiState.Listening -> VoiceUiState.Idle(it.content)
                is VoiceUiState.Generating -> VoiceUiState.Idle(it.content)
                is VoiceUiState.Idle -> it
            }
        }
    }

    /** Debug/QA hook: routes a typed utterance through the same fast-path/AI turn as speech. */
    fun submitText(text: String, activeWord: String? = this.activeWord) {
        if (text.isBlank()) return
        awaitingSpeechCompletion = false
        // A typed/hint turn must not race a still-live microphone turn.
        voiceInput.stopListening()
        voiceOutput.stop()
        app.soundscape.playVoiceWake()
        // Typed text becomes the transcript; the reply and any error clear.
        // A turn already in flight stays Generating: the flat state never
        // cleared `isGenerating` here, and the turnActive combine only
        // re-fires on a change — resetting to Idle would strand the
        // spinner off while the superseding turn runs (the superseded
        // test proves it: the first turn's finally must not hide the
        // newer turn, and neither may this reset).
        _uiState.update {
            val content = VoiceUiState.Content(transcript = text)
            if (it is VoiceUiState.Generating) VoiceUiState.Generating(content) else VoiceUiState.Idle(content)
        }
        handleUtterance(text, activeWord)
    }

    fun onPermissionDenied() {
        _uiState.update { it.asError("Microphone permission is required for voice input.") }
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
                        VoiceUiState.Error(
                            message = error.failure.userMessage,
                            content = it.content.copy(reply = ""),
                            opensSettings = error.failure.opensSettings,
                            requiresModelSetup = it.requiresModelSetup,
                        )
                    }
                    return@launch
                } catch (error: Exception) {
                    ensureActive()
                    _uiState.update {
                        VoiceUiState.Error(
                            message = error.orUnknown(),
                            content = it.content.copy(reply = ""),
                            requiresModelSetup = it.requiresModelSetup,
                        )
                    }
                    return@launch
                }
                ensureActive()
                withContext(Dispatchers.Main) {
                    ensureActive()
                    _uiState.update { state ->
                        VoiceUiState.Idle(
                            content = state.content.copy(
                                reply = turn.spokenReply,
                                suggestedWords = turn.suggestedWords,
                                toolEvents = turn.toolEvents,
                            ),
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
