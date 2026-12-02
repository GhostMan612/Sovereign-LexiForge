package com.sovereign.lexiforge.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

class AndroidVoiceInputEngine(private val context: Context) : VoiceInputEngine {
    private val _isListening = MutableStateFlow(false)
    override val isListening: StateFlow<Boolean> = _isListening

    private val _partialTranscript = MutableStateFlow("")
    override val partialTranscript: StateFlow<String> = _partialTranscript

    private var recognizer: SpeechRecognizer? = null

    override fun startListening(onFinalResult: (String) -> Unit, onError: (String) -> Unit) {
        stopListening()
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { _isListening.value = true }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { _isListening.value = false }
            override fun onError(error: Int) {
                _isListening.value = false
                onError("STT error code: $error")
            }
            override fun onResults(results: Bundle?) {
                _isListening.value = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                _partialTranscript.value = text
                if (text.isNotBlank()) onFinalResult(text)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                _partialTranscript.value = text
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        sr.startListening(intent)
    }

    override fun stopListening() {
        _isListening.value = false
        recognizer?.stopListening()
        recognizer?.destroy()
        recognizer = null
    }

    override fun release() = stopListening()
}

class AndroidVoiceOutputEngine(
    context: Context,
    private val soundscape: SoundscapeManager,
) : VoiceOutputEngine {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile private var isDucked = false
    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> stop()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> isDucked = true
            AudioManager.AUDIOFOCUS_GAIN -> isDucked = false
        }
    }
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setOnAudioFocusChangeListener(focusChangeListener)
        .build()

    private val _activeSyllableIndex = MutableStateFlow(-1)
    override val activeSyllableIndex: StateFlow<Int> = _activeSyllableIndex

    private val _isSpeaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _isSpeaking

    private val pending = ArrayDeque<() -> Unit>()
    private var ttsReady = false
    private var soundItOutRate = 0.58f
    private lateinit var tts: TextToSpeech

    init {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS && ::tts.isInitialized) {
                val languageResult = tts.setLanguage(Locale.US)
                ttsReady = languageResult != TextToSpeech.LANG_MISSING_DATA &&
                    languageResult != TextToSpeech.LANG_NOT_SUPPORTED
            } else {
                ttsReady = false
            }
            if (ttsReady) drainPending() else clearPending()
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val id = utteranceId.orEmpty()
                if (id.startsWith("pause_") || id.startsWith("cpause_") || id == "end_seq") return
                _isSpeaking.value = true
                if (id.startsWith("syl_")) {
                    val index = id.removePrefix("syl_").toIntOrNull() ?: -1
                    _activeSyllableIndex.value = index
                    soundscape.playSyllableTick()
                }
            }

            override fun onDone(utteranceId: String?) {
                val id = utteranceId.orEmpty()
                if (id == "end_seq" || id == "normal") {
                    _isSpeaking.value = false
                    _activeSyllableIndex.value = -1
                    audioManager.abandonAudioFocusRequest(focusRequest)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _isSpeaking.value = false
                _activeSyllableIndex.value = -1
                audioManager.abandonAudioFocusRequest(focusRequest)
            }
        })
    }

    /** Speak requests made before TTS finishes initialising are queued and replayed in order. */
    @Synchronized
    private fun enqueue(action: () -> Unit) {
        if (ttsReady) action() else pending.addLast(action)
    }

    @Synchronized
    private fun drainPending() {
        while (pending.isNotEmpty()) pending.removeFirst().invoke()
    }

    @Synchronized
    private fun clearPending() = pending.clear()

    private fun requestFocus(): Boolean =
        audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

    private fun speechParams(): Bundle = Bundle().apply {
        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, if (isDucked) 0.25f else 1.0f)
    }

    override fun speakNormal(text: String) = enqueue {
        if (!requestFocus()) {
            _isSpeaking.value = false
            return@enqueue
        }
        tts.setSpeechRate(1.0f)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, speechParams(), "normal")
    }

    override fun soundItOut(syllables: List<String>) {
        if (syllables.isEmpty()) {
            // Was a silent no-op inside enqueue: the dossier had no
            // syllable_text, so the button appeared to do nothing. Callers
            // now fall back to the whole word; an empty list here is a bug,
            // not a quiet success. Logged at call time, not when TTS drains.
            Log.w("LexiForgeVoice", "soundItOut called with an empty syllable list; nothing to speak")
            return
        }
        enqueue {
            if (!requestFocus()) {
                _isSpeaking.value = false
                return@enqueue
            }
            tts.setSpeechRate(soundItOutRate)
            val params = speechParams()
            syllables.forEachIndexed { index, syllable ->
                val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                tts.speak(syllable, mode, params, "syl_$index")
                tts.playSilentUtterance(180L, TextToSpeech.QUEUE_ADD, "pause_$index")
            }
            tts.playSilentUtterance(50L, TextToSpeech.QUEUE_ADD, "end_seq")
        }
    }

    override fun speakCadence(lines: String) = enqueue {
        val nonBlank = lines.lines().filter { it.isNotBlank() }
        if (nonBlank.isEmpty()) return@enqueue
        if (!requestFocus()) {
            _isSpeaking.value = false
            return@enqueue
        }
        tts.setSpeechRate(0.92f)
        val params = speechParams()
        nonBlank.forEachIndexed { index, line ->
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts.speak(line, mode, params, "cadence_$index")
            tts.playSilentUtterance(240L, TextToSpeech.QUEUE_ADD, "cpause_$index")
        }
        tts.playSilentUtterance(50L, TextToSpeech.QUEUE_ADD, "end_seq")
    }

    override fun setSoundItOutRate(rate: Float) {
        soundItOutRate = rate.coerceIn(0.45f, 0.80f)
    }

    override fun stop() {
        clearPending()
        if (::tts.isInitialized) tts.stop()
        isDucked = false
        _isSpeaking.value = false
        _activeSyllableIndex.value = -1
        audioManager.abandonAudioFocusRequest(focusRequest)
    }

    override fun release() {
        clearPending()
        ttsReady = false
        isDucked = false
        if (::tts.isInitialized) tts.shutdown()
        audioManager.abandonAudioFocusRequest(focusRequest)
    }
}
