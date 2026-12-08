// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.IconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModelProvider
import com.sovereign.lexiforge.ai.AiVoiceViewModel
import com.sovereign.lexiforge.util.StartupTiming
import com.sovereign.lexiforge.ai.NavigationTarget
import com.sovereign.lexiforge.ui.dossier.DossierViewModel
import com.sovereign.lexiforge.ui.dossier.WordDossierScreen
import com.sovereign.lexiforge.ui.etymology.EtymologyMapScreen
import com.sovereign.lexiforge.ui.etymology.EtymologyViewModel
import com.sovereign.lexiforge.ui.mindmap.MindMapStudioScreen
import com.sovereign.lexiforge.ui.mindmap.StudioViewModel
import com.sovereign.lexiforge.ui.settings.SettingsSheet
import com.sovereign.lexiforge.ui.splash.SplashOverlay
import com.sovereign.lexiforge.ui.theme.AppBackgroundTheme
import com.sovereign.lexiforge.ui.theme.ObsidianBg
import com.sovereign.lexiforge.ui.theme.SlantViolet
import com.sovereign.lexiforge.ui.theme.SlateSurface
import com.sovereign.lexiforge.ui.theme.SovereignLexiForgeTheme
import com.sovereign.lexiforge.ui.voice.VoiceOrbHalo
import com.sovereign.lexiforge.ui.voice.VoiceOrbOverlay
import com.sovereign.lexiforge.util.JankStatsTracker
import com.sovereign.lexiforge.util.WordValidation
import com.sovereign.lexiforge.util.isReduceMotionEnabled
import kotlinx.coroutines.flow.MutableStateFlow

enum class LexiTab(val label: String) {
    DOSSIER("Dossier"),
    ETYMOLOGY("Roots"),
    MINDMAP("Studio"),
}

class MainActivity : ComponentActivity() {
    private lateinit var voiceVm: AiVoiceViewModel
    private lateinit var dossierVm: DossierViewModel
    private lateinit var etymologyVm: EtymologyViewModel
    private lateinit var studioVm: StudioViewModel

    // M22: released when the real readiness gate in SplashOverlay
    // (checkSplashReadiness: strict lexicon validation + model readiness)
    // produces a verdict. The system splash's keep-condition reads this.
    private val splashGateDone = MutableStateFlow(false)

    // GX-P1: JankStats + FrameMetrics telemetry for the Mind Map / Root Map
    // gesture paths (G1-1, G1-3). Owned by the activity, attached to its
    // window in onCreate; never crashes the app if attach fails.
    private val jankTracker = JankStatsTracker()

