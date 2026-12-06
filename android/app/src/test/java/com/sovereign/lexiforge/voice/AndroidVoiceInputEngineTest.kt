// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
