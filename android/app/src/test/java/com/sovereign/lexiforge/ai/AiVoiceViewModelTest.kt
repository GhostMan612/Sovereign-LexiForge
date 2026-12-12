// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import app.cash.turbine.test
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.lexicon.WordSense
import com.sovereign.lexiforge.data.lexicon.WordId
import com.sovereign.lexiforge.voice.AndroidVoiceInputEngine
import com.sovereign.lexiforge.voice.AndroidVoiceOutputEngine
import com.sovereign.lexiforge.voice.SoundscapeManager
import com.sovereign.lexiforge.test.MainDispatcherRule
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class AiVoiceViewModelTest {
    // R8: shared Main-dispatcher rule (StandardTestDispatcher) replaces the
    // hand-rolled setMain/resetMain block.
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    private val testDispatcher get() = mainDispatcherRule.testDispatcher

    private fun buildApp(
        orchestrator: AiOrchestrator,
        voiceInput: AndroidVoiceInputEngine = mockk(relaxed = true),
        voiceOutput: AndroidVoiceOutputEngine = mockk(relaxed = true),
    ): Triple<LexiForgeApp, AndroidVoiceInputEngine, AndroidVoiceOutputEngine> {
        every { voiceInput.isListening } returns MutableStateFlow(false)
        every { voiceInput.partialTranscript } returns MutableStateFlow("")
        every { voiceInput.isReconnecting } returns MutableStateFlow(false)
        // GX-P1/Q2: the ViewModel collects audioLevel in init; the relaxed
        // mock must provide a real flow or every test dies in the
        // collector (KotlinNothingValueException on the unstubbed flow).
        every { voiceInput.audioLevel } returns MutableStateFlow(0f)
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
            id = WordId(1),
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
        every { orchestrator.cancelGeneration() } just runs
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

    @Test fun `isGenerating mirrors the turn while engineBusy never fires`() = runTest(testDispatcher) {
        // engineBusy stays false here (buildApp), as in cloud/offline mode.
        val gate = CompletableDeferred<AssistantTurn>()
        val orchestrator = mockk<AiOrchestrator>()
        coEvery { orchestrator.handleUserUtterance("pending") } coAnswers { gate.await() }

        val (app, _, _) = buildApp(orchestrator)
        val vm = AiVoiceViewModel(app).apply { ioDispatcher = testDispatcher }

        // P12: the generating flag as an ordered stream (false -> true ->
        // false), not two sampled .value reads. The loops tolerate
        // intermediate emissions (reply/phase updates) landing between
        // the flag transitions.
        vm.uiState.test {
            assertFalse(awaitItem().isGenerating)
            vm.submitText("pending")
            testDispatcher.scheduler.runCurrent()
            var state = awaitItem()
            while (!state.isGenerating) state = awaitItem()
            assertTrue(state.isGenerating)
            gate.complete(AssistantTurn("Done"))
            advanceUntilIdle()
            state = awaitItem()
            while (state.isGenerating) state = awaitItem()
            assertFalse(state.isGenerating)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test fun `superseded turn does not clear isGenerating for the newer turn`() = runTest(testDispatcher) {
        val firstGate = CompletableDeferred<AssistantTurn>()
        val secondGate = CompletableDeferred<AssistantTurn>()
        val orchestrator = mockk<AiOrchestrator>()
        every { orchestrator.cancelGeneration() } just runs
        coEvery { orchestrator.handleUserUtterance("first slow") } coAnswers { firstGate.await() }
        coEvery { orchestrator.handleUserUtterance("second fast") } coAnswers { secondGate.await() }

        val (app, _, _) = buildApp(orchestrator)
        val vm = AiVoiceViewModel(app).apply { ioDispatcher = testDispatcher }

        vm.submitText("first slow")
        testDispatcher.scheduler.runCurrent()
        assertTrue(vm.uiState.value.isGenerating)
        vm.submitText("second fast")
        testDispatcher.scheduler.runCurrent()
        // The cancelled first turn's finally must not hide the newer turn.
        assertTrue(vm.uiState.value.isGenerating)
        secondGate.complete(AssistantTurn("Second reply"))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isGenerating)
    }

    @Test fun `stopAll cancels active utterance and stops STT and TTS`() = runTest(testDispatcher) {
        val gate = CompletableDeferred<AssistantTurn>()
        val orchestrator = mockk<AiOrchestrator>()
        every { orchestrator.cancelGeneration() } just runs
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

    @Test fun `SW-K2 stopAll asks the orchestrator to cancel the in-flight native generation`() =
        runTest(testDispatcher) {
            val gate = CompletableDeferred<AssistantTurn>()
            val orchestrator = mockk<AiOrchestrator>()
            coEvery { orchestrator.handleUserUtterance("pending") } coAnswers { gate.await() }
            every { orchestrator.cancelGeneration() } just runs

            val (app, _, _) = buildApp(orchestrator)
            val vm = AiVoiceViewModel(app).apply { ioDispatcher = testDispatcher }

            vm.submitText("pending")
            testDispatcher.scheduler.runCurrent()
            vm.stopAll()
            gate.complete(AssistantTurn("Should never speak"))
            advanceUntilIdle()

            verify(exactly = 1) { orchestrator.cancelGeneration() }
            assertEquals("", vm.uiState.value.reply)
        }

    @Test fun `SW-K2 submitting a new utterance cancels the prior native generation`() =
        runTest(testDispatcher) {
            val firstGate = CompletableDeferred<AssistantTurn>()
            val orchestrator = mockk<AiOrchestrator>()
            coEvery { orchestrator.handleUserUtterance("first slow") } coAnswers { firstGate.await() }
            coEvery { orchestrator.handleUserUtterance("second fast") } returns AssistantTurn("Second reply")
            every { orchestrator.cancelGeneration() } just runs

            val (app, _, voiceOutput) = buildApp(orchestrator)
            val vm = AiVoiceViewModel(app).apply { ioDispatcher = testDispatcher }

            vm.submitText("first slow")
            testDispatcher.scheduler.runCurrent()
            vm.submitText("second fast")
            advanceUntilIdle()

            // The supersede path stops the old turn's native decode, not just
            // its coroutine — otherwise the new turn queues behind up to 30 s
            // of unwanted decode.
            verify(atLeast = 1) { orchestrator.cancelGeneration() }
            firstGate.complete(AssistantTurn("Stale first reply"))
            advanceUntilIdle()

            assertEquals("Second reply", vm.uiState.value.reply)
            verify(exactly = 0) { voiceOutput.speakNormal("Stale first reply") }
        }

    // R1: a cloud 401 renders the typed key message with the Settings action,
    // never a raw `LLM HTTP 401 …` dump.
    @Test fun `cloud 401 renders the typed key message with the Settings action`() =
        runTest(testDispatcher) {
            val orchestrator = mockk<AiOrchestrator>()
            coEvery { orchestrator.handleUserUtterance(any(), any()) } throws
                LlmFailureException(NetResult.HttpError(401))
            val (app, _, _) = buildApp(orchestrator)
            val vm = AiVoiceViewModel(app).apply { ioDispatcher = testDispatcher }

            vm.submitText("define heart")
            advanceUntilIdle()

            assertEquals(
                "Your cloud key was rejected. Check it in Settings.",
                vm.uiState.value.error,
            )
            assertTrue(vm.uiState.value.errorOpensSettings)
        }
}