    private val requestRecordAudio = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) voiceVm.startListening() else voiceVm.onPermissionDenied()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // M22: Android 12+ SplashScreen API, before super.onCreate() per the
        // Jetpack Compose handbook. The system splash holds until the real
        // readiness gate in SplashOverlay produces a verdict (Ready OR
        // Failed) — never a fixed delay. It must release on failure too:
        // on failure the overlay shows Retry / Download / Open Settings, and
        // holding the system splash past the verdict would hide that path.
        // The custom overlay, its gate, and its failure path are untouched;
        // the system splash simply hands off to them.
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { !splashGateDone.value }
        // Splash (P6 layers 1 + 2): the manifest puts MainActivity on the
        // Splash theme so the system splash and the cold-start window show
        // the crest on ObsidianBg. installSplashScreen() above already
        // captured that theme's splash config, so switch to the app theme
        // here — before super.onCreate(), so the first composed frame is
        // already themed — and before setContent().
        setTheme(R.style.Theme_SovereignLexiForge)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as LexiForgeApp
        val provider = ViewModelProvider(this)
        voiceVm = provider[AiVoiceViewModel::class.java]
        dossierVm = provider[DossierViewModel::class.java]
        etymologyVm = provider[EtymologyViewModel::class.java]
        studioVm = provider[StudioViewModel::class.java]
        // Allows deterministic deep-links / adb verification: --es word vigilant
        // P4: only on a fresh launch. After process death the restored dossier
        // word (SavedStateHandle) wins; a stale intent extra must not clobber
        // it — and on rotation the extra would re-fire too.
        // SE-m10: this activity is exported, so the extra comes from any app
        // and is validated here, at the boundary — a single word only
        // (WordValidation). Anything else (a sentence, markup, an overlong
        // string) is ignored rather than handed to the dossier.
        if (savedInstanceState == null) {
            intent.getStringExtra("word")?.trim()
                ?.takeIf { it.isNotBlank() && WordValidation.isSingleWord(it) }
                ?.let { dossierVm.selectWord(it) }
        }
        setContent {
            SovereignLexiForgeTheme {
                LexiForgeRoot(
                    app,
                    voiceVm,
                    dossierVm,
                    etymologyVm,
                    studioVm,
                    ::onVoiceListenRequested,
                    onSplashGateEvaluated = { splashGateDone.value = true },
                    // GX-P1: tag frames with the active tab; GX-m5 removes
                    // the previous tag before writing the new one.
                    onTabChanged = { tab -> jankTracker.setScreen(tab.name) },
                    onGestureActive = jankTracker::markGestureActive,
                )
            }
        }
        // GX-P1: attach after setContent so window.decorView exists for the
        // PerformanceMetricsState holder.
        jankTracker.attach(window)
        // SE-m3 + SE-m7: window hardening (see applyWindowHardening).
        applyWindowHardening(window, findViewById(android.R.id.content))
    }

    // GX-P1 (GX-m2): the missing onResume half of the tracking toggle —
    // the book's isTrackingEnabled pattern had no onResume to attach to.
    override fun onResume() {
        super.onResume()
        jankTracker.setTrackingEnabled(true)
    }

    override fun onPause() {
        // GX-P1: stop tracking and log the one-line session summary
        // (p95/p99/jank count at the panel-rate budget) to logcat.
        jankTracker.setTrackingEnabled(false)
        jankTracker.report()
        (application as LexiForgeApp).metronome.stop()
        if (::voiceVm.isInitialized) {
            voiceVm.stopAll()
        } else {
            (application as? LexiForgeApp)?.let { app ->
                app.voiceInput.stopListening()
                app.voiceOutput.stop()
            }
        }
        super.onPause()
    }

    override fun onDestroy() {
        jankTracker.detach()
        super.onDestroy()
    }

    private fun onVoiceListenRequested() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            voiceVm.startListening()
        } else {
            requestRecordAudio.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

/**
 * SE-m3 + SE-m7: window hardening for MainActivity, extracted so it is
 * unit-testable without launching the activity.
 *
 * - SE-m3 FLAG_SECURE: the window's content must not appear in screenshots,
 *   screen recordings, or the Recents thumbnail — the app holds personal
 *   voice/lexicon data.
 * - SE-m7 tapjacking: [View.setFilterTouchesWhenObscured] on the content
 *   view drops touches while another window (an overlay) covers the app;
 *   the decor view checks the flag on its child, so one flag covers the
 *   whole Compose hierarchy beneath it.
 */
internal fun applyWindowHardening(window: Window, contentView: View?) {
    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    contentView?.filterTouchesWhenObscured = true
}

@Composable
fun LexiForgeRoot(
    app: LexiForgeApp,
    voiceVm: AiVoiceViewModel,
    dossierVm: DossierViewModel,
    etymologyVm: EtymologyViewModel,
    studioVm: StudioViewModel,
    onListen: () -> Unit,
    // M22: fired when SplashOverlay's readiness gate produces a verdict, so
    // the system splash (installSplashScreen keep-condition) releases.
    onSplashGateEvaluated: () -> Unit,
    // GX-P1: frames are tagged with the active tab for JankStats buckets.
    onTabChanged: (LexiTab) -> Unit = {},
    // GX-P1: transform gestures tag frames "Gesture=active" while in progress.
    onGestureActive: () -> Unit = {},
) {
    // P4: chrome state is rememberSaveable so rotation and process death keep
    // the user's place (tab, open orb/settings, splash dismissed). LexiTab is
    // an enum, so the default saver stores it (Serializable). backgroundTheme
    // stays remember: it re-reads the persisted setting on recomposition.
    var activeTab by rememberSaveable { mutableStateOf(LexiTab.DOSSIER) }
    var voiceOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var showSplash by rememberSaveable { mutableStateOf(true) }
    // PF-6: TTFD is defined as process start -> splash gone. ReportDrawnWhen
    // tells the framework the first fully-drawn frame (used by `am start -W`
    // TotalTime and by Perfetto); the LaunchedEffect below logs the same
    // number for a logcat grep (see the runbook's TTFD section).
    ReportDrawnWhen { StartupTiming.isFullyDrawn(showSplash) }
    LaunchedEffect(showSplash) {
        if (!showSplash) {
            Log.d(
                "LexiForgeStartup",
                "TTFD: ${StartupTiming.elapsedMs(Process.getStartUptimeMillis(), SystemClock.uptimeMillis())}ms (splash hidden)",
            )
        }
    }
    // Asset Pack 13 background theme, persisted in AiSettings; the picker in
    // SettingsSheet saves it and reports back here so the paint updates.
    var backgroundTheme by remember { mutableStateOf(app.settings.loadBackgroundTheme()) }
    val voiceState by voiceVm.uiState.collectAsStateWithLifecycle()
    val dossierState by dossierVm.uiState.collectAsStateWithLifecycle()
    val speaking by app.voiceOutput.isSpeaking.collectAsStateWithLifecycle()
    val ttsError by app.voiceOutput.ttsError.collectAsStateWithLifecycle()

    // GX-m10: honour the system reduce-motion setting
    // (ANIMATOR_DURATION_SCALE == 0): the orb's decorative infinite
    // transitions stay static. Read once — a change needs an activity
    // restart to take effect. The flag is passed down to SplashOverlay
    // and EtymologyMapScreen so their decorative motion is gated too.
    val appContext = LocalContext.current
    val reduceMotion = remember(appContext) { appContext.isReduceMotionEnabled() }
    val (halo, ring) = rememberOrbMotion(reduceMotion)

    // GX-P1: tag JankStats frames with the active tab (fires on first
    // composition too, so the initial DOSSIER tab is tagged).
    LaunchedEffect(activeTab) {
        onTabChanged(activeTab)
    }

    // The lemma open on screen is the orb's "this word": "rhymes for this"
    // and "where does this come from" resolve against it.
    LaunchedEffect(dossierState.dossier?.lemma, dossierState.word) {
        voiceVm.setActiveWord(dossierState.dossier?.lemma ?: dossierState.word)
    }

    // Includes the asynchronously loaded Word of the Day on a cold launch.
    // The word key matters (M8): re-selecting the current lemma changes
    // `word` (selectWord) even when the lemma string does not, and that
    // re-select must re-assert the lemma over a Root Map diverged by an
    // explicit load(). The guard keeps mid-search states (word != lemma)
    // from clobbering an explicit Root Map selection.
    LaunchedEffect(dossierState.dossier?.lemma, dossierState.word) {
        if (dossierState.word.equals(dossierState.dossier?.lemma, ignoreCase = true)) {
            etymologyVm.syncActiveWord(dossierState.dossier?.lemma)
        }
        // m16: seed the Mind Map with the active word while it is empty.
        studioVm.syncActiveWord(dossierState.dossier?.lemma)
    }

    // Dismissing the orb must stop the mic and any in-flight turn, not just hide it.
    fun closeVoiceOrb() {
        voiceVm.stopAll()
        voiceOpen = false
    }

    // Lets LexiForgeApp.configureAi() cancel an active turn when the provider swaps.
    LaunchedEffect(voiceVm) {
        app.voiceTurnCanceller = { voiceVm.stopAll() }
    }
    DisposableEffect(voiceVm) {
        onDispose { app.voiceTurnCanceller = null }
    }

    val activity = LocalContext.current as? Activity

    // P4: after process death showSplash restores as false, so the overlay
    // never composes and its gate verdict never fires — release the system
    // splash here instead, or the installSplashScreen keep-condition would
    // hold it forever. Idempotent: onSplashGateEvaluated only sets a boolean.
    LaunchedEffect(showSplash) {
        if (!showSplash) {
            onSplashGateEvaluated()
            // GX-m1: the Compose content is up (opaque Scaffold) and the
            // splash is gone, so the opaque #0B0D12 windowBackground is a
            // redundant full-screen layer every frame. Clear it; the splash
            // theme's windowBackground still covers cold start.
            activity?.window?.setBackgroundDrawable(null)
        }
    }

    LaunchedEffect(Unit) {
        if (BuildConfig.DEBUG) {
            activity?.intent?.getStringExtra("ai_prompt")?.takeIf { it.isNotBlank() }?.let { prompt ->
                activity.intent?.removeExtra("ai_prompt")
                voiceOpen = true
                voiceVm.setActiveWord(dossierVm.uiState.value.dossier?.lemma ?: dossierVm.uiState.value.word)
                voiceVm.submitText(prompt)
            }
        }
    }

    // R7 (L-m1): one-shot navigation events are collected only while the
    // Activity is STARTED (Pack 5 §5.4: inside LaunchedEffect(lifecycleOwner)
    // with repeatOnLifecycle(STARTED)). The old plain `.collect` in
    // LaunchedEffect(Unit) kept running while backgrounded, so an event fired
    // while stopped triggered a dossier load + tab switch the user never saw,
    // and an event emitted across a rotation was delivered late after
    // re-composition.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            voiceVm.navigationEvents.collect { event ->
                dossierVm.selectWord(event.word, allowAutoRead = false)
                val toRoots = event.target == NavigationTarget.ROOT_MAP
                if (toRoots) etymologyVm.load(event.word)
                activeTab = if (toRoots) LexiTab.ETYMOLOGY else LexiTab.DOSSIER
                voiceOpen = false
            }
        }
    }

    // R7 (L-m3): Back dismisses the orb / settings first, while either is
    // open; Back on a bare tab still exits (unchanged). Sequenced after P4:
    // voiceOpen/settingsOpen are rememberSaveable, so the state Back closes
    // is the same state rotation restores. The orb path goes through
    // closeVoiceOrb() — stops the mic + any in-flight turn — the same path
    // as the orb's own dismiss button, not a bare flag clear. Splash is
    // deliberately excluded: Back during the splash gate must not dismiss
    // the gate that guards first paint. (Predictive-back animation needs the
    // manifest enableOnBackInvokedCallback flag, not added here; BackHandler
    // still works without it.)
    BackHandler(enabled = voiceOpen || settingsOpen) {
        if (voiceOpen) closeVoiceOrb() else settingsOpen = false
    }

    Scaffold(
        containerColor = ObsidianBg,
        bottomBar = {
            if (!showSplash) {
            NavigationBar(containerColor = SlateSurface) {
                // TQ-M9: stable hooks for the Compose UI test leg (QA-M14).
                // The androidTest + compose-test deps land with that leg;
                // the tags are added now so the leg has something to select.
                NavigationBarItem(
                    modifier = Modifier.testTag("nav_dossier"),
                    selected = activeTab == LexiTab.DOSSIER,
                    onClick = { activeTab = LexiTab.DOSSIER },
                    icon = { Icon(Icons.Rounded.Book, contentDescription = "Dossier") },
                    label = { Text("Dossier") },
                )
                NavigationBarItem(
                    modifier = Modifier.testTag("nav_etymology"),
                    selected = activeTab == LexiTab.ETYMOLOGY,
                    onClick = { activeTab = LexiTab.ETYMOLOGY },
                    icon = { Icon(Icons.Rounded.AccountTree, contentDescription = "Roots") },
                    label = { Text("Root Map") },
                )
                NavigationBarItem(
                    modifier = Modifier.testTag("nav_mindmap"),
                    selected = activeTab == LexiTab.MINDMAP,
                    onClick = { activeTab = LexiTab.MINDMAP },
                    icon = { Icon(Icons.Rounded.Hub, contentDescription = "Studio") },
                    label = { Text("Mind Map") },
                )
            }
            }
        },
        floatingActionButton = {
            if (!showSplash) {
            Box(contentAlignment = Alignment.Center) {
                // Q2: halo lives in ui/voice/ now (g2-2). Level/halo/ring are
                // lambdas read inside Draw only — no recomposition per frame.
                VoiceOrbHalo(
                    level = { voiceState.audioLevel },
                    halo = halo,
                    ring = ring,
                    isActive = { voiceState.isListening || speaking },
                    modifier = Modifier.size(78.dp),
                )
                FloatingActionButton(
                    modifier = Modifier.testTag("voice_orb_fab"),
                    onClick = { if (voiceOpen) closeVoiceOrb() else voiceOpen = true },
                    containerColor = SlantViolet,
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = "AI Voice Orb")
                }
            }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            // Selected background theme behind the tab content; PURE_OBSIDIAN
            // paints nothing and the Scaffold's ObsidianBg shows through.
            backgroundTheme.drawableRes?.let { res ->
                Image(
                    painter = painterResource(res),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Screen content starts below the reserved chrome strip.
            Box(modifier = Modifier.fillMaxSize().padding(top = 40.dp)) {
            when (activeTab) {
                LexiTab.DOSSIER -> WordDossierScreen(
                    vm = dossierVm,
                    onOpenRootMap = { word ->
                        etymologyVm.load(word)
                        activeTab = LexiTab.ETYMOLOGY
                    },
                    voiceOutput = app.voiceOutput,
                    soundscape = app.soundscape,
                    onOpenSettings = { settingsOpen = true },
                )
                LexiTab.ETYMOLOGY -> EtymologyMapScreen(
                    vm = etymologyVm,
                    studioVm = studioVm,
                    soundscape = app.soundscape,
                    onOpenDossier = { word ->
                        dossierVm.selectWord(word)
                        activeTab = LexiTab.DOSSIER
                    },
                    onGestureActive = onGestureActive,
                    reduceMotion = reduceMotion,
                )
                LexiTab.MINDMAP -> MindMapStudioScreen(
                    vm = studioVm,
                    soundscape = app.soundscape,
                    onSpeakText = { app.voiceOutput.speakCadence(it) },
                    onGestureActive = onGestureActive,
                )
            }
            }

            if (!showSplash) {
                Row(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                    IconButton(
                        modifier = Modifier.testTag("settings_button"),
                        onClick = { settingsOpen = true },
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Settings")
                    }
                }
            }

            if (voiceOpen && !showSplash) {
                VoiceOrbOverlay(
                    state = voiceState,
                    onListen = onListen,
                    onStop = voiceVm::stopListening,
                    onDismiss = { closeVoiceOrb() },
                    onWordPicked = {
                        dossierVm.selectWord(it)
                        activeTab = LexiTab.DOSSIER
                        voiceOpen = false
                    },
                    onHintPicked = { voiceVm.submitText(it) },
                    onOpenSettings = {
                        closeVoiceOrb()
                        settingsOpen = true
                    },
                    ttsError = ttsError,
                )
            }

            if (settingsOpen) {
                SettingsSheet(
                    app = app,
                    onDismiss = { settingsOpen = false },
                    onBackgroundThemeChanged = { backgroundTheme = it },
                )
            }

            if (showSplash) {
                SplashOverlay(
                    app = app,
                    onDone = { showSplash = false },
                    onOpenSettings = {
                        showSplash = false
                        settingsOpen = true
                    },
                    onSplashGateEvaluated = onSplashGateEvaluated,
                    reduceMotion = reduceMotion,
                )
            }
        }
    }
}

/**
 * GX-m13 + GX-m10: the orb's idle halo pulse and active ring, as lambdas
 * read inside Draw only (see VoiceOrbHalo) so the motion never
 * recomposes. Springs, not the fixed 1600/900 ms tweens — the third
 * spring site in the app (the etymology bloom pulse was the first). The
 * ring is critically damped (dampingRatio 1f): a spring overshoot would
 * push its alpha negative. With reduce-motion on, both values are static
 * and no infinite transition is created at all. The branch is stable:
 * reduceMotion is read once in the caller and never changes during the
 * activity lifetime.
 */
@Composable
private fun rememberOrbMotion(reduceMotion: Boolean): Pair<() -> Float, () -> Float> {
    if (reduceMotion) return { 1f } to { 0f }
    // GX-m13: springs, not the fixed 1600/900 ms tweens. infiniteRepeatable
    // only accepts duration-based specs, so a spring cannot be passed to
    // it — the oscillation is driven by Animatables looping between the
    // endpoints with spring specs instead. The ring is critically damped
    // (dampingRatio 1f): a spring overshoot would push its alpha negative.
    val haloAnim = remember { Animatable(0.55f) }
    val ringAnim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            haloAnim.animateTo(1f, spring(stiffness = 120f, dampingRatio = 0.7f))
            haloAnim.animateTo(0.55f, spring(stiffness = 120f, dampingRatio = 0.7f))
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            ringAnim.animateTo(1f, spring(stiffness = 300f, dampingRatio = 1f))
            ringAnim.snapTo(0f)
        }
    }
    return { haloAnim.value } to { ringAnim.value }
}
