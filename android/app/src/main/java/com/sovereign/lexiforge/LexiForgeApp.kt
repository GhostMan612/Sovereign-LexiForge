package com.sovereign.lexiforge

import android.app.Application
import com.sovereign.lexiforge.ai.AiConfig
import com.sovereign.lexiforge.ai.AiEngineMode
import com.sovereign.lexiforge.ai.AiOrchestrator
import com.sovereign.lexiforge.ai.LlmProvider
import com.sovereign.lexiforge.ai.AiSettings
import com.sovereign.lexiforge.ai.DeviceSpec
import com.sovereign.lexiforge.ai.DeviceSpecInspector
import com.sovereign.lexiforge.ai.FastPathRouter
import com.sovereign.lexiforge.ai.ModelDownloadManager
import com.sovereign.lexiforge.ai.LocalGgufLlmProvider
import com.sovereign.lexiforge.ai.LexiconToolRegistry
import com.sovereign.lexiforge.ai.NavigationEvent
import com.sovereign.lexiforge.ai.OpenAiCompatibleLlmProvider
import com.sovereign.lexiforge.ai.StubOfflineLlmProvider
import com.sovereign.lexiforge.data.lexicon.LexiconDownloadManager
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.studio.StudioDatabase
import com.sovereign.lexiforge.voice.AndroidVoiceInputEngine
import com.sovereign.lexiforge.voice.AndroidVoiceOutputEngine
import com.sovereign.lexiforge.voice.SoundscapeManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

class LexiForgeApp : Application() {
    lateinit var lexiconRepo: LexiconRepository
    lateinit var studioDb: StudioDatabase
    lateinit var voiceInput: AndroidVoiceInputEngine
    lateinit var voiceOutput: AndroidVoiceOutputEngine
    lateinit var soundscape: SoundscapeManager
    lateinit var orchestrator: AiOrchestrator
    lateinit var lexiconDownloadManager: LexiconDownloadManager

    val settings: AiSettings by lazy { AiSettings(this) }
    val deviceSpec: DeviceSpec by lazy { DeviceSpecInspector(this).inspect() }
    val modelDownloadManager: ModelDownloadManager by lazy { ModelDownloadManager(this) }

    private lateinit var fastPath: FastPathRouter
    private lateinit var tools: LexiconToolRegistry

    private val _navigationEvents = MutableSharedFlow<NavigationEvent>(extraBufferCapacity = 8)
    val navigationEvents: SharedFlow<NavigationEvent> = _navigationEvents.asSharedFlow()

    private val _engineBusy = MutableStateFlow(false)
    val engineBusy: StateFlow<Boolean> = _engineBusy.asStateFlow()

    private var activeProvider: LlmProvider? = null

    override fun onCreate() {
        super.onCreate()
        lexiconRepo = LexiconRepository(this)
        studioDb = StudioDatabase.getInstance(this)
        soundscape = SoundscapeManager(this)
        voiceInput = AndroidVoiceInputEngine(this)
        voiceOutput = AndroidVoiceOutputEngine(this, soundscape)
        lexiconDownloadManager = LexiconDownloadManager(this, lexiconRepo)

        fastPath = FastPathRouter(lexiconRepo, voiceOutput)
        tools = LexiconToolRegistry(
            lexicon = lexiconRepo,
            studioDao = studioDb.studioDao(),
            voiceOutput = voiceOutput,
            onOpenWord = { word, target ->
                _navigationEvents.tryEmit(NavigationEvent(word, target))
            },
        )

        val config = settings.load()
        soundscape.setSfxEnabled(settings.isSfxEnabled())
        voiceOutput.setSoundItOutRate(config.soundItOutRate)
        configureAi(config)
    }

    /** Rebuilds the LLM provider live from persisted settings, no rebuild required. */
    fun configureAi(config: AiConfig) {
        activeProvider?.close()
        _engineBusy.value = false
        val provider = when (config.engineMode) {
            AiEngineMode.CLOUD_AI -> OpenAiCompatibleLlmProvider(
                baseUrl = config.baseUrl.ifBlank { "https://api.openai.com/v1" },
                model = config.model.ifBlank { "gpt-4o-mini" },
                apiKey = config.apiKey,
            )
            AiEngineMode.ONBOARD_GGUF -> LocalGgufLlmProvider(
                context = this,
                onBusyChange = { busy -> _engineBusy.value = busy },
                nCtx = deviceSpec.recommendedNctx,
                nThreads = deviceSpec.safeThreads,
            )
            AiEngineMode.OFFLINE_FAST_PATH -> StubOfflineLlmProvider()
        }
        activeProvider = provider
        orchestrator = AiOrchestrator(
            fastPathRouter = fastPath,
            toolRegistry = tools,
            llmProvider = provider,
            maxHops = if (config.engineMode == AiEngineMode.ONBOARD_GGUF) 2 else 4,
        )
    }

    override fun onTerminate() {
        activeProvider?.close()
        voiceInput.release()
        voiceOutput.release()
        soundscape.release()
        super.onTerminate()
    }
}
