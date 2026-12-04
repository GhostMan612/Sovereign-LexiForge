package com.sovereign.lexiforge

import android.app.Application
import android.util.Log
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
import com.sovereign.lexiforge.ai.ToolContextBudget
import com.sovereign.lexiforge.ai.PersonaMemoryStore
import com.sovereign.lexiforge.ai.PersonaTelemetry
import com.sovereign.lexiforge.data.lexicon.LexiconDownloadManager
import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.studio.StudioDatabase
import com.sovereign.lexiforge.voice.AndroidVoiceInputEngine
import com.sovereign.lexiforge.voice.AndroidVoiceOutputEngine
import com.sovereign.lexiforge.voice.SoundscapeManager
import com.sovereign.lexiforge.voice.MetronomeEngine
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
    lateinit var metronome: MetronomeEngine
    lateinit var orchestrator: AiOrchestrator
    lateinit var lexiconDownloadManager: LexiconDownloadManager

    val settings: AiSettings by lazy { AiSettings(this) }
    val deviceSpec: DeviceSpec by lazy { DeviceSpecInspector(this).inspect() }
    val modelDownloadManager: ModelDownloadManager by lazy { ModelDownloadManager(this) }
    val personaStore: PersonaMemoryStore by lazy { PersonaMemoryStore(this) }

    private lateinit var fastPath: FastPathRouter
    private lateinit var tools: LexiconToolRegistry

    private val _navigationEvents = MutableSharedFlow<NavigationEvent>(extraBufferCapacity = 8)
    val navigationEvents: SharedFlow<NavigationEvent> = _navigationEvents.asSharedFlow()

    /** One-shot voice errors (e.g. audio-focus denial) for the orb to display. */
    private val _voiceErrorEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val voiceErrorEvents: SharedFlow<String> = _voiceErrorEvents.asSharedFlow()

    private val _engineBusy = MutableStateFlow(false)
    val engineBusy: StateFlow<Boolean> = _engineBusy.asStateFlow()

    private var activeProvider: LlmProvider? = null

    override fun onCreate() {
        super.onCreate()
        lexiconRepo = LexiconRepository(this)
        studioDb = StudioDatabase.getInstance(this)
        soundscape = SoundscapeManager(this)
        metronome = MetronomeEngine(
            onTick = soundscape::playMetronomeTick,
            onDebugLog = { if (BuildConfig.DEBUG) Log.d("LexiForgeFlow", it) },
        )
        voiceInput = AndroidVoiceInputEngine(this)
        voiceOutput = AndroidVoiceOutputEngine(
            this,
            soundscape,
            onFlowStart = { bpm ->
                // Start unconditionally (m15): Spit Flow previously played
                // paced TTS with no tick track unless the metronome was
                // already running. Exactly one restart (m38): setBpm()
                // restarts a running metronome when the bpm changes, so
                // in that case it is the only start; otherwise set the
                // bpm (a no-op when unchanged) and start once.
                if (metronome.isRunning.value && metronome.bpm.value != bpm) {
                    metronome.setBpm(bpm)
                } else {
                    metronome.setBpm(bpm)
                    metronome.start()
                }
            },
            onFocusDenied = { _voiceErrorEvents.tryEmit(it) },
        )
        lexiconDownloadManager = LexiconDownloadManager(this, lexiconRepo)

        fastPath = FastPathRouter(lexiconRepo, voiceOutput, personaStore)
        tools = LexiconToolRegistry(
            lexicon = lexiconRepo,
            studioDao = studioDb.studioDao(),
            voiceOutput = voiceOutput,
            onOpenWord = { word, target ->
                _navigationEvents.tryEmit(NavigationEvent(word, target))
            },
            etymologyBudgetChars = if (deviceSpec.recommendedNctx <= 1024) {
                LexiconToolRegistry.LITE_ETYMOLOGY_BUDGET_CHARS
            } else {
                LexiconToolRegistry.FULL_ETYMOLOGY_BUDGET_CHARS
            },
            personaStore = personaStore,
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
                personaStore = personaStore,
            )
            AiEngineMode.ONBOARD_GGUF -> LocalGgufLlmProvider(
                context = this,
                onBusyChange = { busy -> _engineBusy.value = busy },
                nCtx = deviceSpec.recommendedNctx,
                nThreads = deviceSpec.safeThreads,
                selectedModel = config.selectedGgufFile,
                recommendedTier = deviceSpec.tier,
                onDebugLog = { msg -> if (BuildConfig.DEBUG) Log.d("LexiForgeAI", msg) },
                personaStore = personaStore,
            )
            AiEngineMode.OFFLINE_FAST_PATH -> StubOfflineLlmProvider()
        }
        activeProvider = provider
        orchestrator = AiOrchestrator(
            fastPathRouter = fastPath,
            toolRegistry = tools,
            llmProvider = provider,
            // Onboard gets one extra hop (2 -> 3) so the guard/RAG-lite loop
            // can recover from a missed tool call; cloud keeps 4.
            maxHops = if (config.engineMode == AiEngineMode.ONBOARD_GGUF) 3 else 4,
            contextBudgetChars = if (config.engineMode == AiEngineMode.ONBOARD_GGUF) {
                ToolContextBudget.maxCharsFor(deviceSpec.recommendedNctx)
            } else {
                ToolContextBudget.FULL_CONTEXT_BUDGET_CHARS
            },
            onDebugLog = { msg -> if (BuildConfig.DEBUG) Log.d("LexiForgeAI", msg) },
            personaStore = personaStore,
            liveSession = { PersonaTelemetry(metronome.bpm.value, settings.loadFlowPattern().encoded) },
        )
    }

    override fun onTerminate() {
        activeProvider?.close()
        voiceInput.release()
        voiceOutput.release()
        metronome.release()
        soundscape.release()
        super.onTerminate()
    }
}
