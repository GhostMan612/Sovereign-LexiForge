package com.sovereign.lexiforge.voice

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

@OptIn(ExperimentalCoroutinesApi::class)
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
        progress.captured.onStart("0:syl_1")
        runCurrent()
        assertEquals(1, engine.activeSyllableIndex.value)
        every { focus.isDucked } returns true
        duckChanged.captured(true)
        runCurrent()
        // Remainder from the current syllable ("an") is re-queued; "mel" is not repeated.
        assertEquals(listOf("mel", "an", "chol", "y", "an", "chol", "y"), spoken.map { it.second })
        engine.stop()
    }
}
