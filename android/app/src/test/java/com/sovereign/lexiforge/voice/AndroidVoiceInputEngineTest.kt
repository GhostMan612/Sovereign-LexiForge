// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.voice
import org.junit.runner.RunWith

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class AndroidVoiceInputEngineTest {

    @Test fun `mapSpeechError produces human-readable copy without raw STT error code`() {
        assertEquals(
            "Speech service disconnected — tap Speak to retry",
            AndroidVoiceInputEngine.mapSpeechError(SpeechRecognizer.ERROR_SERVER_DISCONNECTED),
        )
        assertEquals(
            "Didn't catch that — try speaking again",
            AndroidVoiceInputEngine.mapSpeechError(SpeechRecognizer.ERROR_NO_MATCH),
        )
        assertEquals(
            "Microphone permission required",
            AndroidVoiceInputEngine.mapSpeechError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS),
        )
        val allCodes = listOf(
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_AUDIO,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS,
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            99,
        )
        allCodes.forEach { code ->
            val msg = AndroidVoiceInputEngine.mapSpeechError(code)
            assertTrue("Message for code $code must be non-blank", msg.isNotBlank())
            assertFalse("Message for code $code must not expose raw STT error code", msg.startsWith("STT error code:"))
        }
    }

    @Test fun `error 11 on prefer-offline first attempt tears down and retries once without offline flag`() {
        val context = mockk<Context>(relaxed = true)
        val preferOfflineFlags = mutableListOf<Boolean>()
        val listeners = mutableListOf<RecognitionListener>()
        val recognizers = mutableListOf<SpeechRecognizer>()

        val engine = AndroidVoiceInputEngine(
            context = context,
            isRecognitionAvailable = { true },
            recognizerFactory = {
                val sr = mockk<SpeechRecognizer>(relaxed = true)
                val listenerSlot = slot<RecognitionListener>()
                every { sr.setRecognitionListener(capture(listenerSlot)) } answers {
                    listeners += listenerSlot.captured
                }
                recognizers += sr
                sr
            },
            intentFactory = { preferOffline ->
                preferOfflineFlags += preferOffline
                mockk<Intent>(relaxed = true)
            },
        )

        var finalTranscript: String? = null
        val errors = mutableListOf<String>()

        engine.startListening(
            onFinalResult = { finalTranscript = it },
            onError = { errors += it },
        )

        assertEquals(listOf(true), preferOfflineFlags)
        assertEquals(1, recognizers.size)

        // First attempt hits ERROR_SERVER_DISCONNECTED (11) -> single automatic retry without EXTRA_PREFER_OFFLINE.
        listeners[0].onError(SpeechRecognizer.ERROR_SERVER_DISCONNECTED)

        assertEquals(listOf(true, false), preferOfflineFlags)
        assertEquals(2, recognizers.size)
        assertTrue("First attempt error 11 should be retried silently before surfacing", errors.isEmpty())
        assertTrue("Retry must surface a transient reconnecting state", engine.isReconnecting.value)
        verify(exactly = 1) { recognizers[0].destroy() }

        // Retry succeeds with a real transcript.
        val bundle = mockk<Bundle>()
        every { bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) } returns arrayListOf("melancholy")
        listeners[1].onReadyForSpeech(null)
        assertTrue(engine.isListening.value)
        listeners[1].onResults(bundle)

        assertEquals("melancholy", finalTranscript)
        assertFalse(engine.isListening.value)
        assertFalse("Reconnecting state must clear once the retry resolves", engine.isReconnecting.value)
        assertTrue(errors.isEmpty())
    }

    @Test fun `second error 11 stops retrying and surfaces friendly error once`() {
        val context = mockk<Context>(relaxed = true)
        val preferOfflineFlags = mutableListOf<Boolean>()
        val listeners = mutableListOf<RecognitionListener>()
        val recognizers = mutableListOf<SpeechRecognizer>()

        val engine = AndroidVoiceInputEngine(
            context = context,
            isRecognitionAvailable = { true },
            recognizerFactory = {
                val sr = mockk<SpeechRecognizer>(relaxed = true)
                val listenerSlot = slot<RecognitionListener>()
                every { sr.setRecognitionListener(capture(listenerSlot)) } answers {
                    listeners += listenerSlot.captured
                }
                recognizers += sr
                sr
            },
            intentFactory = { preferOffline ->
                preferOfflineFlags += preferOffline
                mockk<Intent>(relaxed = true)
            },
        )

        var finalTranscript: String? = null
        val errors = mutableListOf<String>()

        engine.startListening(
            onFinalResult = { finalTranscript = it },
            onError = { errors += it },
        )

        // Attempt 1 fails with 11 -> triggers single retry.
        listeners[0].onError(SpeechRecognizer.ERROR_SERVER_DISCONNECTED)
        assertEquals(2, recognizers.size)
        assertTrue(errors.isEmpty())

        // Attempt 2 ALSO fails with 11 -> must NOT retry a third time.
        listeners[1].onError(SpeechRecognizer.ERROR_SERVER_DISCONNECTED)

        assertEquals(listOf(true, false), preferOfflineFlags)
        assertEquals(2, recognizers.size)
        assertNull(finalTranscript)
        assertFalse(engine.isListening.value)
        assertEquals(listOf("Speech service disconnected — tap Speak to retry"), errors)
        verify(exactly = 1) { recognizers[1].destroy() }
    }

    @Test fun `startListening throwing routes to onError instead of propagating`() {
        val context = mockk<Context>(relaxed = true)
        val engine = AndroidVoiceInputEngine(
            context = context,
            isRecognitionAvailable = { true },
            recognizerFactory = {
                val sr = mockk<SpeechRecognizer>(relaxed = true)
                every { sr.startListening(any()) } throws RuntimeException("recognizer busy")
                sr
            },
            intentFactory = { mockk<Intent>(relaxed = true) },
        )

        val errors = mutableListOf<String>()
        engine.startListening(onFinalResult = {}, onError = { errors += it })

        assertFalse(engine.isListening.value)
        assertEquals(1, errors.size)
        assertTrue(errors.single().contains("failed to start", ignoreCase = true))
    }

    @Test fun `unavailable speech recognition reports friendly error without creating recognizer`() {
        val context = mockk<Context>(relaxed = true)
        var created = 0
        val engine = AndroidVoiceInputEngine(
            context = context,
            isRecognitionAvailable = { false },
            recognizerFactory = {
                created++
                mockk(relaxed = true)
            },
            intentFactory = { mockk(relaxed = true) },
        )

        val errors = mutableListOf<String>()
        engine.startListening(onFinalResult = {}, onError = { errors += it })

        assertEquals(0, created)
        assertFalse(engine.isListening.value)
        assertEquals(1, errors.size)
        assertTrue(errors.single().contains("not available", ignoreCase = true))
    }

    // Q2 (G1-2, m42): the RMS signal the orb glow reads.

    @Test fun `normalizeRmsLevel maps 0 to 10 dB onto 0 to 1 and clamps outside`() {
        assertEquals(0f, AndroidVoiceInputEngine.normalizeRmsLevel(0f), 0f)
        assertEquals(0.5f, AndroidVoiceInputEngine.normalizeRmsLevel(5f), 0f)
        assertEquals(1f, AndroidVoiceInputEngine.normalizeRmsLevel(10f), 0f)
        assertEquals(1f, AndroidVoiceInputEngine.normalizeRmsLevel(20f), 0f)
        assertEquals(0f, AndroidVoiceInputEngine.normalizeRmsLevel(-3f), 0f)
    }

    @Test fun `onRmsChanged feeds audioLevel and terminal callbacks reset it to zero`() {
        val context = mockk<Context>(relaxed = true)
        val listeners = mutableListOf<RecognitionListener>()
        val engine = AndroidVoiceInputEngine(
            context = context,
            isRecognitionAvailable = { true },
            recognizerFactory = {
                val sr = mockk<SpeechRecognizer>(relaxed = true)
                val listenerSlot = slot<RecognitionListener>()
                every { sr.setRecognitionListener(capture(listenerSlot)) } answers {
                    listeners += listenerSlot.captured
                }
                sr
            },
            intentFactory = { mockk<Intent>(relaxed = true) },
        )

        assertEquals(0f, engine.audioLevel.value, 0f)
        engine.startListening(onFinalResult = {}, onError = {})
        listeners[0].onReadyForSpeech(null)
        assertTrue(engine.isListening.value)

        listeners[0].onRmsChanged(5f)
        assertEquals(0.5f, engine.audioLevel.value, 0f)
        listeners[0].onRmsChanged(20f)
        assertEquals(1f, engine.audioLevel.value, 0f)

        listeners[0].onEndOfSpeech()
        assertEquals(0f, engine.audioLevel.value, 0f)
        assertFalse(engine.isListening.value)

        // A fresh listen re-arms the level; stopListening clears it.
        engine.startListening(onFinalResult = {}, onError = {})
        listeners[1].onRmsChanged(8f)
        assertEquals(0.8f, engine.audioLevel.value, 0.001f)
        engine.stopListening()
        assertEquals(0f, engine.audioLevel.value, 0f)
    }

    @Test fun `onRmsChanged from a stale session is ignored`() {
        val context = mockk<Context>(relaxed = true)
        val listeners = mutableListOf<RecognitionListener>()
        val engine = AndroidVoiceInputEngine(
            context = context,
            isRecognitionAvailable = { true },
            recognizerFactory = {
                val sr = mockk<SpeechRecognizer>(relaxed = true)
                val listenerSlot = slot<RecognitionListener>()
                every { sr.setRecognitionListener(capture(listenerSlot)) } answers {
                    listeners += listenerSlot.captured
                }
                sr
            },
            intentFactory = { mockk<Intent>(relaxed = true) },
        )

        engine.startListening(onFinalResult = {}, onError = {})
        // Starting a second session retires the first listener's token.
        engine.startListening(onFinalResult = {}, onError = {})
        listeners[0].onRmsChanged(9f)
        assertEquals(0f, engine.audioLevel.value, 0f)
        listeners[1].onRmsChanged(9f)
        assertEquals(0.9f, engine.audioLevel.value, 0.001f)
    }

    // S4: partial results feed partialTranscript live without ending the
    // session; the final onResults replaces it with the full text and
    // delivers the final callback exactly once.
    @Test fun `onPartialResults feeds partialTranscript and onResults delivers the final text`() {
        val context = mockk<Context>(relaxed = true)
        val listeners = mutableListOf<RecognitionListener>()
        val engine = AndroidVoiceInputEngine(
            context = context,
            isRecognitionAvailable = { true },
            recognizerFactory = {
                val sr = mockk<SpeechRecognizer>(relaxed = true)
                val listenerSlot = slot<RecognitionListener>()
                every { sr.setRecognitionListener(capture(listenerSlot)) } answers {
                    listeners += listenerSlot.captured
                }
                sr
            },
            intentFactory = { mockk<Intent>(relaxed = true) },
        )
        val finals = mutableListOf<String>()
        val errors = mutableListOf<String>()
        engine.startListening(onFinalResult = { finals += it }, onError = { errors += it })
        // The real recognizer flips isListening in onReadyForSpeech;
        // startListening alone does not. Drive it, as the device does.
        listeners[0].onReadyForSpeech(null)
        assertTrue(engine.isListening.value)
        val partial = mockk<Bundle>()
        every { partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) } returns arrayListOf("cor")
        listeners[0].onPartialResults(partial)
        assertEquals("cor", engine.partialTranscript.value)
        assertTrue(engine.isListening.value)
        assertTrue(finals.isEmpty())
        val bundle = mockk<Bundle>()
        every { bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) } returns arrayListOf("cordial")
        listeners[0].onResults(bundle)
        assertEquals("cordial", engine.partialTranscript.value)
        assertEquals(listOf("cordial"), finals)
        assertFalse(engine.isListening.value)
        assertTrue(errors.isEmpty())
    }

    // S4: a non-retryable error (ERROR_NO_MATCH) surfaces the friendly
    // message once, stops listening, and does NOT retry — the retry path
    // is only for the prefer-offline codes (11, language not
    // supported/unavailable). The single recognizer proves no retry ran.
    @Test fun `onError with a non-retryable code surfaces the message once without retrying`() {
        val context = mockk<Context>(relaxed = true)
        val listeners = mutableListOf<RecognitionListener>()
        val recognizers = mutableListOf<SpeechRecognizer>()
        val engine = AndroidVoiceInputEngine(
            context = context,
            isRecognitionAvailable = { true },
            recognizerFactory = {
                val sr = mockk<SpeechRecognizer>(relaxed = true)
                val listenerSlot = slot<RecognitionListener>()
                every { sr.setRecognitionListener(capture(listenerSlot)) } answers {
                    listeners += listenerSlot.captured
                }
                recognizers += sr
                sr
            },
            intentFactory = { mockk<Intent>(relaxed = true) },
        )
        val finals = mutableListOf<String>()
        val errors = mutableListOf<String>()
        engine.startListening(onFinalResult = { finals += it }, onError = { errors += it })
        listeners[0].onError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals(listOf("Didn't catch that — try speaking again"), errors)
        assertTrue(finals.isEmpty())
        assertFalse(engine.isListening.value)
        assertFalse(engine.isReconnecting.value)
        assertEquals(0f, engine.audioLevel.value, 0f)
        assertEquals(1, recognizers.size)
    }

    // S4: an empty results bundle is a heard-nothing, not a crash and not
    // a final result — listening ends, the transcript stays empty.
    @Test fun `onResults with an empty bundle delivers no final result`() {
        val context = mockk<Context>(relaxed = true)
        val listeners = mutableListOf<RecognitionListener>()
        val engine = AndroidVoiceInputEngine(
            context = context,
            isRecognitionAvailable = { true },
            recognizerFactory = {
                val sr = mockk<SpeechRecognizer>(relaxed = true)
                val listenerSlot = slot<RecognitionListener>()
                every { sr.setRecognitionListener(capture(listenerSlot)) } answers {
                    listeners += listenerSlot.captured
                }
                sr
            },
            intentFactory = { mockk<Intent>(relaxed = true) },
        )
        val finals = mutableListOf<String>()
        val errors = mutableListOf<String>()
        engine.startListening(onFinalResult = { finals += it }, onError = { errors += it })
        val bundle = mockk<Bundle>()
        every { bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) } returns arrayListOf()
        listeners[0].onResults(bundle)
        assertTrue(finals.isEmpty())
        assertEquals("", engine.partialTranscript.value)
        assertFalse(engine.isListening.value)
        assertTrue(errors.isEmpty())
    }

    // S4: stopListening with no session in flight is a no-op, not a crash.
    @Test fun `stopListening when idle is a no-op`() {
        val engine = AndroidVoiceInputEngine(
            context = mockk<Context>(relaxed = true),
            isRecognitionAvailable = { true },
            recognizerFactory = { mockk<SpeechRecognizer>(relaxed = true) },
            intentFactory = { mockk<Intent>(relaxed = true) },
        )
        engine.stopListening()
        assertFalse(engine.isListening.value)
        assertEquals(0f, engine.audioLevel.value, 0f)
        engine.release()
        assertFalse(engine.isListening.value)
    }

    // AU-M7: headphones unplugged mid-turn stops the mic instead of
    // continuing on the speaker.
    @Test fun `becoming noisy stops listening and unregisters the route monitor`() {
        val context = mockk<Context>(relaxed = true)
        val monitor = mockk<AudioRouteMonitor>(relaxed = true)
        var noisyCallback: (() -> Unit)? = null
        val listeners = mutableListOf<RecognitionListener>()
        val engine = AndroidVoiceInputEngine(
            context = context,
            isRecognitionAvailable = { true },
            recognizerFactory = {
                val sr = mockk<SpeechRecognizer>(relaxed = true)
                val listenerSlot = slot<RecognitionListener>()
                every { sr.setRecognitionListener(capture(listenerSlot)) } answers {
                    listeners += listenerSlot.captured
                }
                sr
            },
            intentFactory = { mockk<Intent>(relaxed = true) },
            routeMonitorFactory = { cb -> noisyCallback = cb; monitor },
        )
        engine.startListening({}, {})
        assertNotNull(noisyCallback)
        verify { monitor.register() }
        listeners.single().onReadyForSpeech(null)
        assertTrue(engine.isListening.value)
        noisyCallback?.invoke()
        assertFalse(engine.isListening.value)
        verify { monitor.unregister() }
    }

    // AU-M7: the monitor itself — noisy broadcast fires, other broadcasts
    // do not, and device add/remove reports the current output set.
    @Test fun `route monitor reports becoming noisy and device changes`() {
        val context = mockk<Context>(relaxed = true)
        val audioManager = mockk<AudioManager>(relaxed = true)
        every { context.getSystemService(Context.AUDIO_SERVICE) } returns audioManager
        val receiverSlot = slot<BroadcastReceiver>()
        every { context.registerReceiver(capture(receiverSlot), any()) } returns null
        val callbackSlot = slot<AudioDeviceCallback>()
        every { audioManager.registerAudioDeviceCallback(capture(callbackSlot), null) } just Runs
        var noisy = false
        val changed = mutableListOf<List<AudioDeviceInfo>>()
        val monitor = AudioRouteMonitor(
            context,
            onBecomingNoisy = { noisy = true },
            onDeviceChanged = { changed += it },
        )
        monitor.register()
        verify { context.registerReceiver(any(), any()) }
        verify { audioManager.registerAudioDeviceCallback(any(), null) }
        val other = mockk<Intent>()
        every { other.action } returns Intent.ACTION_HEADSET_PLUG
        receiverSlot.captured.onReceive(context, other)
        assertFalse(noisy)
        val noisyIntent = mockk<Intent>()
        every { noisyIntent.action } returns AudioManager.ACTION_AUDIO_BECOMING_NOISY
        receiverSlot.captured.onReceive(context, noisyIntent)
        assertTrue(noisy)
        callbackSlot.captured.onAudioDevicesAdded(emptyArray())
        callbackSlot.captured.onAudioDevicesRemoved(emptyArray())
        assertEquals(listOf(emptyList<AudioDeviceInfo>(), emptyList()), changed)
        monitor.unregister()
        verify { context.unregisterReceiver(receiverSlot.captured) }
        verify { audioManager.unregisterAudioDeviceCallback(callbackSlot.captured) }
    }
}
