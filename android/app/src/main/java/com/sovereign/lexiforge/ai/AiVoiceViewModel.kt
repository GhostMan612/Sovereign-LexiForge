package com.sovereign.lexiforge.ai

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.voice.VoiceInputEngine
import kotlinx.coroutines.flow.SharedFlow
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Owns the voice turn lifecycle: speech input -> offline fast-path / AI -> speech output.
 * Kept activity-scoped so state survives configuration changes (not process death).
 */
class AiVoiceViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as LexiForgeApp
    private val voiceInput: VoiceInputEngine = app.voiceInput
    private val voiceOutput: VoiceOutputEngine = app.voiceOutput
    // Reads the app's current orchestrator so live Boost Mode changes take effect immediately.
    private val orchestrator: AiOrchestrator get() = app.orchestrator

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()

    /** Navigation requested by the LLM's open_word tool (Dossier or Root Map). */
    val navigationEvents: SharedFlow<NavigationEvent> = app.navigationEvents
    private var awaitingSpeechCompletion = false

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
            app.engineBusy.collect { busy ->
                _uiState.update { it.copy(isGenerating = busy) }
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

    /** Debug/QA hook: routes a typed utterance through the same fast-path/AI turn as speech. */
    fun submitText(text: String) {
        if (text.isBlank()) return
        awaitingSpeechCompletion = false
        voiceOutput.stop()
        app.soundscape.playVoiceWake()
        _uiState.update { it.copy(transcript = text, reply = "", error = null, requiresModelSetup = false) }
        handleUtterance(text)
    }

    fun onPermissionDenied() {
        _uiState.update {
            it.copy(error = "Microphone permission is required for voice input.")
        }
    }

    private fun handleUtterance(text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val turn = try {
                orchestrator.handleUserUtterance(text)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _uiState.update { it.copy(reply = "", isGenerating = false, error = error.orUnknown()) }
                return@launch
            }
            withContext(Dispatchers.Main) {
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
                    voiceOutput.speakNormal(turn.spokenReply)
                }
            }
        }
    }

    override fun onCleared() {
        voiceInput.stopListening()
        voiceOutput.stop()
        super.onCleared()
    }
}

private fun Throwable.orUnknown(): String = message ?: "unknown error"
