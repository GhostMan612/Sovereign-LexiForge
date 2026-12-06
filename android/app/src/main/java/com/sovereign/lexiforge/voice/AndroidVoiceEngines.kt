// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.sovereign.lexiforge.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToLong

class AndroidVoiceInputEngine internal constructor(
    private val context: Context,
    private val isRecognitionAvailable: () -> Boolean,
    private val recognizerFactory: () -> SpeechRecognizer,
    private val intentFactory: (preferOffline: Boolean) -> Intent,
) : VoiceInputEngine {
    constructor(context: Context) : this(
        context = context,
        isRecognitionAvailable = { SpeechRecognizer.isRecognitionAvailable(context) },
        recognizerFactory = { SpeechRecognizer.createSpeechRecognizer(context) },
        intentFactory = { preferOffline ->
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                if (preferOffline) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
            }
        },
    )

    companion object {
        /** Errors that commonly stem from EXTRA_PREFER_OFFLINE when an offline pack/service disconnects. */
        fun shouldRetryWithoutPreferOffline(error: Int): Boolean =
            error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
                error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE

        /**
         * Q2 (G1-2, m42): normalises `onRmsChanged` dB to 0f..1f. The
         * recognizer reports roughly 0 dB (silence) to ~10 dB (loud); the
         * scale is clamped, never extrapolated. Pure function, unit-tested.
         */
        fun normalizeRmsLevel(rmsdB: Float): Float = (rmsdB / 10f).coerceIn(0f, 1f)

        /** Maps SpeechRecognizer error integers to clear user-facing copy. */
        fun mapSpeechError(error: Int): String = when (error) {
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                "Speech network timed out — tap Speak to retry"
            SpeechRecognizer.ERROR_NETWORK ->
                "Network unavailable for speech recognition — reconnect or type your search"
            SpeechRecognizer.ERROR_AUDIO ->
                "Microphone audio error — check microphone access and try again"
            SpeechRecognizer.ERROR_SERVER ->
                "Speech recognition service error — tap Speak to retry"
            SpeechRecognizer.ERROR_CLIENT ->
                "Speech recognition cancelled — tap Speak to try again"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                "No speech detected — tap Speak and try again"
            SpeechRecognizer.ERROR_NO_MATCH ->
                "Didn't catch that — try speaking again"
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                "Speech recognizer busy — wait a moment and tap Speak"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                "Microphone permission required"
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
                "Too many speech requests — wait a moment and try again"
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
                "Speech service disconnected — tap Speak to retry"
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
                "Speech language is not supported by the system recognizer"
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                "Speech language pack unavailable — check system Voice Input settings"
            else ->
                "Speech recognition unavailable (code $error) — tap Speak to retry"
        }
    }

    private val _isListening = MutableStateFlow(false)
    override val isListening: StateFlow<Boolean> = _isListening

    private val _partialTranscript = MutableStateFlow("")
    override val partialTranscript: StateFlow<String> = _partialTranscript

    private val _isReconnecting = MutableStateFlow(false)
    override val isReconnecting: StateFlow<Boolean> = _isReconnecting

    private val _audioLevel = MutableStateFlow(0f)
    override val audioLevel: StateFlow<Float> = _audioLevel

    private var recognizer: SpeechRecognizer? = null
    private var sessionToken: Int = 0

    override fun startListening(onFinalResult: (String) -> Unit, onError: (String) -> Unit) {
        stopListening()
        _partialTranscript.value = ""
        _isReconnecting.value = false
        _audioLevel.value = 0f
        if (!isRecognitionAvailable()) {
            _isListening.value = false
            onError("Speech recognition is not available on this device.")
            return
        }
        startAttempt(
            preferOffline = true,
            allowOfflineFallback = true,
            onFinalResult = onFinalResult,
            onError = onError,
        )
    }

    private fun startAttempt(
        preferOffline: Boolean,
        allowOfflineFallback: Boolean,
        onFinalResult: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        val token = ++sessionToken
        val sr = recognizerFactory()
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (token != sessionToken) return
                _isListening.value = true
            }

            override fun onBeginningOfSpeech() {}
            // Q2 (G1-2, m42): the recognizer delivers mic RMS and the app
            // used to discard it (empty no-op). It now feeds audioLevel,
            // normalised 0f..1f, which the Voice Orb glow reads. Stale
            // sessions (token mismatch) are ignored like every other
            // callback here.
            override fun onRmsChanged(rmsdB: Float) {
                if (token != sessionToken) return
                _audioLevel.value = normalizeRmsLevel(rmsdB)
            }
            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (token != sessionToken) return
                _isListening.value = false
                _audioLevel.value = 0f
            }

            override fun onError(error: Int) {
                if (token != sessionToken) return
                if (allowOfflineFallback && shouldRetryWithoutPreferOffline(error)) {
                    // Single automatic retry (offline -> online). Surface it so the
                    // orb can show a transient "reconnecting" state instead of
                    // silently recovering — or silently failing on the 2nd attempt.
                    _isReconnecting.value = true
                    tearDownRecognizer()
                    startAttempt(
                        preferOffline = false,
                        allowOfflineFallback = false,
                        onFinalResult = onFinalResult,
                        onError = onError,
                    )
                    return
                }
                _isListening.value = false
                _isReconnecting.value = false
                _audioLevel.value = 0f
                tearDownRecognizer()
                onError(mapSpeechError(error))
            }

            override fun onResults(results: Bundle?) {
                if (token != sessionToken) return
                _isListening.value = false
                _isReconnecting.value = false
                _audioLevel.value = 0f
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                _partialTranscript.value = text
                tearDownRecognizer()
                if (text.isNotBlank()) onFinalResult(text)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (token != sessionToken) return
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                _partialTranscript.value = text
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        // startListening() can throw (service busy / illegal state); a throw here
        // would propagate to AiVoiceViewModel.startListening() on the main thread.
        // Route it to onError like any other recognizer failure instead.
        runCatching { sr.startListening(intentFactory(preferOffline)) }
            .onFailure {
                _isListening.value = false
                _isReconnecting.value = false
                tearDownRecognizer()
                onError("Speech recognition failed to start — tap Speak to retry")
            }
    }

    private fun tearDownRecognizer() {
        sessionToken++
        val current = recognizer
        recognizer = null
        if (current != null) {
            runCatching { current.cancel() }
            runCatching { current.destroy() }
        }
    }

    override fun stopListening() {
        _isListening.value = false
        _isReconnecting.value = false
        _audioLevel.value = 0f
        val current = recognizer
        sessionToken++
        recognizer = null
        if (current != null) {
            runCatching { current.stopListening() }
            runCatching { current.destroy() }
        }
    }

    override fun release() = stopListening()
}

