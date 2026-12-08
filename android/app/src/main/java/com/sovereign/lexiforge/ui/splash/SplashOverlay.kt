// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.splash

import android.os.SystemClock
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.util.StartupTiming
import com.sovereign.lexiforge.R
import com.sovereign.lexiforge.ai.AiEngineMode
import com.sovereign.lexiforge.ai.GgufTier
import com.sovereign.lexiforge.ai.LocalGgufLlmProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sovereign.lexiforge.data.lexicon.LexiconDownloadState
import com.sovereign.lexiforge.data.lexicon.LexiconTier
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.ObsidianBg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Outcome of the splash readiness gate: lexicon (strict) + model for the configured mode. */
internal sealed interface SplashReadiness {
    data object Ready : SplashReadiness
    /** Valid but only the bundled starter seed: not "ready", yet exploration is allowed. */
    data class StarterSeed(
        val wordCount: Long,
        /** Non-null when the installed lexicon was quarantined and the seed restored (SW-J1/SW-k1). */
        val quarantineNotice: String? = null,
    ) : SplashReadiness
    data class Failed(val kind: FailureKind, val message: String) : SplashReadiness
}

internal enum class FailureKind { LEXICON, MODEL }

/**
 * Mode-aware model readiness, pure so it can be unit-tested without Android.
 * Returns null when the configured engine mode needs nothing more, otherwise
 * the user-facing reason the model side is not ready.
 *
 * - OFFLINE_FAST_PATH needs no model by design (deterministic offline commands).
 * - ONBOARD_GGUF needs a model the provider would actually pick: this reuses
 *   [LocalGgufLlmProvider.selectModelFile] so the gate agrees with turn time,
 *   including its smallest-installed fallback when nothing fits RAM.
 * - CLOUD_AI needs a saved API key; a blank key means every turn would fail.
 */
internal fun checkModelReadiness(
    mode: AiEngineMode,
    apiKey: String,
    apiKeyError: String?,
    installedModels: List<Pair<String, Long>>,
    selectedGgufFile: String?,
    maxTier: GgufTier,
): String? = when (mode) {
    AiEngineMode.OFFLINE_FAST_PATH -> null
    AiEngineMode.ONBOARD_GGUF -> {
        val selected = LocalGgufLlmProvider.selectModelFile(installedModels, selectedGgufFile, maxTier)
        if (selected == null) {
            "No on-device AI model is installed. Download your recommended GGUF in Settings, or switch back to Offline Commands."
        } else {
            null
        }
    }
    AiEngineMode.CLOUD_AI -> {
        if (apiKey.isBlank()) {
            apiKeyError
                ?: "No cloud API key is saved. Add one in Settings, or switch back to Offline Commands."
        } else {
            null
        }
    }
}

/**
 * Combined splash gate (audit M6 / m12 / m39).
 *
 * Lexicon: `isReady()` only proves the file opens (it copies the bundled asset
 * on first run), so the gate then runs the strict
 * [com.sovereign.lexiforge.data.lexicon.LexiconRepository.validateDatabaseFile]
 * check — `PRAGMA quick_check` + required tables + schema version + word
 * count — against the installed `lexicon.db`. A corrupt-but-openable DB no
 * longer passes the splash. The file name is the same one
 * `LexiconRepository.ensureOpen`/`replaceDatabase` install to; there is no
 * public accessor for it.
 *
 * Model: [checkModelReadiness] for the configured engine mode.
 *
 * TTS is deliberately NOT gated here: `AndroidVoiceOutputEngine.ttsReady` is
 * private and the `VoiceOutputEngine` interface exposes no readiness signal,
 * so no TTS check is observable from this file. Exposing one needs a small
 * accessor on the engine (follow-up, outside this PR's splash-only scope).
 * TTS not being ready at splash time is benign downstream — speech requests
 * queue until init and are dropped only if init failed.
 */
