package com.sovereign.lexiforge

import android.app.Application
import com.sovereign.lexiforge.ai.AiOrchestrator
import com.sovereign.lexiforge.ai.FastPathRouter
import com.sovereign.lexiforge.ai.NavigationEvent
import com.sovereign.lexiforge.ai.LexiconToolRegistry
import com.sovereign.lexiforge.ai.OpenAiCompatibleLlmProvider
import com.sovereign.lexiforge.ai.StubOfflineLlmProvider
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.studio.StudioDatabase
import com.sovereign.lexiforge.voice.AndroidVoiceInputEngine
import com.sovereign.lexiforge.voice.AndroidVoiceOutputEngine
import com.sovereign.lexiforge.voice.SoundscapeManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class LexiForgeApp : Application() {
    lateinit var lexiconRepo: LexiconRepository
    lateinit var studioDb: StudioDatabase
    lateinit var voiceInput: AndroidVoiceInputEngine
    lateinit var voiceOutput: AndroidVoiceOutputEngine
    lateinit var soundscape: SoundscapeManager
    lateinit var orchestrator: AiOrchestrator

    private val _navigationEvents = MutableSharedFlow<NavigationEvent>(extraBufferCapacity = 8)
    val navigationEvents: SharedFlow<NavigationEvent> = _navigationEvents.asSharedFlow()

    override fun onCreate() {
        super.onCreate()
        lexiconRepo = LexiconRepository(this)
        studioDb = StudioDatabase.getInstance(this)
        soundscape = SoundscapeManager(this)
        voiceInput = AndroidVoiceInputEngine(this)
        voiceOutput = AndroidVoiceOutputEngine(this, soundscape)

        val fastPath = FastPathRouter(lexiconRepo, voiceOutput)
        val tools = LexiconToolRegistry(
            lexicon = lexiconRepo,
            studioDao = studioDb.studioDao(),
            voiceOutput = voiceOutput,
            onOpenWord = { word, target ->
                _navigationEvents.tryEmit(NavigationEvent(word, target))
            },
        )
        val llmProvider = if (BuildConfig.BOOST_MODE_ENABLED) {
            OpenAiCompatibleLlmProvider(
                baseUrl = BuildConfig.BOOST_BASE_URL,
                model = BuildConfig.BOOST_MODEL,
            )
        } else {
            StubOfflineLlmProvider()
        }
        orchestrator = AiOrchestrator(
            fastPathRouter = fastPath,
            toolRegistry = tools,
            llmProvider = llmProvider,
        )
    }

    override fun onTerminate() {
        voiceInput.release()
        voiceOutput.release()
        soundscape.release()
        super.onTerminate()
    }
}