internal interface SpeechFocus {
    val isDucked: Boolean
    /** Permanent loss: another app took focus for good. */
    var onLoss: () -> Unit
    /** Transient loss (notification, voice assistant): pause, resume on gain. */
    var onTransientLoss: () -> Unit
    /** Focus regained after a transient loss or duck. */
    var onGain: () -> Unit
    /** Duck state changed; the argument is the new isDucked value. */
    var onDuckChanged: (Boolean) -> Unit
    fun acquire(): Boolean
    fun release()
}

private class AndroidSpeechFocus(context: Context) : SpeechFocus {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    @Volatile override var isDucked = false
    override var onLoss: () -> Unit = {}
    override var onTransientLoss: () -> Unit = {}
    override var onGain: () -> Unit = {}
    override var onDuckChanged: (Boolean) -> Unit = {}
    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> onLoss()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onTransientLoss()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isDucked = true
                onDuckChanged(true)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                isDucked = false
                onDuckChanged(false)
                onGain()
            }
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

    override fun acquire(): Boolean =
        audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED

    override fun release() {
        isDucked = false
        audioManager.abandonAudioFocusRequest(focusRequest)
    }
}

/** First candidate the TTS engine accepts (not missing-data / not-supported), else null. */
internal fun selectTtsLocale(candidates: List<Locale>, probe: (Locale) -> Int): Locale? =
    candidates.firstOrNull { locale ->
        val result = probe(locale)
        result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
    }

