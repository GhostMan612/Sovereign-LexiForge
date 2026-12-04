package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.voice.AndroidVoiceInputEngine
import com.sovereign.lexiforge.voice.AndroidVoiceOutputEngine
import com.sovereign.lexiforge.voice.SoundscapeManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiVoiceViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun buildApp(
        orchestrator: AiOrchestrator,
        voiceInput: AndroidVoiceInputEngine = mockk(relaxed = true),
        voiceOutput: AndroidVoiceOutputEngine = mockk(relaxed = true),
    ): Triple<LexiForgeApp, AndroidVoiceInputEngine, AndroidVoiceOutputEngine> {
        every { voiceInput.isListening } returns MutableStateFlow(false)
        every { voiceInput.partialTranscript } returns MutableStateFlow("")
        every { voiceInput.isReconnecting } returns MutableStateFlow(false)
        every { voiceOutput.isSpeaking } returns MutableStateFlow(false)
        val soundscape = mockk<SoundscapeManager>(relaxed = true)
        val app = mockk<LexiForgeApp>(relaxed = true)
        every { app.voiceInput } returns voiceInput
        every { app.voiceOutput } returns voiceOutput
        every { app.soundscape } returns soundscape
        every { app.navigationEvents } returns MutableSharedFlow()
        every { app.voiceErrorEvents } returns MutableSharedFlow()
        every { app.engineBusy } returns MutableStateFlow(false)
        every { app.orchestrator } returns orchestrator
        return Triple(app, voiceInput, voiceOutput)
    }

    @Test fun `fast path define speaks exactly once`() = runTest(testDispatcher) {
        val lexicon = mockk<LexiconRepository>()
        every { lexicon.lookupDossier("vigilant") } returns WordDossier(
            id = 1,
            lemma = "vigilant",
            pos = "adj",
            ipa = "/ˈvɪdʒ.ɪ.lənt/",
            syllableText = "vig·i·lant",
            syllableCount = 3,
            stressPattern = "100",
            firstEra = "15c Latin",
            etymologySummary = null,
            senses = listOf(WordSense(0, "Watchful and alert.", emptyList(), null)),
            morphemes = emptyList(),
            doublets = emptyList(),
        )
        val voiceOutput = mockk<AndroidVoiceOutputEngine>(relaxed = true)
        val router = FastPathRouter(lexicon, voiceOutput)
        val orchestrator = AiOrchestrator(router, mockk(relaxed = true), StubOfflineLlmProvider())
        val (app, _, _) = buildApp(orchestrator, voiceOutput = voiceOutput)

        val vm = AiVoiceViewModel(app).apply { ioDispatcher = testDispatcher }
        vm.submitText("define vigilant")
        advanceUntilIdle()

        assertEquals("vigilant: Watchful and alert.", vm.uiState.value.reply)
        verify(exactly = 1) { voiceOutput.speakNormal("vigilant: Watchful and alert.") }
    }

    @Test fun `submitting a new utterance cancels the prior in-flight turn`() = runTest(testDispatcher) {
        val firstGate = CompletableDeferred<AssistantTurn>()
        val orchestrator = mockk<AiOrchestrator>()
        coEvery { orchestrator.handleUserUtterance("first slow") } coAnswers { firstGate.await() }
        coEvery { orchestrator.handleUserUtterance("second fast") } returns AssistantTurn("Second reply")

        val (app, _, voiceOutput) = buildApp(orchestrator)
        val vm = AiVoiceViewModel(app).apply { ioDispatcher = testDispatcher }

        vm.submitText("first slow")
        testDispatcher.scheduler.runCurrent()
        vm.submitText("second fast")
        advanceUntilIdle()

        // Complete the superseded first turn after the second has already finished.
        firstGate.complete(AssistantTurn("Stale first reply"))
        advanceUntilIdle()

        assertEquals("Second reply", vm.uiState.value.reply)
        verify(exactly = 1) { voiceOutput.speakNormal("Second reply") }
        verify(exactly = 0) { voiceOutput.speakNormal("Stale first reply") }
    }

    @Test fun `stopAll cancels active utterance and stops STT and TTS`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<AssistantTurn>()
        val orchestrator = mockk<AiOrchestrator>()
        coEvery { orchestrator.handleUserUtterance("pending") } coAnswers { gate.await() }

        val (app, voiceInput, voiceOutput) = buildApp(orchestrator)
        val vm = AiVoiceViewModel(app).apply { ioDispatcher = testDispatcher }

        vm.submitText("pending")
        testDispatcher.scheduler.runCurrent()
        vm.stopAll()
        gate.complete(AssistantTurn("Should never speak"))
        advanceUntilIdle()

        assertEquals("", vm.uiState.value.reply)
        verify(atLeast = 1) { voiceInput.stopListening() }
        verify(atLeast = 1) { voiceOutput.stop() }
        verify(exactly = 0) { voiceOutput.speakNormal(any()) }
    }
}
