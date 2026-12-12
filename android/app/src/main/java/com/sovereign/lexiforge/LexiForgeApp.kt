// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Build
import android.os.PowerManager
import android.os.PerformanceHintManager
import android.os.StrictMode
import android.os.SystemClock
import android.util.Log
import com.sovereign.lexiforge.util.MemoryPressureLog
import com.sovereign.lexiforge.util.PerfTrace
import com.sovereign.lexiforge.util.AppHealthRing
import com.sovereign.lexiforge.util.ThermalStatusLog
import com.sovereign.lexiforge.ai.AiConfig
import com.sovereign.lexiforge.ai.AiEngineMode
import com.sovereign.lexiforge.ai.AiOrchestrator
import com.sovereign.lexiforge.ai.ConnectivityObserver
import com.sovereign.lexiforge.ai.HttpClients
import com.sovereign.lexiforge.ai.LlmProvider
import com.sovereign.lexiforge.ai.AiSettings
import com.sovereign.lexiforge.ai.DeviceSpec
import com.sovereign.lexiforge.ai.DeviceSpecInspector
import com.sovereign.lexiforge.ai.FastPathRouter
import com.sovereign.lexiforge.ai.ModelDownloadManager
import com.sovereign.lexiforge.ai.SharedGgufStore
import com.sovereign.lexiforge.ai.LocalGgufLlmProvider
import com.sovereign.lexiforge.ai.LexiconToolRegistry
import com.sovereign.lexiforge.ai.NavigationEvent
import com.sovereign.lexiforge.ai.NavigationTarget
import com.sovereign.lexiforge.ai.OpenAiCompatibleLlmProvider
import com.sovereign.lexiforge.ai.StubOfflineLlmProvider
import com.sovereign.lexiforge.ai.ThermalGuard
import com.sovereign.lexiforge.ai.InferenceHintSession
import com.sovereign.lexiforge.ai.ToolCall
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Swaps the active [LlmProvider] without ever closing the retired one on the
 * caller's thread: a GGUF close can block on the native generation mutex for
 * seconds, which must never stall the Compose main thread.
 */
internal class ProviderSwapper(private val scope: CoroutineScope) {
    @Volatile
    var active: LlmProvider? = null
        private set

    fun swapTo(next: LlmProvider) {
        val retired = active
        active = next
        if (retired != null && retired !== next) {
            scope.launch(Dispatchers.IO) { runCatching { retired.close() } }
        }
    }

    fun closeActive() {
        val retired = active
        active = null
        if (retired != null) {
            scope.launch(Dispatchers.IO) { runCatching { retired.close() } }
        }
    }

    /**
     * R2: release the active GGUF engine's native heap in the background
     * without retiring the provider (next turn reloads lazily). Async on
     * IO: the close can wait out a cancelled in-flight generation and must
     * never stall Main. No-op for non-GGUF providers.
     */
    fun releaseActiveEngine() {
        val current = active as? LocalGgufLlmProvider ?: return
        scope.launch(Dispatchers.IO) { runCatching { current.releaseEngine() } }
    }

    /**
     * Synchronous variant for [LexiForgeApp.onTerminate]: the close runs on
     * the caller's thread before the scope is cancelled, so it cannot be
     * dropped by the cancellation that follows (SW-j8: the old launch-then-
     * cancel raced and the close might never run). Only for process
     * teardown — a GGUF close can block on the native generation mutex,
     * which is why every other path uses the async [closeActive]. Note
     * onTerminate never runs on production Android; this is correctness,
     * not a user-facing fix.
     */
    fun closeActiveSync() {
        val retired = active
        active = null
        if (retired != null) {
            runCatching { retired.close() }
        }
    }
}

class LexiForgeApp : Application() {
    lateinit var lexiconRepo: LexiconRepository
    lateinit var studioDb: StudioDatabase
    lateinit var voiceInput: AndroidVoiceInputEngine
    lateinit var voiceOutput: AndroidVoiceOutputEngine
    lateinit var soundscape: SoundscapeManager
    lateinit var metronome: MetronomeEngine
    lateinit var orchestrator: AiOrchestrator
    lateinit var lexiconDownloadManager: LexiconDownloadManager

    /** PB-m6: the local health ring (crash/ANR/startup counts). Created first in onCreate, before StrictMode, so its prefs read is not flagged. */
    lateinit var healthRing: AppHealthRing