class AndroidVoiceOutputEngine internal constructor(
    private val soundscape: SoundscapeManager,
    private val focus: SpeechFocus,
    ttsFactory: ((Int) -> Unit) -> TextToSpeech,
    private val paramsFactory: (Float) -> Bundle,
    private val onFlowStart: (Int) -> Unit = {},
    private val onFocusDenied: (String) -> Unit = {},
    private val clock: () -> Long = { SystemClock.elapsedRealtime() },
    scope: CoroutineScope? = null,
) : VoiceOutputEngine {
    constructor(
        context: Context,
        soundscape: SoundscapeManager,
        onFlowStart: (Int) -> Unit = {},
        onFocusDenied: (String) -> Unit = {},
    ) : this(
        soundscape = soundscape,
        focus = AndroidSpeechFocus(context),
        ttsFactory = { listener -> TextToSpeech(context, listener) },
        paramsFactory = { volume -> Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) } },
        onFlowStart = onFlowStart,
        onFocusDenied = onFocusDenied,
    )

    private val ownsScope = scope == null
    private val engineScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _activeSyllableIndex = MutableStateFlow(-1)
    override val activeSyllableIndex: StateFlow<Int> = _activeSyllableIndex
    private val _activeBeatIndex = MutableStateFlow(-1)
    override val activeBeatIndex: StateFlow<Int> = _activeBeatIndex
    private val _isSpeaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _isSpeaking
    private val _ttsError = MutableStateFlow<String?>(null)
    override val ttsError: StateFlow<String?> = _ttsError
    private val pending = ArrayDeque<() -> Unit>()
    private var ttsReady = false
    private var initializationFailed = false
    private var soundItOutRate = 0.58f
    private var session = 0L
    private var flowJob: Job? = null
    private var flowCompletion: CompletableDeferred<Unit>? = null
    private lateinit var tts: TextToSpeech

    /**
     * The utterance currently playing, with its payload, so a transient focus
     * loss (m29) or a duck change (m31) can resume it from the current
     * syllable/line instead of dropping it. Flow bars are not tracked here:
     * their absolute-deadline pacing cannot be paused and resumed mid-bar,
     * so a transient loss just stops the bar.
     */
    private sealed interface ActiveUtterance {
        data class Normal(val text: String) : ActiveUtterance
        data class SoundOut(val syllables: List<String>) : ActiveUtterance
        data class Cadence(val lines: List<String>) : ActiveUtterance
    }

    private var activeUtterance: ActiveUtterance? = null
    private var activeCadenceIndex = -1
    private var pausedUtterance: ActiveUtterance? = null

    init {
        focus.onLoss = { engineScope.launch { soundscape.setExternalAudioActive(true); stop() } }
        focus.onTransientLoss = { engineScope.launch { soundscape.setExternalAudioActive(true); pauseForTransientLoss() } }
        focus.onGain = { engineScope.launch { soundscape.setExternalAudioActive(false); resumeAfterGain() } }
        focus.onDuckChanged = { engineScope.launch { reapplyVolumeForDuck() } }
        tts = ttsFactory { status ->
            if (status == TextToSpeech.SUCCESS && ::tts.isInitialized) {
                val available = runCatching { tts.availableLanguages }
                    .getOrNull()
                    ?.sortedBy { it.toLanguageTag() }
                    ?.firstOrNull()
                val candidates = listOfNotNull(Locale.US, Locale.getDefault(), Locale.ENGLISH, available)
                    .distinct()
                val chosen = selectTtsLocale(candidates) { locale -> tts.setLanguage(locale) }
                ttsReady = chosen != null
                if (!ttsReady) {
                    _ttsError.value =
                        "Voice output unavailable: no usable English text-to-speech language on this device. " +
                            "Install speech data in Android Settings > Accessibility > Text-to-speech output."
                } else {
                    _ttsError.value = null
                }
            } else {
                ttsReady = false
                _ttsError.value = "Voice output unavailable: text-to-speech failed to initialize."
            }
            initializationFailed = !ttsReady
            if (ttsReady) drainPending() else clearPending()
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                engineScope.launch {
                    val id = currentId(utteranceId) ?: return@launch
                    if (id.startsWith("pause_") || id.startsWith("cpause_") || id == "end_seq") return@launch
                    _isSpeaking.value = true
                    if (id.startsWith("syl_")) {
                        _activeSyllableIndex.value = id.removePrefix("syl_").toIntOrNull() ?: -1
                        soundscape.playSyllableTick()
                    }
                    if (id.startsWith("cadence_")) {
                        activeCadenceIndex = id.removePrefix("cadence_").toIntOrNull() ?: -1
                    }
                    if (id.startsWith("flow_")) {
                        _activeBeatIndex.value = id.removePrefix("flow_").toIntOrNull() ?: -1
                    }
                }
            }

            override fun onDone(utteranceId: String?) {
                engineScope.launch {
                    val id = currentId(utteranceId) ?: return@launch
                    if (id.startsWith("flow_")) flowCompletion?.complete(Unit)
                    if (id == "end_seq" || id == "normal") finish()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                engineScope.launch {
                    if (currentId(utteranceId) != null) stop()
                }
            }
        })
    }

    /** Session IDs reject late binder callbacks after stop or replacement playback. */
    private fun currentId(id: String?): String? =
        id?.takeIf { it.substringBefore(':').toLongOrNull() == session }?.substringAfter(':')

    private fun id(value: String) = "$session:$value"

    /** Only the latest request survives initialization; pause clears it before it can speak. */
    @Synchronized
    private fun enqueue(action: () -> Unit) {
        stop()
        if (ttsReady) action() else if (!initializationFailed) pending.addLast(action)
    }

    @Synchronized
    private fun drainPending() {
        while (pending.isNotEmpty()) pending.removeFirst().invoke()
    }

    @Synchronized
    private fun clearPending() = pending.clear()

    private fun requestFocus(): Boolean {
        val granted = focus.acquire()
        // We hold focus again: another app is no longer the focus owner,
        // so SFX may play (also clears a loss latched before a re-acquire).
        if (granted) soundscape.setExternalAudioActive(false)
        if (BuildConfig.DEBUG) Log.d("LexiForgeFlow", "speech audio focus granted=$granted")
        if (!granted) {
            _ttsError.value = "Audio is being used by another app right now; speech was skipped."
        } else if (ttsReady) {
            _ttsError.value = null
        }
        return granted
    }

    private fun speechParams(): Bundle = paramsFactory(if (focus.isDucked) 0.25f else 1.0f)

    /**
     * Transient focus loss (m29): remember what was playing and where, then
     * stop playback without clearing the snapshot. The matching gain resumes
     * it; any explicit stop() or new speak request discards the snapshot.
     */
    private fun pauseForTransientLoss() {
        if (!_isSpeaking.value) return
        val current = activeUtterance
        if (current != null) {
            val resumeFrom = when (current) {
                is ActiveUtterance.Normal -> current
                is ActiveUtterance.SoundOut ->
                    ActiveUtterance.SoundOut(current.syllables.drop(_activeSyllableIndex.value.coerceAtLeast(0)))
                is ActiveUtterance.Cadence ->
                    ActiveUtterance.Cadence(current.lines.drop(activeCadenceIndex.coerceAtLeast(0)))
            }
            pausedUtterance = resumeFrom
        }
        // Untracked utterances (flow bars) have nothing to resume, but the
        // transient loss still stops them, as before.
        stopPlayback()
    }

    private fun resumeAfterGain() {
        val paused = pausedUtterance ?: return
        pausedUtterance = null
        when (paused) {
            is ActiveUtterance.Normal -> speakNormal(paused.text)
            is ActiveUtterance.SoundOut -> soundItOut(paused.syllables)
            is ActiveUtterance.Cadence -> speakCadence(paused.lines.joinToString("\n"))
        }
    }

    /**
     * Duck change (m31): the volume in speechParams() is fixed at speak time,
     * and TTS has no mid-utterance volume control, so re-speak the remainder
     * from the current syllable/line at the new volume. A plain reply has no
     * mid-utterance position (no onRangeStart), so it keeps playing at its
     * original volume and the next utterance picks up the ducked volume.
     */
    private fun reapplyVolumeForDuck() {
        if (!_isSpeaking.value) return
        when (val current = activeUtterance) {
            is ActiveUtterance.SoundOut -> {
                val remaining = current.syllables.drop(_activeSyllableIndex.value.coerceAtLeast(0))
                if (remaining.isNotEmpty()) soundItOut(remaining)
            }
            is ActiveUtterance.Cadence -> {
                val remaining = current.lines.drop(activeCadenceIndex.coerceAtLeast(0))
                if (remaining.isNotEmpty()) speakCadence(remaining.joinToString("\n"))
            }
            is ActiveUtterance.Normal, null -> Unit
        }
    }

    override fun speakNormal(text: String) = enqueue {
        if (text.isBlank()) return@enqueue
        if (!requestFocus()) {
            _isSpeaking.value = false
            onFocusDenied("Couldn't play audio — another app is using audio. Reply shown as text.")
            return@enqueue
        }
        _isSpeaking.value = true
        activeUtterance = ActiveUtterance.Normal(text)
        tts.setSpeechRate(1.0f)
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, speechParams(), id("normal")) == TextToSpeech.ERROR) finish()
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
                onFocusDenied("Couldn't play audio — another app is using audio. Reply shown as text.")
                return@enqueue
            }
            _isSpeaking.value = true
            activeUtterance = ActiveUtterance.SoundOut(syllables)
            tts.setSpeechRate(soundItOutRate)
            val params = speechParams()
            var started = false
            syllables.forEachIndexed { index, syllable ->
                val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                if (tts.speak(syllable, mode, params, id("syl_$index")) != TextToSpeech.ERROR) {
                    started = true
                }
                tts.playSilentUtterance(pauseAfterSyllable(syllable), TextToSpeech.QUEUE_ADD, id("pause_$index"))
            }
            if (!started) {
                finish()
                return@enqueue
            }
            if (tts.playSilentUtterance(50L, TextToSpeech.QUEUE_ADD, id("end_seq")) == TextToSpeech.ERROR) stop()
        }
    }

    /**
     * Gap after a syllable, scaled to its spoken length (m35): the old fixed
     * 180 ms made a long syllable ("mel-") pace exactly like a short one
     * ("y"). ~45 ms per letter over a 120 ms floor, capped so a very long
     * syllable cannot stall the sequence. Whether the on-device engine
     * honours playSilentUtterance at all still needs a device check.
     */
    internal fun pauseAfterSyllable(syllable: String): Long =
        (120L + 45L * syllable.trim().length).coerceIn(160L, 420L)

    override fun speakCadence(lines: String) = enqueue {
        val nonBlank = lines.lines().filter { it.isNotBlank() }
        if (nonBlank.isEmpty()) return@enqueue
        if (!requestFocus()) {
            _isSpeaking.value = false
            onFocusDenied("Couldn't play audio — another app is using audio. Reply shown as text.")
            return@enqueue
        }
        _isSpeaking.value = true
        activeUtterance = ActiveUtterance.Cadence(nonBlank)
        tts.setSpeechRate(0.92f)
        val params = speechParams()
        var started = false
        nonBlank.forEachIndexed { index, line ->
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (tts.speak(line, mode, params, id("cadence_$index")) != TextToSpeech.ERROR) {
                started = true
            }
            tts.playSilentUtterance(240L, TextToSpeech.QUEUE_ADD, id("cpause_$index"))
        }
        if (!started) {
            finish()
            return@enqueue
        }
        if (tts.playSilentUtterance(50L, TextToSpeech.QUEUE_ADD, id("end_seq")) == TextToSpeech.ERROR) stop()
    }

    /**
     * One four-beat bar, paced to monotonic deadlines. Wait for each utterance before changing
     * rate: Android TTS has a global rate, not a per-queued-utterance rate. Long speech can slip
     * past a deadline; preserve words rather than truncate them or accumulate queued bars.
     */
    override fun speakFlowBar(chunks: List<Pair<String, Float>>, bpm: Int) {
        require(chunks.size == 4) { "A flow bar has exactly four beats" }
        require(chunks.all { it.second.isFinite() }) { "Speech rates must be finite" }
        enqueue {
            if (chunks.all { it.first.isBlank() }) return@enqueue
            if (!requestFocus()) {
                onFocusDenied("Couldn't play the flow bar — another app is using audio.")
                return@enqueue
            }
            _isSpeaking.value = true
            val tempo = bpm.coerceIn(60, 180)
            val token = session
            // Capture the anchor after onFlowStart (m38): the metronome
            // restarts inside the callback, so anchoring before it left
            // the two clocks a few ms apart.
            onFlowStart(tempo)
            val anchor = clock()
            flowJob = engineScope.launch {
                try {
                    val period = 60_000.0 / tempo
                    chunks.forEachIndexed { index, (text, rate) ->
                        val remaining = anchor + (index * period).roundToLong() - clock()
                        if (remaining > 0) delay(remaining)
                        _activeBeatIndex.value = index
                        if (text.isNotBlank()) {
                            val completion = CompletableDeferred<Unit>()
                            flowCompletion = completion
                            tts.setSpeechRate(rate.coerceIn(0.70f, 2.20f))
                            if (tts.speak(text, TextToSpeech.QUEUE_ADD, speechParams(), id("flow_$index")) == TextToSpeech.ERROR) {
                                return@launch
                            }
                            completion.await()
                            flowCompletion = null
                        }
                    }
                    val remaining = anchor + (4 * period).roundToLong() - clock()
                    if (remaining > 0) delay(remaining)
                } finally {
                    if (session == token) finish()
                }
            }
        }
    }

    override fun setSoundItOutRate(rate: Float) {
        soundItOutRate = rate.coerceIn(0.45f, 0.80f)
    }

    private fun finish() {
        flowCompletion = null
        activeUtterance = null
        activeCadenceIndex = -1
        _isSpeaking.value = false
        _activeSyllableIndex.value = -1
        _activeBeatIndex.value = -1
        focus.release()
        if (BuildConfig.DEBUG) Log.d("LexiForgeFlow", "speech audio focus released beat=-1")
    }

    @Synchronized
    override fun stop() {
        // An explicit stop cancels any pending transient-loss resume.
        pausedUtterance = null
        stopPlayback()
    }

    /** Stops playback without discarding a paused utterance (transient loss). */
    @Synchronized
    private fun stopPlayback() {
        session++
        clearPending()
        flowJob?.cancel()
        flowJob = null
        if (::tts.isInitialized) tts.stop()
        finish()
    }

    override fun release() {
        stop()
        ttsReady = false
        initializationFailed = true
        if (::tts.isInitialized) tts.shutdown()
        if (ownsScope) engineScope.cancel()
    }
}
