// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.voice
import org.junit.runner.RunWith

import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import io.mockk.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class AndroidVoiceOutputEngineTest {
    private val tts = mockk<TextToSpeech>(relaxed = true)
    private val focus = mockk<SpeechFocus>(relaxed = true)
    private val progress = slot<UtteranceProgressListener>()
    private val focusLoss = slot<() -> Unit>()
    private val transientLoss = slot<() -> Unit>()
    private val focusGain = slot<() -> Unit>()
    private val duckChanged = slot<(Boolean) -> Unit>()
    private lateinit var initialize: (Int) -> Unit
    private val spoken = mutableListOf<Triple<Long, String, String>>()
    private var starts = 0

    @Before fun setup() {
        mockkStatic(Log::class)
        every { Log.d(any(), any()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { focus.acquire() } returns true
        every { focus.onLoss = capture(focusLoss) } just Runs
        every { focus.onTransientLoss = capture(transientLoss) } just Runs
        every { focus.onGain = capture(focusGain) } just Runs
        every { focus.onDuckChanged = capture(duckChanged) } just Runs
        every { tts.setLanguage(any()) } returns TextToSpeech.LANG_AVAILABLE
        every { tts.setOnUtteranceProgressListener(capture(progress)) } returns TextToSpeech.SUCCESS
    }

    @After fun cleanup() = unmockkStatic(Log::class)

    private fun TestScope.engine(
        ready: Boolean = true,
        onFocusDenied: (String) -> Unit = {},
    ): AndroidVoiceOutputEngine {
        every { tts.speak(any<String>(), any(), any(), any()) } answers {
            spoken += Triple(testScheduler.currentTime, firstArg(), arg(3))
            TextToSpeech.SUCCESS
        }
        val engine = AndroidVoiceOutputEngine(
            soundscape = mockk(relaxed = true),
            focus = focus,
            ttsFactory = { initialize = it; tts },
            paramsFactory = { mockk<Bundle>(relaxed = true) },
            onFlowStart = { starts++ },
            onFocusDenied = onFocusDenied,
            clock = { testScheduler.currentTime },
            scope = backgroundScope,
        )
        if (ready) initialize(TextToSpeech.SUCCESS)
        return engine
    }

    @Test fun `flow applies each rate at its deadline skips rest speech and releases focus`() = runTest {
        val engine = engine()
        engine.speakFlowBar(listOf("one" to 0.85f, "" to 0.7f, "three" to 1.45f, "four" to 1.9f), 60)
        runCurrent()
        assertTrue(engine.isSpeaking.value)
        assertEquals(1, starts)
        progress.captured.onStart(spoken.last().third)
        progress.captured.onDone(spoken.last().third)
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, engine.activeBeatIndex.value)
        assertEquals(1, spoken.size)
        advanceTimeBy(1_000)
        runCurrent()
        progress.captured.onDone(spoken.last().third)
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        progress.captured.onDone(spoken.last().third)
        runCurrent()
        assertEquals(listOf(0L, 2_000L, 3_000L), spoken.map { it.first })
        verifyOrder { tts.setSpeechRate(0.85f); tts.setSpeechRate(1.45f); tts.setSpeechRate(1.9f) }
        advanceTimeBy(1_000)
        runCurrent()
        assertFalse(engine.isSpeaking.value)
        assertEquals(-1, engine.activeBeatIndex.value)
        verify { focus.acquire(); focus.release() }
    }

    @Test fun `flowBarDelayMs waits until the absolute deadline and never goes negative`() {
        assertEquals(500L, flowBarDelayMs(anchorMs = 1_000, index = 2, periodMs = 500.0, nowMs = 1_500))
        assertEquals(0L, flowBarDelayMs(anchorMs = 1_000, index = 2, periodMs = 500.0, nowMs = 2_500))
        assertEquals(0L, flowBarDelayMs(anchorMs = 1_000, index = 0, periodMs = 500.0, nowMs = 1_000))
    }

    @Test fun `flowBarOverrunMs is zero on time and counts the stretch past the bar end`() {
        assertEquals(0L, flowBarOverrunMs(anchorMs = 1_000, periodMs = 500.0, endMs = 3_000))
        assertEquals(400L, flowBarOverrunMs(anchorMs = 1_000, periodMs = 500.0, endMs = 3_400))
        assertEquals(0L, flowBarOverrunMs(anchorMs = 1_000, periodMs = 500.0, endMs = 2_500))
    }

    @Test fun `on-time flow bar records zero overrun`() = runTest {
        val engine = engine()
        engine.speakFlowBar(List(4) { "word" to 1f }, 60)
        runCurrent()
        repeat(4) {
            progress.captured.onDone(spoken.last().third)
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()
        }
        assertFalse(engine.isSpeaking.value)
        assertEquals(0L, engine.lastFlowBarOverrunMs.value)
    }

    @Test fun `late final chunk records the bar overrun instead of hiding it`() = runTest {
        val engine = engine()
        engine.speakFlowBar(List(4) { "word" to 1f }, 60)
        runCurrent()
        // Chunks 0-2 complete on their deadlines (0/1000/2000 ms).
        repeat(3) {
            progress.captured.onDone(spoken.last().third)
            runCurrent()
            advanceTimeBy(1_000)
            runCurrent()
        }
        // Chunk 3 speaks at 3000; hold its completion 500 ms past the
        // 4000 ms bar end, then complete it.
        advanceTimeBy(1_500)
        runCurrent()
        progress.captured.onDone(spoken.last().third)
        runCurrent()
        assertFalse(engine.isSpeaking.value)
        assertEquals(500L, engine.lastFlowBarOverrunMs.value)
    }

    @Test fun `stop cancels pending beats and ignores stale speech callbacks`() = runTest {
        val engine = engine()
        val bar = List(4) { "word" to 1f }
        engine.speakFlowBar(bar, 92)
        runCurrent()
        val staleId = spoken.last().third
        engine.stop()
        progress.captured.onStart(staleId)
        progress.captured.onDone(staleId)
        runCurrent()
        advanceTimeBy(10_000)
        assertEquals(1, spoken.size)
        assertFalse(engine.isSpeaking.value)
        assertEquals(-1, engine.activeBeatIndex.value)
        verify { tts.stop(); focus.release() }
    }

    @Test fun `pause before initialization never replays a pending bar`() = runTest {
        val engine = engine(ready = false)
        engine.speakFlowBar(List(4) { "word" to 1f }, 92)
        engine.stop()
        initialize(TextToSpeech.SUCCESS)
        runCurrent()
        assertTrue(spoken.isEmpty())
        verify(exactly = 0) { focus.acquire() }
    }

    @Test fun `denied focus does not start flow and overrun retains words without premature rate change`() = runTest {
        val engine = engine()
        every { focus.acquire() } returns false
        engine.speakFlowBar(List(4) { "word" to 1f }, 60)
        runCurrent()
        assertTrue(spoken.isEmpty())
        assertFalse(engine.isSpeaking.value)
        every { focus.acquire() } returns true
        engine.speakFlowBar(List(4) { "word" to (0.8f + it * 0.2f) }, 60)
        runCurrent()
        advanceTimeBy(1_500)
        runCurrent()
        assertEquals(1, spoken.size)
        verify(exactly = 0) { tts.setSpeechRate(1f) }
        progress.captured.onDone(spoken.last().third)
        runCurrent()
        assertEquals(1_500L, spoken.last().first)
        assertEquals(2, spoken.size)
        engine.stop()
    }

    @Test fun `speech error releases focus and does not speak remaining beats`() = runTest {
        val engine = engine()
        engine.speakFlowBar(List(4) { "word" to 1f }, 92)
        runCurrent()
        progress.captured.onError(spoken.last().third)
        runCurrent()
        advanceTimeBy(5_000)
        assertEquals(1, spoken.size)
        assertFalse(engine.isSpeaking.value)
        assertEquals(-1, engine.activeBeatIndex.value)
        verify { focus.release() }
    }

    @Test fun `replacing a bar ignores old completion and cannot release the new focus`() = runTest {
        val engine = engine()
        engine.speakFlowBar(List(4) { "old" to 1f }, 92)
        runCurrent()
        val staleId = spoken.last().third
        engine.speakFlowBar(List(4) { "new" to 1.2f }, 92)
        clearMocks(focus, answers = false, recordedCalls = true)
        progress.captured.onDone(staleId)
        runCurrent()
        assertTrue(engine.isSpeaking.value)
        assertEquals("new", spoken.last().second)
        assertEquals(2, spoken.size)
        verify(exactly = 0) { focus.release() }
        engine.stop()
    }

    @Test fun `normal speech still uses default rate and releases on completion`() = runTest {
        val engine = engine()
        engine.speakNormal("vigilant")
        progress.captured.onStart(spoken.last().third)
        progress.captured.onDone(spoken.last().third)
        runCurrent()
        assertFalse(engine.isSpeaking.value)
        assertEquals(-1, engine.activeBeatIndex.value)
        verify { tts.setSpeechRate(1f); focus.release() }
    }

    @Test fun `audio focus loss cancels the bar and releases speech focus`() = runTest {
        val engine = engine()
        engine.speakFlowBar(List(4) { "word" to 1f }, 92)
        runCurrent()
        focusLoss.captured()
        runCurrent()
        advanceTimeBy(5_000)
        assertEquals(1, spoken.size)
        assertFalse(engine.isSpeaking.value)
        assertEquals(-1, engine.activeBeatIndex.value)
        verify { tts.stop(); focus.release() }
    }

    @Test fun `soundItOut with an empty list logs a warning and speaks nothing`() = runTest {
        val engine = engine()
        engine.soundItOut(emptyList())
        runCurrent()
        verify { Log.w("LexiForgeVoice", "soundItOut called with an empty syllable list; nothing to speak") }
        verify(exactly = 0) { tts.speak(any<String>(), any(), any(), any()) }
        verify(exactly = 0) { focus.acquire() }
        assertFalse(engine.isSpeaking.value)
        assertEquals(-1, engine.activeSyllableIndex.value)
    }

    @Test fun `soundItOut speaks each syllable at the slow rate with pauses and highlights`() = runTest {
        val engine = engine()
        engine.soundItOut(listOf("mel", "an", "cho", "ly"))
        runCurrent()
        assertTrue(engine.isSpeaking.value)
        verify { tts.setSpeechRate(0.58f) }
        assertEquals(listOf("mel", "an", "cho", "ly"), spoken.map { it.second })
        assertEquals(listOf("syl_0", "syl_1", "syl_2", "syl_3"), spoken.map { it.third.substringAfter(':') })
        // m35: gaps scale with syllable length — (120 + 45×len), clamped to [160, 420]:
        // "mel"→255, "an"→210, "cho"→255, "ly"→210.
        verify(exactly = 2) { tts.playSilentUtterance(255L, TextToSpeech.QUEUE_ADD, any()) }
        verify(exactly = 2) { tts.playSilentUtterance(210L, TextToSpeech.QUEUE_ADD, any()) }
        verify(exactly = 1) { tts.playSilentUtterance(50L, TextToSpeech.QUEUE_ADD, any()) }
        progress.captured.onStart(spoken[0].third)
        runCurrent()
        assertEquals(0, engine.activeSyllableIndex.value)
        progress.captured.onStart(spoken[2].third)
        runCurrent()
        assertEquals(2, engine.activeSyllableIndex.value)
        val endId = spoken.last().third.substringBefore(':') + ":end_seq"
        progress.captured.onDone(endId)
        runCurrent()
        assertFalse(engine.isSpeaking.value)
        assertEquals(-1, engine.activeSyllableIndex.value)
        verify { focus.acquire(); focus.release() }
    }

    @Test fun `soundItOut with denied focus speaks nothing and stays silent`() = runTest {
        val engine = engine()
        every { focus.acquire() } returns false
        engine.soundItOut(listOf("mel", "an"))
        runCurrent()
        assertTrue(spoken.isEmpty())
        assertFalse(engine.isSpeaking.value)
        verify(exactly = 0) { tts.speak(any<String>(), any(), any(), any()) }
    }

    @Test fun `speakCadence speaks non-blank lines at the read-aloud rate and finishes on end of sequence`() = runTest {
        val engine = engine()
        engine.speakCadence("vigilant\n\nmelancholy\npetrichor\n")
        runCurrent()
        assertTrue(engine.isSpeaking.value)
        verify { tts.setSpeechRate(0.92f) }
        assertEquals(listOf("vigilant", "melancholy", "petrichor"), spoken.map { it.second })
        assertEquals(listOf("cadence_0", "cadence_1", "cadence_2"), spoken.map { it.third.substringAfter(':') })
        verify(exactly = 3) { tts.playSilentUtterance(240L, TextToSpeech.QUEUE_ADD, any()) }
        verify(exactly = 1) { tts.playSilentUtterance(50L, TextToSpeech.QUEUE_ADD, any()) }
        val endId = spoken.last().third.substringBefore(':') + ":end_seq"
        progress.captured.onDone(endId)
        runCurrent()
        assertFalse(engine.isSpeaking.value)
        verify { focus.acquire(); focus.release() }
    }

    @Test fun `locale fallback skips missing US and default data and uses English`() = runTest {
        every { tts.setLanguage(any()) } answers {
            when (firstArg<Locale>()) {
                Locale.US -> TextToSpeech.LANG_MISSING_DATA
                Locale.ENGLISH -> TextToSpeech.LANG_AVAILABLE
                else -> TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
        every { tts.availableLanguages } returns emptySet<Locale>()
        val engine = engine(ready = false)
        initialize(TextToSpeech.SUCCESS)
        runCurrent()
        assertNull(engine.ttsError.value)
        engine.speakNormal("hello")
        runCurrent()
        assertEquals(listOf("hello"), spoken.map { it.second })
    }

    @Test fun `no usable TTS language surfaces ttsError instead of silently dropping speech`() = runTest {
        every { tts.setLanguage(any()) } returns TextToSpeech.LANG_MISSING_DATA
        every { tts.availableLanguages } returns emptySet<Locale>()
        val engine = engine(ready = false)
        initialize(TextToSpeech.SUCCESS)
        runCurrent()
        assertTrue(engine.ttsError.value.orEmpty().contains("Voice output unavailable"))
        engine.speakNormal("hello")
        runCurrent()
        assertTrue(spoken.isEmpty())
    }

    @Test fun `speakCadence with only blank lines speaks nothing and acquires no focus`() = runTest {
        val engine = engine()
        engine.speakCadence("\n   \n\n")
        runCurrent()
        assertTrue(spoken.isEmpty())
        assertFalse(engine.isSpeaking.value)
        verify(exactly = 0) { focus.acquire() }
        verify(exactly = 0) { tts.speak(any<String>(), any(), any(), any()) }
    }

    @Test fun `transient focus loss pauses normal speech and gain resumes it`() = runTest {
        val engine = engine()
        engine.speakNormal("vigilant")
        progress.captured.onStart(spoken.last().third)
        runCurrent()
        assertTrue(engine.isSpeaking.value)
        transientLoss.captured()
        runCurrent()
        assertFalse(engine.isSpeaking.value)
        assertEquals(1, spoken.size)
        verify { tts.stop() }
        focusGain.captured()
        runCurrent()
        assertEquals(2, spoken.size)
        assertEquals("vigilant", spoken.last().second)
        assertTrue(engine.isSpeaking.value)
        progress.captured.onDone(spoken.last().third)
        runCurrent()
        assertFalse(engine.isSpeaking.value)
        engine.stop()
    }

    @Test fun `explicit stop after transient loss cancels the resume`() = runTest {
        val engine = engine()
        engine.speakNormal("vigilant")
        progress.captured.onStart(spoken.last().third)
        runCurrent()
        transientLoss.captured()
        runCurrent()
        engine.stop()
        focusGain.captured()
        runCurrent()
        assertEquals(1, spoken.size)
        assertFalse(engine.isSpeaking.value)
    }

    @Test fun `sound-it-out gaps scale with syllable length`() = runTest {
        val engine = engine()
        val short = engine.pauseAfterSyllable("y")
        val medium = engine.pauseAfterSyllable("mel")
        val long = engine.pauseAfterSyllable("melancholy")
        assertTrue(short < medium)
        assertTrue(medium < long)
        assertTrue(short >= 160L && long <= 420L)
        engine.stop()
    }

    @Test fun `denied focus surfaces an error instead of silently dropping the reply`() = runTest {
        val denials = mutableListOf<String>()
        val engine = engine(onFocusDenied = { denials += it })
        every { focus.acquire() } returns false
        engine.speakNormal("vigilant")
        runCurrent()
        assertTrue(spoken.isEmpty())
        assertFalse(engine.isSpeaking.value)
        assertEquals(1, denials.size)
        assertTrue(denials.single().contains("another app", ignoreCase = true))
        engine.stop()
    }

    @Test fun `duck change re-speaks the sound-it-out remainder at the new volume`() = runTest {
        val engine = engine()
        engine.soundItOut(listOf("mel", "an", "chol", "y"))
        runCurrent()
        assertEquals(listOf("mel", "an", "chol", "y"), spoken.map { it.second })
        // Use the recorded utterance id: enqueue() bumps the session before
        // the first speak, so the id is "1:syl_1", not "0:syl_1" — a stale
        // session is rejected by currentId() and the index never moves.
        progress.captured.onStart(spoken[1].third)
        runCurrent()
        assertEquals(1, engine.activeSyllableIndex.value)
        every { focus.isDucked } returns true
        duckChanged.captured(true)
        runCurrent()
        // Remainder from the current syllable ("an") is re-queued; "mel" is not repeated.
        assertEquals(listOf("mel", "an", "chol", "y", "an", "chol", "y"), spoken.map { it.second })
        engine.stop()
    }

    // S4: speakFlowBar guards its contract up front: exactly four beats,
    // every rate finite. The require()s throw synchronously, before any
    // focus/TTS work, so a bad call is a programming error, not a silent
    // short bar.
    @Test fun `speakFlowBar requires exactly four beats and finite rates`() = runTest {
        val engine = engine()
        assertThrows(IllegalArgumentException::class.java) {
            engine.speakFlowBar(listOf("one" to 1f, "two" to 1f, "three" to 1f), 92)
        }
        assertThrows(IllegalArgumentException::class.java) {
            engine.speakFlowBar(List(5) { "word" to 1f }, 92)
        }
        assertThrows(IllegalArgumentException::class.java) {
            engine.speakFlowBar(emptyList(), 92)
        }
        assertThrows(IllegalArgumentException::class.java) {
            engine.speakFlowBar(listOf("one" to 1f, "two" to Float.NaN, "three" to 1f, "four" to 1f), 92)
        }
        assertThrows(IllegalArgumentException::class.java) {
            engine.speakFlowBar(listOf("one" to 1f, "two" to 1f, "three" to 1f, "four" to Float.POSITIVE_INFINITY), 92)
        }
        assertFalse(engine.isSpeaking.value)
    }

    // S4: the flow tempo is the BPM coerced into 60..180 — the metronome
    // restarts at the coerced tempo, so an out-of-range BPM must not leak
    // through to onFlowStart.
    @Test fun `speakFlowBar coerces bpm into 60 to 180 for the flow start tempo`() = runTest {
        val tempos = mutableListOf<Int>()
        fun tempoEngine(): AndroidVoiceOutputEngine {
            every { tts.speak(any<String>(), any(), any(), any()) } answers {
                spoken += Triple(testScheduler.currentTime, firstArg(), arg(3))
                TextToSpeech.SUCCESS
            }
            val engine = AndroidVoiceOutputEngine(
                soundscape = mockk(relaxed = true),
                focus = focus,
                ttsFactory = { initialize = it; tts },
                paramsFactory = { mockk<Bundle>(relaxed = true) },
                onFlowStart = { tempos += it },
                onFocusDenied = {},
                clock = { testScheduler.currentTime },
                scope = backgroundScope,
            )
            initialize(TextToSpeech.SUCCESS)
            return engine
        }
        tempoEngine().speakFlowBar(List(4) { "word" to 1f }, 30)
        runCurrent()
        tempoEngine().speakFlowBar(List(4) { "word" to 1f }, 300)
        runCurrent()
        tempoEngine().speakFlowBar(List(4) { "word" to 1f }, 92)
        runCurrent()
        assertEquals(listOf(60, 180, 92), tempos)
    }

    // S4: setSoundItOutRate clamps into 0.45..0.80 — the slow rate the
    // syllables are actually spoken at. The default 0.58f is covered by
    // the soundItOut test above; these pin the two clamps and a mid value.
    @Test fun `setSoundItOutRate clamps below and above its range`() = runTest {
        val engine = engine()
        engine.setSoundItOutRate(0.1f)
        engine.soundItOut(listOf("mel", "an"))
        runCurrent()
        verify { tts.setSpeechRate(0.45f) }

        val engine2 = engine()
        engine2.setSoundItOutRate(2.0f)
        engine2.soundItOut(listOf("mel", "an"))
        runCurrent()
        verify { tts.setSpeechRate(0.80f) }

        val engine3 = engine()
        engine3.setSoundItOutRate(0.6f)
        engine3.soundItOut(listOf("mel", "an"))
        runCurrent()
        verify { tts.setSpeechRate(0.6f) }
    }

    // S4: blank normal speech is a no-op — no focus acquire, no TTS call,
    // no speaking state. (enqueue() still stops any previous utterance,
    // which is why this asserts acquire/speak/isSpeaking, not focus.)
    @Test fun `speakNormal with blank text speaks nothing and acquires no focus`() = runTest {
        val engine = engine()
        engine.speakNormal("   ")
        runCurrent()
        assertFalse(engine.isSpeaking.value)
        verify(exactly = 0) { focus.acquire() }
        verify(exactly = 0) { tts.speak(any<String>(), any(), any(), any()) }
    }

    // S4: release() stops a running flow and shuts TTS down — the engine
    // is unusable afterwards (initializationFailed), so a later speak is
    // dropped instead of resurrecting it.
    @Test fun `release stops a running flow and shuts down TTS`() = runTest {
        val engine = engine()
        engine.speakFlowBar(List(4) { "word" to 1f }, 92)
        runCurrent()
        assertTrue(engine.isSpeaking.value)
        engine.release()
        assertFalse(engine.isSpeaking.value)
        assertEquals(-1, engine.activeBeatIndex.value)
        verify { tts.shutdown() }
    }
}