internal suspend fun checkSplashReadiness(app: LexiForgeApp): SplashReadiness {
    val lexiconError = withContext(Dispatchers.IO) {
        runCatching {
            check(app.lexiconRepo.isReady()) { "The offline lexicon could not be opened." }
            app.lexiconRepo.validateDatabaseFile(File(app.filesDir, "lexicon.db"))
        }.exceptionOrNull()?.message
    }
    if (lexiconError != null) {
        return SplashReadiness.Failed(FailureKind.LEXICON, lexiconError)
    }
    val config = app.settings.load()
    val installedModels = withContext(Dispatchers.IO) { app.modelDownloadManager.installedModels() }
    val modelError = checkModelReadiness(
        mode = config.engineMode,
        apiKey = config.apiKey,
        apiKeyError = app.settings.apiKeyError,
        installedModels = installedModels,
        selectedGgufFile = config.selectedGgufFile,
        maxTier = app.deviceSpec.tier,
    )
    if (modelError != null) {
        return SplashReadiness.Failed(FailureKind.MODEL, modelError)
    }
    val starterWords = withContext(Dispatchers.IO) { app.lexiconRepo.starterSeedWordCount() }
    return if (starterWords != null) {
        // SW-J1/SW-k1: if ensureOpen quarantined the installed lexicon on
        // this launch (or an earlier one left a .bad behind), carry the
        // notice into the splash instead of showing only the generic
        // starter-seed line — the user lost a download and must be told.
        // peek is a plain volatile read, so no IO context is needed.
        val quarantineNotice = app.lexiconRepo.peekQuarantineNotice()?.userMessage()
        SplashReadiness.StarterSeed(starterWords, quarantineNotice)
    } else {
        SplashReadiness.Ready
    }
}

/**
 * Obsidian title card shown until the offline lexicon is strictly validated
 * and the configured AI model is ready.
 *
 * On failure the splash is no longer a dead end (audit M6): Retry re-runs the
 * gate, Download fetches a fresh Slim lexicon in place (lexicon failures
 * only), Open Settings dismisses the splash into Settings, and Continue
 * anyway dismisses it into the app — Settings stays reachable from the gear
 * icon either way. Readiness state is [rememberSaveable] so a rotation keeps
 * the failure on screen instead of restarting from "Preparing…".
 */