    val settings: AiSettings by lazy { AiSettings(this) }
    /** R6: connectivity observation (NET_CAPABILITY_VALIDATED); see [ConnectivityObserver]. */
    val connectivity: ConnectivityObserver by lazy { ConnectivityObserver(this, appScope) }
    /**
     * P9: measured on Dispatchers.IO, not Main. The inspection is launched
     * eagerly in [deviceSpecDeferred] in onCreate, so the /proc + sysfs
     * reads overlap the rest of startup (LexiconRepository, StudioDatabase,
     * Soundscape, voice engines); the first access below usually finds it
     * already complete. Main only ever waits for the result — the file I/O
     * itself never runs on Main, so the debug StrictMode policy is clean
     * here. The lazy keeps every consumer unchanged (initApp's registry +
     * provider build, SettingsSheet Apply via configureAi).
     */
    val deviceSpec: DeviceSpec by lazy { runBlocking { deviceSpecDeferred.await() } }
    /** The shared GGUF store (spec §2): one `.Sovereign_GGUFs` folder picked once by the user, shared by every Sovereign app. */
    val sharedGgufStore: SharedGgufStore by lazy { SharedGgufStore(this) }
    val modelDownloadManager: ModelDownloadManager by lazy {
        ModelDownloadManager(
            this,
            client = HttpClients.model(),
            sharedStore = sharedGgufStore,
            connectivityCheck = { connectivity.isOnlineNow() },
        )
    }
    /**
     * X-m16 Option B: constructed on Dispatchers.IO (see
     * [personaStoreDeferred]), never on Main. The persona file reads and
     * first-write seeding (mkdirs + up to three fsync'd atomic rewrites)
     * overlap the rest of startup; Main only waits for the result at the
     * first touch in `initApp`. Safe to overlap the startup sweep because
     * `sweepStaleTempFiles` no longer deletes persona temp files — that
     * concurrent deleter was the #198 failure (mid-`atomicWrite` move →
     * `NoSuchFileException` → `onCreate` throws on every fresh sandbox).
     */
    val personaStore: PersonaMemoryStore by lazy { runBlocking { personaStoreDeferred.await() } }
    /** BG-P1: thermal-headroom instrumentation for GGUF inference (polling + logging only, no shedding). */
    val thermalGuard: ThermalGuard by lazy {
        ThermalGuard(
            powerManager = getSystemService(POWER_SERVICE) as? PowerManager,
            onLog = { msg -> if (BuildConfig.DEBUG) Log.d("LexiForgeThermal", msg) },
        )
    }