@Composable
fun SplashOverlay(
    app: LexiForgeApp,
    onDone: () -> Unit,
    onOpenSettings: () -> Unit,
    // M22: fired the moment the readiness gate below produces a verdict
    // (Ready or Failed), so MainActivity's system-splash keep-condition
    // releases and the system splash hands off to this overlay. It fires
    // before the Ready fade below, so the overlay's own transition stays
    // visible instead of playing behind the system splash.
    onSplashGateEvaluated: () -> Unit,
    // GX-m10: system reduce-motion (ANIMATOR_DURATION_SCALE == 0) — the
    // Ready fade below is skipped outright.
    reduceMotion: Boolean = false,
) {
    var alpha by remember { mutableFloatStateOf(1f) }
    var ready by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var attempt by rememberSaveable { mutableIntStateOf(0) }
    var failureKind by rememberSaveable { mutableStateOf<String?>(null) }
    var failureMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var starterWords by rememberSaveable { mutableStateOf<Long?>(null) }
    var quarantineNotice by rememberSaveable { mutableStateOf<String?>(null) }
    // App-scoped download: survives this overlay leaving composition.
    val lexDownloadState by app.lexiconDownloadManager.state.collectAsStateWithLifecycle()
    val downloading = lexDownloadState is LexiconDownloadState.Downloading
    val downloadProgress = (lexDownloadState as? LexiconDownloadState.Downloading)?.progress ?: 0f
    val downloadError = (lexDownloadState as? LexiconDownloadState.Failed)?.message

    fun startLexiconDownload() {
        if (downloading || checking) return
        app.lexiconDownloadManager.downloadAsync(LexiconTier.SLIM)
    }

    LaunchedEffect(lexDownloadState) {
        if (lexDownloadState is LexiconDownloadState.Done) {
            app.lexiconDownloadManager.consumeDone()
            // A successful download is already strictly validated and swapped
            // in by the download manager, so re-running the gate should pass.
            attempt++
        }
    }

    LaunchedEffect(attempt) {
        checking = true
        // A previous failure stays visible while the re-check runs, so a
        // rotation does not flash "Preparing…" over a known failure.
        val result = checkSplashReadiness(app)
        // M22: the verdict is in — release the system splash now, on Ready
        // and on Failed alike. On failure this overlay shows Retry /
        // Download / Open Settings; the system splash must not hide it.
        onSplashGateEvaluated()
        when (result) {
            SplashReadiness.Ready, is SplashReadiness.StarterSeed -> {
                failed = false
                failureKind = null
                failureMessage = null
                starterWords = (result as? SplashReadiness.StarterSeed)?.wordCount
                quarantineNotice = (result as? SplashReadiness.StarterSeed)?.quarantineNotice
                ready = true
                checking = false
                delay(450L)
                // PF-6: measure the fade itself — the TTFD log in
                // MainActivity fires when the splash is gone; this line
                // separates fade cost from readiness-gate cost. GX-m13:
                // the fade is a critically-damped spring (no overshoot
                // past alpha 0), not the old fixed 420 ms tween. GX-m10:
                // with reduce-motion on there is no fade at all.
                if (reduceMotion) {
                    Log.d("LexiForgeStartup", "Splash fade: skipped (reduce motion)")
                } else {
                    val fadeStartMs = SystemClock.uptimeMillis()
                    Animatable(1f).animateTo(
                        0f,
                        animationSpec = spring(stiffness = 120f, dampingRatio = 1f),
                    ) { alpha = value }
                    Log.d(
                        "LexiForgeStartup",
                        "Splash fade: ${StartupTiming.elapsedMs(fadeStartMs, SystemClock.uptimeMillis())}ms (spring fade)",
                    )
                }
                onDone()
            }
            is SplashReadiness.Failed -> {
                failed = true
                failureKind = result.kind.name
                failureMessage = result.message
                quarantineNotice = null
                ready = false
                checking = false
            }
        }
    }

    Box(
        Modifier.fillMaxSize()
            .background(ObsidianBg)
            .alpha(alpha)
            // Modal scrim: consume taps so nothing behind the splash is reachable.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.TopCenter,
    ) {
        // Asset Pack 13 title art behind the splash content; the ObsidianBg
        // above stays as the base colour underneath it.
        Image(
            painter = painterResource(R.drawable.bg_splash_title),
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Column(
            // The supplied tree artwork reserves its dark upper area for the title.
            // Scroll on short/landscape screens so failure actions remain reachable.
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 32.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_lexiforge_emblem),
                contentDescription = "LexiForge crest",
                modifier = Modifier.size(96.dp),
            )
            Spacer(Modifier.height(18.dp))
            Text(
                "Sovereign LexiForge",
                color = LivingGold,
                style = MaterialTheme.typography.headlineSmall,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            if (failed) {
                Text(
                    failureMessage ?: "Could not initialize the offline lexicon. Check available storage and try again.",
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                if (failureKind == FailureKind.LEXICON.name) {
                    if (downloading) {
                        LinearProgressIndicator(progress = { downloadProgress }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Downloading Slim lexicon… ${(downloadProgress * 100).toInt()}%",
                            color = InkMuted,
                            fontSize = 13.sp,
                        )
                        // SW-j5: cancel the in-flight lexicon download.
                        TextButton(onClick = { app.lexiconDownloadManager.cancel() }) {
                            Text("Cancel", fontSize = 13.sp)
                        }
                    } else {
                        Button(
                            onClick = { startLexiconDownload() },
                            colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
                        ) {
                            Text("Download lexicon")
                        }
                    }
                    downloadError?.let { error ->
                        Spacer(Modifier.height(8.dp))
                        Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(16.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { attempt++ },
                        enabled = !checking && !downloading,
                    ) {
                        Text("Retry")
                    }
                    OutlinedButton(
                        onClick = onOpenSettings,
                        enabled = !downloading,
                    ) {
                        Text("Open Settings")
                    }
                }
                TextButton(onClick = onDone) {
                    Text("Continue anyway")
                }
            } else {
                // SW-J1/SW-k1: a quarantined download is not just "starter
                // lexicon ready" — say what was lost and offer the re-download
                // here, reusing the splash's existing download action.
                quarantineNotice?.takeIf { ready && starterWords != null }?.let { notice ->
                    Text(
                        notice,
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    if (downloading) {
                        LinearProgressIndicator(progress = { downloadProgress }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Downloading Slim lexicon… ${(downloadProgress * 100).toInt()}%",
                            color = InkMuted,
                            fontSize = 13.sp,
                        )
                    } else {
                        Button(
                            onClick = { startLexiconDownload() },
                            colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
                        ) {
                            Text("Re-download lexicon")
                        }
                    }
                    downloadError?.let { error ->
                        Spacer(Modifier.height(8.dp))
                        Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Text(
                    when {
                        ready && starterWords != null -> "Starter lexicon ready ($starterWords words) — full lexicon in Settings"
                        ready -> "Offline lexicon ready"
                        else -> "Preparing offline lexicon…"
                    },
                    color = InkMuted,
                    fontSize = 13.sp,
                )
            }
        }
    }
}