    /** BG-P3: ADPF hint session for GGUF inference (API 31+; null below that). */
    val inferenceHintSession: InferenceHintSession? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(PerformanceHintManager::class.java)?.let { manager ->
                InferenceHintSession(
                    manager = manager,
                    onLog = { msg -> if (BuildConfig.DEBUG) Log.d("LexiForgeAdpf", msg) },
                )
            }
        } else {
            null
        }
    }

    private lateinit var fastPath: FastPathRouter
    private lateinit var tools: LexiconToolRegistry

    /**
     * R7 (L-m2): one-shot navigation events via [NavigationEventBus] — a
     * `Channel(BUFFERED)` whose [emit] result is checked at the call site.
     * See the bus class doc for why the flow is a Channel instead of the
     * SharedFlow the first attempt used (CI proved SharedFlow drops
     * no-collector emissions).
     */
    val navigationBus = NavigationEventBus()

    /** Kept for existing readers ([AiVoiceViewModel]); delegates to [navigationBus]. */
    val navigationEvents: Flow<NavigationEvent> = navigationBus.events

    /** One-shot voice errors (e.g. audio-focus denial) for the orb to display. */
    private val _voiceErrorEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val voiceErrorEvents: SharedFlow<String> = _voiceErrorEvents.asSharedFlow()

    private val _engineBusy = MutableStateFlow(false)
    val engineBusy: StateFlow<Boolean> = _engineBusy.asStateFlow()

    /** Set by the UI layer so [configureAi] can cancel an in-flight voice turn. */
    @Volatile
    var voiceTurnCanceller: (() -> Unit)? = null

    companion object {
        /** P1-m8, folded into PF-M1: onCreate budget, checked in debug only. */
        private const val STARTUP_ON_CREATE_BUDGET_MS = 100L
    }

    /** Application lifetime scope for fire-and-forget fast-path side effects (M9 pin). */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * P9: the device-spec measurement, started in onCreate (see
     * [deviceSpec]). A lateinit var, NOT a field initializer: the base
     * context is null until attach, so launching inspect() at construction
     * NPEs — under Robolectric that broke every
     * RuntimeEnvironment.getApplication() consumer (all 29 StudioDaoJvmTest
     * / StudioRoomJvmSpikeTest / StudioDeterminismTest failures on the
     * first P9 run, NPE at ContextWrapper). Assigned before initApp()
     * runs; the only deviceSpec consumers are initApp and configureAi,
     * both post-onCreate. On a real device the same race was a latent
     * startup crash, not just a test issue.
     */
    private lateinit var deviceSpecDeferred: Deferred<DeviceSpec>

    /**
     * X-m16 Option B: the persona store construction, started in onCreate
     * (see [personaStore]). Same lateinit rationale as [deviceSpecDeferred]:
     * assigned after attach, before `initApp()` touches the store; the only
     * consumers are post-onCreate (`initApp`, `configureAi`, tool registry),
     * all through the lazy await above.
     */
    private lateinit var personaStoreDeferred: Deferred<PersonaMemoryStore>

    private val providerSwapper = ProviderSwapper(appScope)

    override fun onCreate() {
        super.onCreate()
        // PB-m6: install the crash handler first — a crash anywhere in
        // startup must be counted. Created before StrictMode so the prefs
        // read is not flagged as main-thread disk I/O.
        healthRing = AppHealthRing(this)
        healthRing.installCrashHandler()
        // P9: start the device-spec measurement now, after attach (see
        // deviceSpecDeferred), so its /proc + sysfs reads overlap the
        // rest of startup.
        deviceSpecDeferred = appScope.async { DeviceSpecInspector(this@LexiForgeApp).inspect() }
        // X-m16 Option B: persona construction (mkdirs + reads + first-write
        // seeding fsyncs) runs on IO from here, overlapping the rest of
        // startup; the sweep below no longer deletes persona/*.tmp, so there
        // is no concurrent deleter (see sweepStaleTempFiles).
        personaStoreDeferred = appScope.async { PersonaMemoryStore(this@LexiForgeApp) }
        // R2 (closes X-M6): debug-only StrictMode, installed before any
        // startup work so the startup path itself is policed.
        if (BuildConfig.DEBUG) installStrictMode()
        val startedAt = SystemClock.elapsedRealtime()
        // PF-1 (PF-M1): the whole startup sequence as one trace slice, so
        // Perfetto shows where cold start actually goes.
        PerfTrace.section("LexiForge.startup.onCreate") {
            if (BuildConfig.DEBUG) {
                // R2: the known startup I/O (the persona/settings loads
                // awaited in this slice; their reads run on IO threads) is
                // allowlisted wholesale for the onCreate slice only. P9
                // moved the DeviceSpecInspector /proc + sysfs reads to
                // Dispatchers.IO, and the P9 DataStore half moved the
                // AiSettings disk I/O there too (load() is now a runBlocking
                // bridge over DataStore; the Main thread does no disk I/O
                // in it), so neither is in this list anymore. The policy
                // still guards everything after onCreate; shipping a policy
                // that logs on every launch would train everyone to ignore
                // it.
                // allowThreadDiskReads returns the pre-allow policy;
                // restoring it once restores both flags.
                val savedPolicy = StrictMode.allowThreadDiskReads()
                StrictMode.allowThreadDiskWrites()
                try {
                    initApp()
                } finally {
                    StrictMode.setThreadPolicy(savedPolicy)
                }
            } else {
                initApp()
            }
        }
        val elapsedMs = SystemClock.elapsedRealtime() - startedAt
        // PB-m6: persist the startup timing (count, last, max) — the
        // debug log below is the visible half; the ring is the record.
        healthRing.recordStartup(elapsedMs)
        // P1-m8, folded into PF-M1: the slice above is the measurement; this
        // debug-only log makes an overrun visible in logcat with no profiler.
        if (BuildConfig.DEBUG && elapsedMs > STARTUP_ON_CREATE_BUDGET_MS) {
            Log.w("LexiForgeStartup", "onCreate took ${elapsedMs}ms (budget ${STARTUP_ON_CREATE_BUDGET_MS}ms)")
        }
        installThermalListener()
        // PB-m6: ANR watchdog (skipped under Robolectric — a paused test
        // looper would false-positive every second).
        healthRing.startAnrWatchdogIfAllowed()
    }

    /**
     * PF-9: thermal listener (instrumentation only). Logs every thermal
     * status change so a tok/s dip can be paired with a thermal cause;
     * no shedding here — that ladder is BG-P1's, behind the LA-P8
     * threshold run. API 29+ only (addThermalStatusListener); older
     * devices simply get no listener. Never crashes startup: any
     * registration failure is swallowed, like the rest of the
     * best-effort telemetry in this class.
     */
    private fun installThermalListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val powerManager = getSystemService(PowerManager::class.java) ?: return
            // addThermalStatusListener(Executor, OnThermalStatusChangedListener)
            powerManager.addThermalStatusListener(
                mainExecutor,
                PowerManager.OnThermalStatusChangedListener { status ->
                    Log.d("LexiForgeThermal", "thermal status: ${ThermalStatusLog.describe(status)}")
                },
            )
        }
    }

    /** Startup wiring, split out so onCreate() can time it as one slice. */
    private fun initApp() {
        // D11 (global shared GGUF path, hardened status quo): recover a
        // persisted SAF grant whose stored URI was lost (e.g. app data
        // was cleared) instead of re-prompting. Best-effort — never
        // crashes startup; a failed recovery just means the user re-picks
        // when they next open the model screen.
        runCatching { sharedGgufStore.recoverGrantIfNeeded() }
        // MC-8 (MC-m13) + BG-P6: sweep the bundled-seed temp once at startup,
        // before the repository can install a seed and before any manager
        // exists. Only that temp is swept here: the lexicon download temps
        // (`lexicon.db.gz.download` / `lexicon.db.download`) are swept by
        // LexiconDownloadManager's reattach pass with a keep-set of files
        // durable download rows still reference, so a reboot between
        // transport commit and install can no longer destroy a verified
        // download (device finding, BLU 12 Dec).
        LexiconDownloadManager.sweepBundledSeedTemp(filesDir)
        lexiconRepo = LexiconRepository(this)
        studioDb = StudioDatabase.getInstance(this)
        // DP-m9: record which SQLite the app is actually running —
        // FTS5/window-function behaviour is version-dependent, and the
        // bundled androidx.sqlite version is the only SQLite in the app,
        // so probing via Room's open helper answers it for the lexicon
        // path too. Best-effort: a failed probe must never stall startup.
        runCatching {
            studioDb.openHelper.readableDatabase
                .query("SELECT sqlite_version()", emptyArray<Any?>())
                .use { cursor ->
                    if (cursor.moveToFirst()) {
                        if (BuildConfig.DEBUG) Log.d("LexiForgeStartup", "SQLite ${cursor.getString(0)} (androidx.sqlite bundled)")
                    }
                }
        }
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
        lexiconDownloadManager = LexiconDownloadManager(
            this,
            lexiconRepo,
            client = HttpClients.lexicon(),
            connectivityCheck = { connectivity.isOnlineNow() },
        )

        // M9: one navigation callback shared by the LLM `open_word` tool and
        // the fast-path open intent, so there is a single navigation path.
        val onOpenWord: (String, NavigationTarget) -> Unit = { word, target ->
            // R7 (L-m2): a dropped navigation event is logged, never silent.
            if (!navigationBus.emit(word, target)) {
                Log.w("LexiForgeNav", "dropped navigation event (buffer full): $word -> $target")
            }
        }
        tools = LexiconToolRegistry(
            lexicon = lexiconRepo,
            studioDao = studioDb.studioDao(),
            voiceOutput = voiceOutput,
            onOpenWord = onOpenWord,
            etymologyBudgetChars = if (deviceSpec.recommendedNctx <= 1024) {
                LexiconToolRegistry.LITE_ETYMOLOGY_BUDGET_CHARS
            } else {
                LexiconToolRegistry.FULL_ETYMOLOGY_BUDGET_CHARS
            },
            personaStore = personaStore,
        )
        // M9: fast-path pin/open reuse the LLM tools' execution paths — pin
        // delegates to the registry's own `pin_to_mindmap` execute (same
        // StudioDao.pinWord call, same default map/branch), open reuses the
        // navigation callback above. No second pin or navigation path.
        fastPath = FastPathRouter(
            lexiconRepo,
            voiceOutput,
            personaStore,
            onPinWord = { word ->
                runCatching {
                    tools.execute(ToolCall("pin_to_mindmap", mapOf("word" to word)))
                    Unit
                }
            },
            onOpenWord = onOpenWord,
        )

        val config = settings.load()
        soundscape.setSfxEnabled(settings.isSfxEnabled())
        voiceOutput.setSoundItOutRate(config.soundItOutRate)
        configureAi(config)
    }

    /** Rebuilds the LLM provider live from persisted settings, no rebuild required. */
    fun configureAi(config: AiConfig) {
        // Stop any turn still running against the old provider, then swap the
        // reference immediately; the retired provider closes on IO (its GGUF
        // close can block on the native generation mutex).
        voiceTurnCanceller?.invoke()
        _engineBusy.value = false
        val provider = when (config.engineMode) {
            AiEngineMode.CLOUD_AI -> OpenAiCompatibleLlmProvider(
                baseUrl = config.baseUrl.ifBlank { "https://api.openai.com/v1" },
                model = config.model.ifBlank { "gpt-4o-mini" },
                apiKey = config.apiKey,
                // R1: derived from the shared pool — a Settings Apply rebuilds
                // the provider, never the connection pool.
                client = HttpClients.cloud(),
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
                sharedStore = sharedGgufStore,
                thermalGuard = thermalGuard,
                hintSession = inferenceHintSession,
            )
            AiEngineMode.OFFLINE_FAST_PATH -> StubOfflineLlmProvider()
        }
        providerSwapper.swapTo(provider)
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
            // R6: the cloud engine — and only the cloud engine — gets the
            // connectivity pre-flight and the turn deadline. The offline and
            // on-device engines are never gated by connectivity.
            connectivityCheck = if (config.engineMode == AiEngineMode.CLOUD_AI) {
                { connectivity.isOnlineNow() }
            } else {
                null
            },
        )
    }

    /** R2 (closes X-M6): debug-only StrictMode — thread policy catches Main-thread disk/network I/O, VM policy catches leaked closables and activity leaks. penaltyLog only: no penaltyDeath, so a violation is visible in logcat without crashing a debug session. */
    private fun installStrictMode() {
        StrictMode.setThreadPolicy(
            StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .penaltyLog()
                .build(),
        )
        StrictMode.setVmPolicy(
            StrictMode.VmPolicy.Builder()
                .detectLeakedClosableObjects()
                .detectActivityLeaks()
                .penaltyLog()
                .build(),
        )
    }

    /**
     * R2 (closes X-M2): release caches under memory pressure.
     *
     * - `TRIM_MEMORY_UI_HIDDEN` and above (the app is backgrounded): drop the
     *   cached lexicon handle + `cachedDailyPick` via [LexiconRepository.invalidate].
     *   The next query re-opens lazily. Off Main — invalidate() takes the
     *   repository write lock and must never block the main thread on a reader.
     * - Severe pressure only (`TRIM_MEMORY_BACKGROUND`+ or
     *   `TRIM_MEMORY_RUNNING_CRITICAL`): free the native GGUF engine via the
     *   swapper's async close. The next turn reloads it lazily
     *   (`jni.cpp` `ensure_engine` reloads when the model is null), so there
     *   is no user-visible regression beyond a slower next turn.
     *
     * Deliberately NOT on every `onStop`: releasing on every backgrounding
     * costs a full model reload on the next turn, and that tradeoff is
     * Glenn's call — see `docs/decisions/r2-gguf-release-on-background-spec-2026-12-06.md`.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // PF-4: meminfo logging — one line per trim event so a
        // before/after-backgrounding comparison is a logcat grep
        // (`adb logcat -s LexiForgeMemory`) instead of a fresh dumpsys
        // meminfo run. Log-only; the release half is R2 below.
        Log.d(
            "LexiForgeMemory",
            "onTrimMemory ${MemoryPressureLog.describeLevel(level)} " +
                MemoryPressureLog.snapshot(getSystemService(ActivityManager::class.java)),
        )
        if (!::lexiconRepo.isInitialized) return
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            appScope.launch { runCatching { lexiconRepo.invalidate() } }
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            // R2 (grill decision 12 Dec 2026): release the engine heap
            // WITHOUT retiring the provider — the next turn reloads lazily.
            // (Previously closeActive() retired it, silently killing onboard
            // AI until the next configureAi().)
            providerSwapper.releaseActiveEngine()
        }
    }

    /** R2: release the GGUF engine while backgrounded (see [ProviderSwapper.releaseActiveEngine]). */
    fun releaseEngineInBackground() = providerSwapper.releaseActiveEngine()

    override fun onTerminate() {
        // Synchronous close first: appScope.cancel() below would drop the
        // async closeActive() launch before it ever ran (SW-j8).
        providerSwapper.closeActiveSync()
        appScope.cancel()
        voiceInput.release()
        voiceOutput.release()
        metronome.release()
        soundscape.release()
        super.onTerminate()
    }
}

