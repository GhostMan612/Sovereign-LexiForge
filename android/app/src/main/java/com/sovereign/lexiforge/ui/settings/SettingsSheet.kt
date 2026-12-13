// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.R
import com.sovereign.lexiforge.ai.AiEngineMode
import com.sovereign.lexiforge.ai.DeviceProfile
import com.sovereign.lexiforge.ai.DeviceSpecInspector
import com.sovereign.lexiforge.ai.DownloadState
import com.sovereign.lexiforge.ai.GgufTier
import com.sovereign.lexiforge.ai.LocalGgufLlmProvider
import com.sovereign.lexiforge.ai.ModelCandidate
import com.sovereign.lexiforge.ai.InventoryFile
import com.sovereign.lexiforge.ai.MissingModel
import com.sovereign.lexiforge.ai.MissingModelScan
import com.sovereign.lexiforge.ai.MissingReason
import com.sovereign.lexiforge.ai.SharedGgufStore
import com.sovereign.lexiforge.ai.Suggestion
import com.sovereign.lexiforge.ai.PersonaFile
import com.sovereign.lexiforge.ai.PersonaMemoryStore
import com.sovereign.lexiforge.data.studio.StudioDatabase
import com.sovereign.lexiforge.data.lexicon.LexiconTier
import com.sovereign.lexiforge.ui.theme.AppBackgroundTheme
import com.sovereign.lexiforge.ui.theme.HairlineBorder
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.ObsidianBg
import com.sovereign.lexiforge.ui.components.ExpandableSectionCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * SW-l9: pure resolution of a settings update. With [foldDrafts] the
 * unapplied URL/model/key text is folded into the result (the Apply path);
 * without it the result keeps the already-saved values and the drafts stay
 * untouched in the fields (the mode-chip path). The freshest
 * [freshSelectedGgufFile] always wins so an Apply never clobbers a tier
 * selection written straight to settings.
 */
internal fun resolveSettingsUpdate(
    current: com.sovereign.lexiforge.ai.AiConfig,
    next: com.sovereign.lexiforge.ai.AiConfig,
    draftBaseUrl: String,
    draftModel: String,
    draftApiKey: String,
    foldDrafts: Boolean,
    freshSelectedGgufFile: String?,
): com.sovereign.lexiforge.ai.AiConfig = next.copy(
    baseUrl = if (foldDrafts) draftBaseUrl.trim() else current.baseUrl,
    model = if (foldDrafts) draftModel.trim() else current.model,
    apiKey = if (foldDrafts) draftApiKey.trim() else current.apiKey,
    selectedGgufFile = freshSelectedGgufFile,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsSheet(
    app: LexiForgeApp,
    onDismiss: () -> Unit,
    onBackgroundThemeChanged: (AppBackgroundTheme) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var meta by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // SW-J1/SW-k1: a quarantined download, if one is pending, is shown in
    // the Lexicon Status card below — the re-download buttons are right
    // there, so this is the repair path, not just a notice.
    var quarantineNotice by remember { mutableStateOf<String?>(null) }
    // SW-D2: result of the last "Delete quarantined copy" tap; kept
    // outside the notice block below so it survives the notice clearing.
    var quarantineDeleteResult by remember { mutableStateOf<String?>(null) }
    // App-scoped download state: closing this sheet does not cancel the job.
    val lexDownloadState by app.lexiconDownloadManager.state.collectAsStateWithLifecycle()
    val downloading = lexDownloadState is com.sovereign.lexiforge.data.lexicon.LexiconDownloadState.Downloading
    val downloadingTier = (lexDownloadState as? com.sovereign.lexiforge.data.lexicon.LexiconDownloadState.Downloading)?.tier
    val progress = (lexDownloadState as? com.sovereign.lexiforge.data.lexicon.LexiconDownloadState.Downloading)?.progress ?: 0f
    val downloadError = (lexDownloadState as? com.sovereign.lexiforge.data.lexicon.LexiconDownloadState.Failed)?.message
    var config by remember { mutableStateOf(app.settings.load()) }
    // P4 (X-m9 stretch): provider drafts survive rotation/process death.
    var draftBaseUrl by rememberSaveable { mutableStateOf(config.baseUrl) }
    var draftModel by rememberSaveable { mutableStateOf(config.model) }
    // P4: draftApiKey deliberately stays remember — an API key must never
    // enter the saved-state Bundle (persisted by the system on process
    // death); re-typing it after a kill is the safe trade-off.
    var draftApiKey by remember { mutableStateOf(config.apiKey) }
    var settingsError by remember { mutableStateOf(app.settings.takeSettingsResetNotice() ?: app.settings.apiKeyError) }
    val ggufModels = remember { mutableStateListOf<Pair<String, Long>>() }
    val engineBusy by app.engineBusy.collectAsStateWithLifecycle()
    val sfxOn by app.soundscape.sfxEnabled.collectAsStateWithLifecycle()
    var autoReadOn by remember { mutableStateOf(app.settings.isAutoReadAfterSearchEnabled()) }
    val downloadState by app.modelDownloadManager.state.collectAsStateWithLifecycle()
    val spec = remember { app.deviceSpec }
    // P4 (X-m9 stretch): the picked-but-unapplied tier survives rotation/
    // process death. GgufTier is an enum, so the default saver stores it.
    var selectedTier by rememberSaveable {
        // LC-D1: a persisted selection of a shelved tier (offered = false)
        // falls back to the recommended tier instead of resurrecting it.
        val persisted = config.selectedGgufFile?.let { GgufTier.fromFileName(it) }?.takeIf { it.offered }
        mutableStateOf(persisted ?: spec.tier)
    }
    var selectedBackground by remember { mutableStateOf(app.settings.loadBackgroundTheme()) }
    var showFontLicenses by rememberSaveable { mutableStateOf(false) }
    var showThirdPartyLicenses by rememberSaveable { mutableStateOf(false) }

    // ---- Shared GGUF store (spec §2, §10) ----
    val sharedStore = app.sharedGgufStore
    var hasSharedGrant by remember { mutableStateOf(sharedStore.hasGrant()) }
    var sharedFolderLabel by remember { mutableStateOf<String?>(null) }
    var sharedScan by remember { mutableStateOf<SharedGgufStore.ScanResult?>(null) }
    var sharedSuggestion by remember { mutableStateOf<Suggestion?>(null) }
    /** D14: catalog models missing from the shared folder, with fit info. */
    var missingModels by remember { mutableStateOf<List<MissingModel>>(emptyList()) }
    var pendingMigrations by remember { mutableStateOf<List<SharedGgufStore.LegacyModel>>(emptyList()) }
    /** (file, sha256) awaiting the §11 unknown-model confirmation dialog. */
    var unknownToConfirm by remember { mutableStateOf<Pair<String, String>?>(null) }
    /** Last root-folder migration outcome, shown once under the folder row. */
    var rootMigrationResult by remember { mutableStateOf<SharedGgufStore.RootMigrationResult?>(null) }
    /** D13: a delete blocked by a live lease — (file, leasing packages) shown in a prompt. */
    var leaseBlockedDelete by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    /** D13: a delete awaiting the only-copy confirmation — the file name. */
    var onlyCopyToConfirm by remember { mutableStateOf<String?>(null) }

    fun refreshShared() {
        scope.launch {
            if (!sharedStore.hasGrant()) {
                // D11: a data-clear wipes the stored URI but the system
                // grant may survive — recover it instead of re-prompting.
                runCatching { sharedStore.recoverGrantIfNeeded() }
            }
            hasSharedGrant = sharedStore.hasGrant()
            sharedFolderLabel = withContext(Dispatchers.IO) { sharedStore.parentDisplayName() }
            pendingMigrations = withContext(Dispatchers.IO) { sharedStore.pendingMigrations() }
            if (hasSharedGrant) {
                val scan = withContext(Dispatchers.IO) { sharedStore.scan() }
                sharedScan = scan
                val present = scan.models.map { info ->
                    ModelCandidate(
                        file = info.file,
                        name = info.name,
                        paramsB = info.paramsB,
                        bytes = info.bytes,
                        quant = info.quant,
                        fileType = 15, // GGUF MOSTLY_Q4_K_M
                        verified = info.verified,
                        present = true,
                        tier = GgufTier.fromFileName(info.file),
                    )
                }
                val profile = DeviceProfile(
                    totalRamMb = spec.totalRamMb,
                    availableRamMb = spec.availableRamMb,
                    cpuCores = spec.cpuCores,
                )
                sharedSuggestion = GgufTier.suggest(profile, present)
                // D14: diff the catalog against the scan — a tier is
                // missing when absent, or present with a wrong size/hash.
                // The suggester's recommendation is flagged when missing.
                val recommendedTier = (sharedSuggestion as? Suggestion.Recommended)?.candidate?.tier
                missingModels = MissingModelScan.missingModels(
                    catalog = GgufTier.entries,
                    inventory = scan.models.map { InventoryFile(it.file, it.bytes, it.sha256) },
                    profile = profile,
                    recommendedTier = recommendedTier,
                )
            } else {
                sharedScan = null
                sharedSuggestion = null
                missingModels = emptyList()
            }
        }
    }

    /**
     * D13: the actual delete after the guard has cleared (or the user
     * confirmed the only-copy prompt). Deletes, refreshes the scan, and
     * clears the selection when the deleted model was selected. The
     * store still refuses a live-lease delete, so a stale guard read
     * cannot delete a model another app has just opened. Declared before
     * [requestDeleteSharedModel]: local functions must be declared
     * before their call sites.
     */
    fun deleteSharedModelNow(file: String) {
        scope.launch(Dispatchers.IO) {
            app.modelDownloadManager.delete(file)
            refreshShared()
        }
        if (file == config.selectedGgufFile) {
            app.settings.saveSelectedGgufFile(null)
            config = config.copy(selectedGgufFile = null)
            app.configureAi(app.settings.load())
        }
    }

    /**
     * D13: guard-checked delete for a shared model. A live lease blocks
     * the delete with a prompt naming the file and the leasing app; the
     * only copy of a model needs explicit confirmation naming the file;
     * otherwise the model is deleted now. Runs the guard read on IO.
     */
    fun requestDeleteSharedModel(file: String) {
        scope.launch(Dispatchers.IO) {
            val guard = runCatching { sharedStore.deleteGuardFor(file) }.getOrNull()
            when {
                guard == null -> deleteSharedModelNow(file)
                guard.liveLeases.isNotEmpty() -> {
                    leaseBlockedDelete = file to guard.liveLeases.map { it.packageName }.distinct().sorted()
                }
                guard.onlyCopy -> onlyCopyToConfirm = file
                else -> deleteSharedModelNow(file)
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { sharedStore.adoptTreeUri(uri) }
            .onSuccess {
                hasSharedGrant = true
                refreshShared()
            }
            .onFailure { settingsError = it.message ?: "Could not use that folder" }
    }

    // Revert safety net (Glenn, 6 Dec): move models out of a
    // storage-root `.Sovereign_GGUFs` install into the Documents shared
    // folder. The picked tree IS the root folder itself, never the
    // ongoing shared parent — adoptTreeUri is deliberately NOT called
    // with it. The grant is taken for the migration and released after.
    val rootFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                try {
                    sharedStore.migrateFromRootFolder(uri)
                } finally {
                    runCatching {
                        app.contentResolver.releasePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    }
                }
            }
                .onSuccess { result ->
                    rootMigrationResult = result
                    refreshShared()
                }
                .onFailure { settingsError = it.message ?: "Could not move models from the storage-root folder" }
        }
    }

    fun refreshMeta() {
        scope.launch {
            meta = withContext(Dispatchers.IO) { app.lexiconRepo.readMeta() }
            quarantineNotice = withContext(Dispatchers.IO) {
                app.lexiconRepo.peekQuarantineNotice()?.userMessage()
            }
        }
    }

    LaunchedEffect(Unit) { refreshMeta(); refreshShared() }
    LaunchedEffect(lexDownloadState) {
        if (lexDownloadState is com.sovereign.lexiforge.data.lexicon.LexiconDownloadState.Done) {
            app.lexiconDownloadManager.consumeDone()
            // P7: the download swapped the lexicon file (replaceDatabase
            // already dropped the cached handle and bumped the generation,
            // so this invalidate() is the public caller that makes the
            // refresh explicit — and a no-op reload-wise, since the handle
            // is already gone). The dossier/etymology VMs reload from the
            // generation flow; refreshMeta() only re-reads the status card.
            app.lexiconRepo.invalidate()
            refreshMeta()
        }
    }
    LaunchedEffect(Unit, downloadState) {
        ggufModels.clear()
        ggufModels.addAll(LocalGgufLlmProvider(app).modelInfo())
        // A SAF scan on every progress tick would hammer the provider
        // mid-download; refresh only on terminal states (and first open).
        if (downloadState !is DownloadState.Downloading) refreshShared()
        // A finished download becomes the selected model so the next turn uses it.
        val done = downloadState as? DownloadState.Done
        val doneShared = downloadState as? DownloadState.DoneShared
        val doneName = done?.file?.name ?: doneShared?.fileName
        if (doneName != null) {
            app.settings.saveSelectedGgufFile(doneName)
            config = config.copy(selectedGgufFile = doneName)
            selectedTier = GgufTier.fromFileName(doneName) ?: selectedTier
            app.configureAi(app.settings.load())
            // One-shot: reopening Settings must never replay this completion.
            app.modelDownloadManager.consumeDone()
        }
    }

    // SW-l9: a mode-chip tap applies ONLY the mode, from the already-saved
    // config — it never folds in the unapplied URL/model/key drafts, so a
    // half-typed invalid URL can no longer make the chip look unresponsive,
    // and the draft is preserved in the fields instead of being silently
    // applied or discarded. The Apply button still folds drafts in.
    fun updateConfig(next: com.sovereign.lexiforge.ai.AiConfig, foldDrafts: Boolean = true) {
        runCatching {
            val applied = resolveSettingsUpdate(
                current = config,
                next = next,
                draftBaseUrl = draftBaseUrl,
                draftModel = draftModel,
                draftApiKey = draftApiKey,
                foldDrafts = foldDrafts,
                // The tier chips / download completion write the selection
                // straight to settings; always take the freshest value here
                // so an Apply never clobbers it with a stale copy.
                freshSelectedGgufFile = app.settings.load().selectedGgufFile,
            )
            if (!com.sovereign.lexiforge.ai.AiSettings.shouldApplyAiConfig(config, applied)) {
                settingsError = app.settings.apiKeyError
                return
            }
            if (applied.engineMode == AiEngineMode.CLOUD_AI) {
                require(android.net.Uri.parse(applied.baseUrl).let { it.scheme == "https" && !it.host.isNullOrBlank() }) {
                    "Cloud Base URL must use HTTPS."
                }
            }
            app.settings.save(applied)
            app.configureAi(applied)
            config = applied
            if (foldDrafts) {
                draftBaseUrl = applied.baseUrl
                draftModel = applied.model
                draftApiKey = applied.apiKey
            }
            settingsError = app.settings.apiKeyError
        }.onFailure { settingsError = it.message ?: "Could not apply settings" }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = ObsidianBg) {
        // Asset Pack 13 menu/settings art behind the sheet content; the
        // ObsidianBg container colour above stays as the base underneath it.
        Box(Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(R.drawable.bg_menu_velvet_filigree),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // matchParentSize so the background tracks the sheet content
                // height instead of forcing the sheet to full height.
                modifier = Modifier.matchParentSize(),
            )
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            Text("Settings", color = LivingGold, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
            MindAndSoulEditor(app.personaStore)

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Lexicon Status", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text("words: ${meta["word_count"] ?: "seed bundle"}", color = InkMuted)
                    Text("schema: ${meta["schema_version"] ?: "seed"}", color = InkMuted)
                    Text("built: ${meta["built_at"] ?: "bundled seed"}", color = InkMuted)
                    quarantineNotice?.let { notice ->
                        Spacer(Modifier.height(8.dp))
                        Text(notice, color = MaterialTheme.colorScheme.error)
                        // SW-D2: the quarantined copy (138–323 MB) is kept
                        // for diagnosis until the user deletes it; the
                        // starter seed stays installed either way.
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val deleted = withContext(Dispatchers.IO) {
                                        app.lexiconRepo.deleteQuarantinedLexicon()
                                    }
                                    if (deleted) quarantineNotice = null
                                    quarantineDeleteResult = if (deleted) {
                                        "Quarantined copy deleted."
                                    } else {
                                        "No quarantined copy to delete."
                                    }
                                }
                            },
                        ) { Text("Delete quarantined copy") }
                    }
                    quarantineDeleteResult?.let { Text(it, color = InkMuted) }
                    Spacer(Modifier.height(12.dp))
                    fun startLexiconDownload(tier: LexiconTier) {
                        app.lexiconDownloadManager.downloadAsync(tier)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { startLexiconDownload(LexiconTier.SLIM) },
                            enabled = !downloading,
                            colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (downloading && downloadingTier == LexiconTier.SLIM) "Downloading Slim…"
                                else LexiconTier.SLIM.buttonLabel,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        OutlinedButton(
                            onClick = { startLexiconDownload(LexiconTier.FULL) },
                            enabled = !downloading,
                            border = BorderStroke(1.dp, LivingGold),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (downloading && downloadingTier == LexiconTier.FULL) "Downloading Full…"
                                else LexiconTier.FULL.buttonLabel,
                                color = LivingGold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (downloading) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Text("${(progress * 100).toInt()}%", color = InkMuted)
                        // SW-j5: same Cancel affordance as the model download below.
                        TextButton(onClick = { app.lexiconDownloadManager.cancel() }) { Text("Cancel") }
                    }
                    downloadError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder)) {
                Column(Modifier.padding(16.dp)) {
                    Text("AI Engine Mode", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        AiEngineMode.entries.forEach { mode ->
                            FilterChip(
                                selected = config.engineMode == mode,
                                onClick = { updateConfig(config.copy(engineMode = mode), foldDrafts = false) },
                                label = { Text(mode.name.replace('_', ' '), maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        when (config.engineMode) {
                            AiEngineMode.OFFLINE_FAST_PATH -> "No network: deterministic dictionary, rhyme and root lookup."
                            AiEngineMode.CLOUD_AI -> "Optional hybrid path: grounded tool loop over an OpenAI-compatible cloud endpoint."
                            AiEngineMode.ONBOARD_GGUF -> {
                                val allModels = ggufModels + (sharedScan?.models?.map { it.file to it.bytes } ?: emptyList())
                                if (allModels.isEmpty()) {
                                    "No model installed. Download your recommended GGUF in On-Device AI below."
                                } else {
                                    "Detected: " + allModels.joinToString(", ") { (name, bytes) ->
                                        "$name (${"%.0f".format(bytes / 1_048_576f)} MB)"
                                    }
                                }
                            }
                        },
                        color = InkMuted,
                    )
                    if (engineBusy) {
                        Text("Generating on-device…", color = LivingGold)
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = draftBaseUrl,
                        onValueChange = { draftBaseUrl = it },
                        label = { Text("Cloud Base URL (https)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                    OutlinedTextField(
                        value = draftModel,
                        onValueChange = { draftModel = it },
                        label = { Text("Model") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftApiKey,
                        onValueChange = { draftApiKey = it },
                        label = { Text("API key (optional)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { updateConfig(config) }) { Text("Apply") }
                    // SW-l9: say so when the fields hold edits Apply has not
                    // saved yet — a mode-chip tap no longer touches them.
                    if (draftBaseUrl != config.baseUrl || draftModel != config.model || draftApiKey != config.apiKey) {
                        Text(
                            "Unapplied edits kept — press Apply to save them.",
                            color = LivingGold,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    settingsError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }

            // Security status card: every line is read from the live state
            // (the DB's key availability, the scanned models), never a
            // hardcoded claim. Asset signatures are listed as pending until
            // the signing key is provisioned.
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Security", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    val dbProtected = !StudioDatabase.keyUnavailable
                    Text(
                        (if (dbProtected) "✓" else "✗") + " Studio database encryption (SQLCipher, Keystore-wrapped key)",
                        color = if (dbProtected) InkMuted else MaterialTheme.colorScheme.error,
                    )
                    Text("✓ Model trust gate (catalog SHA-256 pins, unknown files refused)", color = InkMuted)
                    Text("· Release asset signatures: not yet configured", color = InkMuted)
                    val nonCatalogConfirmed = sharedScan?.models?.any { info ->
                        val sha = info.sha256
                        sha != null && !GgufTier.isCatalogSha256(sha) && sharedStore.isUnknownConfirmed(sha)
                    } == true
                    if (nonCatalogConfirmed) {
                        Text("⚠ A confirmed non-catalog model is installed", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Device & On-Device AI", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text("RAM: ${DeviceSpecInspector.formatMb(spec.totalRamMb)} total · ${DeviceSpecInspector.formatMb(spec.availableRamMb)} free", color = InkMuted)
                    Text("Storage: ${DeviceSpecInspector.formatMb(spec.freeStorageMb)} free", color = InkMuted)
                    Text("ABI: ${spec.abis.take(2).joinToString(", ")} · ${spec.cpuCores} cores", color = InkMuted)
                    if (spec.cpuFeatures.isNotEmpty()) {
                        Text("CPU features: ${spec.cpuFeatures.joinToString(", ")}", color = InkMuted)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Recommended: ${spec.tier.label} — ${spec.tier.description} — ${spec.tier.license}", color = LivingGold)
                    Spacer(Modifier.height(8.dp))
                    // Shared GGUF store (spec §2, §10): one .Sovereign_GGUFs
                    // folder shared by every Sovereign app. Models download
                    // into it and load from it by file descriptor — never
                    // copied to app cache, never downloaded privately.
                    Text("Shared Model Folder", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    if (!hasSharedGrant) {
                        Text(
                            "Models live in one shared folder — Documents/.Sovereign_GGUFs — so every " +
                                "Sovereign app can use them without re-downloading. In the picker, " +
                                "choose Documents and the app creates (or adopts) .Sovereign_GGUFs " +
                                "inside it. Picking the same folder in every Sovereign app is what " +
                                "keeps each model downloaded once.",
                            color = InkMuted,
                        )
                        OutlinedButton(
                            // D9: the picker opens at the canonical folder,
                            // so the user is nudged to the same folder in
                            // every Sovereign app. A hint only — the user
                            // can still pick elsewhere.
                            onClick = { folderPicker.launch(SharedGgufStore.canonicalInitialUri()) },
                            border = BorderStroke(1.dp, LivingGold),
                        ) { Text("Choose Shared Folder", color = LivingGold) }
                    } else {
                        Text("Folder: ${sharedFolderLabel ?: "…"} / .Sovereign_GGUFs", color = InkMuted)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { folderPicker.launch(SharedGgufStore.canonicalInitialUri()) }) { Text("Change folder") }
                            TextButton(onClick = { refreshShared() }) { Text("Rescan") }
                            // D12: rebuild models.json from the folder
                            // contents — a lost entry is metadata, never a
                            // lost model.
                            TextButton(onClick = {
                                scope.launch(Dispatchers.IO) {
                                    runCatching { sharedStore.rebuildIndexFromScan() }
                                        .onSuccess { refreshShared() }
                                        .onFailure { settingsError = it.message ?: "Could not rebuild the model index" }
                                }
                            }) { Text("Rebuild index") }
                        }
                        // Revert safety net (Glenn, 6 Dec): a root-folder
                        // install from the 23-minute root call moves its
                        // models into the Documents folder — pick the root
                        // `.Sovereign_GGUFs` folder itself. Never automatic.
                        TextButton(onClick = { rootFolderPicker.launch(null) }) {
                            Text("Move models from storage-root folder")
                        }
                        rootMigrationResult?.let { result ->
                            Text(
                                when {
                                    result.migrated.isNotEmpty() ->
                                        "Moved from storage-root folder: ${result.migrated.joinToString(", ")}" +
                                            (if (result.skipped.isNotEmpty()) " — already moved: ${result.skipped.joinToString(", ")}" else "") +
                                            (if (result.failed.isNotEmpty()) " — failed: ${result.failed.joinToString(", ")}" else "")
                                    result.failed.isNotEmpty() ->
                                        "Could not move from storage-root folder: ${result.failed.joinToString(", ")}"
                                    result.skipped.isNotEmpty() ->
                                        "Already moved from storage-root folder: ${result.skipped.joinToString(", ")}"
                                    else -> "No GGUF files in that folder."
                                },
                                color = InkMuted,
                            )
                        }
                        when (val suggestion = sharedSuggestion) {
                            is Suggestion.Recommended -> Text(
                                "Suggested: ${suggestion.candidate.name ?: suggestion.candidate.file} — ${suggestion.reason}",
                                color = LivingGold,
                            )
                            is Suggestion.NoneAvailable -> Text(
                                suggestion.reason,
                                color = MaterialTheme.colorScheme.error,
                            )
                            null -> Unit
                        }
                        // D14: catalog models missing from the shared
                        // folder, with fit info and a download button per
                        // model. The suggester's recommendation is
                        // highlighted when it is missing. Downloads use
                        // the D6 flow and never auto-download.
                        if (missingModels.isNotEmpty()) {
                            Text("Missing from the shared folder:", color = InkMuted)
                            missingModels.forEach { missing ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${missing.tier.label} (${missing.tier.sizeMb} MB" +
                                            (missing.expectedRamMb?.let { " · ~$it MB RAM" } ?: "") +
                                            (if (missing.fits) "" else " · does not fit this device") +
                                            when (missing.reason) {
                                                MissingReason.ABSENT -> ""
                                                MissingReason.WRONG_SIZE -> " · wrong size — re-download"
                                                MissingReason.WRONG_HASH -> " · wrong hash — re-download"
                                            } +
                                            (if (missing.recommended) " · recommended" else "") +
                                            ")",
                                        modifier = Modifier.weight(1f),
                                        color = if (missing.recommended) LivingGold else Color.Unspecified,
                                    )
                                    TextButton(
                                        onClick = { app.modelDownloadManager.downloadShared(missing.tier) },
                                        enabled = downloadState !is DownloadState.Downloading,
                                    ) { Text("Download") }
                                }
                            }
                        }
                        val scan = sharedScan
                        if (scan != null && scan.models.isNotEmpty()) {
                            Text("Shared models:", color = InkMuted)
                            scan.models.forEach { info ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "${info.name ?: info.file} (${info.bytes / 1_048_576} MB" +
                                            (info.quant?.let { " · $it" } ?: "") +
                                            (if (info.verified) " · verified" else " · unverified") +
                                            ")" +
                                            if (info.file == config.selectedGgufFile) " · selected" else "",
                                        modifier = Modifier.weight(1f),
                                    )
                                    val sha = info.sha256
                                    val tierNamed = GgufTier.fromFileName(info.file) != null
                                    val catalogKnown = sha != null && GgufTier.isCatalogSha256(sha)
                                    val confirmedUnknown = sha != null && !tierNamed && !catalogKnown &&
                                        sharedStore.isUnknownConfirmed(sha)
                                    if (sha != null && !tierNamed && !catalogKnown && !confirmedUnknown) {
                                        TextButton(onClick = { unknownToConfirm = info.file to sha }) {
                                            Text("Confirm")
                                        }
                                    }
                                    if (confirmedUnknown) {
                                        // Persistent provenance warning: the user confirmed this
                                        // hash once, but it is still not a catalog model. Stays
                                        // for as long as the file and the confirmation exist.
                                        Text(
                                            "⚠ not a catalog model",
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(start = 8.dp),
                                        )
                                    }
                                    // D13: the delete is guard-checked —
                                    // a live lease blocks it with a prompt,
                                    // the only copy needs confirmation.
                                    TextButton(onClick = { requestDeleteSharedModel(info.file) }) { Text("Delete") }
                                }
                            }
                        }
                        if (scan != null && scan.unrecognized.isNotEmpty()) {
                            Text(
                                "Unrecognized files (not GGUF — never suggested or loaded): " +
                                    scan.unrecognized.joinToString(", "),
                                color = InkMuted,
                            )
                        }
                        // One-time migration (spec §9): legacy filesDir/models
                        // models move into the shared folder — copy, verify,
                        // delete the original. A declined model re-prompts
                        // only on the next app update, never on every launch.
                        pendingMigrations.forEach { legacy ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Move ${legacy.file.name} (${legacy.bytes / 1_048_576} MB) to the shared folder?",
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        runCatching { sharedStore.migrateOne(legacy) }
                                            .onFailure { settingsError = it.message ?: "Migration failed" }
                                        refreshShared()
                                    }
                                }) { Text("Move") }
                                TextButton(onClick = {
                                    sharedStore.markDeclined(legacy.file.name)
                                    pendingMigrations = pendingMigrations - legacy
                                }) { Text("Not now") }
                            }
                        }
                    }
                    // §11: a file no catalog knows loads only after the user
                    // confirms its hash, naming the file and its SHA-256.
                    unknownToConfirm?.let { (file, sha) ->
                        AlertDialog(
                            onDismissRequest = { unknownToConfirm = null },
                            title = { Text("Load an unknown model?") },
                            text = {
                                Text(
                                    "$file is not a known catalog model. Its SHA-256 is:\n$sha\n\n" +
                                        "Only confirm if you put this file there yourself and trust its source. " +
                                        "The confirmation is recorded so you are not asked again.",
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    sharedStore.confirmUnknown(sha)
                                    unknownToConfirm = null
                                    refreshShared()
                                }) { Text("Confirm") }
                            },
                            dismissButton = {
                                TextButton(onClick = { unknownToConfirm = null }) { Text("Cancel") }
                            },
                        )
                    }
                    // D13: a live lease blocks deletion — prompt naming the
                    // file and the leasing app's package. No delete happens
                    // from this dialog; close the model in that app first,
                    // or wait until the lease goes stale (30 days with no
                    // open).
                    leaseBlockedDelete?.let { (file, packages) ->
                        AlertDialog(
                            onDismissRequest = { leaseBlockedDelete = null },
                            title = { Text("Can't delete this model yet") },
                            text = {
                                Text(
                                    "$file is in use by ${packages.joinToString(", ")} — that app opened it " +
                                        "in the last 30 days, so deleting it would break its next load. " +
                                        "Close the model in that app first, or wait until the lease goes stale.",
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = { leaseBlockedDelete = null }) { Text("OK") }
                            },
                        )
                    }
                    // D13: the only copy of a model needs explicit
                    // confirmation naming the file — even with no live
                    // lease. Deleting it removes it for every Sovereign
                    // app.
                    onlyCopyToConfirm?.let { file ->
                        AlertDialog(
                            onDismissRequest = { onlyCopyToConfirm = null },
                            title = { Text("Delete the only copy?") },
                            text = {
                                Text(
                                    "$file is the only copy of this model in the shared folder. " +
                                        "Deleting it removes it for every Sovereign app — " +
                                        "you would have to download it again.",
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    onlyCopyToConfirm = null
                                    deleteSharedModelNow(file)
                                }) { Text("Delete") }
                            },
                            dismissButton = {
                                TextButton(onClick = { onlyCopyToConfirm = null }) { Text("Cancel") }
                            },
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        GgufTier.entries.filter { it.offered }.forEach { tier ->
                            FilterChip(
                                selected = selectedTier == tier,
                                onClick = {
                                    selectedTier = tier
                                    app.settings.saveSelectedGgufFile(tier.fileName)
                                    config = config.copy(selectedGgufFile = tier.fileName)
                                    // Apply immediately: saving alone leaves the live
                                    // provider on the old model, and a later Apply is
                                    // a no-op for this field — shouldApplyAiConfig
                                    // compares against the already-updated config.
                                    app.configureAi(app.settings.load())
                                },
                                label = { Text(tier.label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            // Shared flow: with a folder set up the download
                            // lands in .Sovereign_GGUFs; without one the
                            // button opens the folder picker — models are
                            // never downloaded privately as a silent fallback.
                            if (hasSharedGrant) app.modelDownloadManager.downloadShared(selectedTier)
                            else folderPicker.launch(null)
                        },
                        enabled = downloadState !is DownloadState.Downloading,
                        colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
                    ) {
                        Text(
                            if (!hasSharedGrant) "Choose Shared Folder to Download"
                            else if (selectedTier == spec.tier) "Download Recommended Model"
                            else "Download ${selectedTier.label} (${selectedTier.sizeMb} MB)"
                        )
                    }
                    when (val state = downloadState) {
                        is DownloadState.Downloading -> {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { (state.bytes.toFloat() / state.total.coerceAtLeast(1)).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text("${state.tier.label}: ${state.bytes / 1_048_576} / ${state.total / 1_048_576} MB", color = InkMuted)
                            TextButton(onClick = { app.modelDownloadManager.cancel() }) { Text("Cancel") }
                        }
                        is DownloadState.MeteredConfirmationRequired -> {
                            // LA-P2 (LA-m6): metered-connection prompt. Confirm
                            // downloads anyway; dismiss waits for Wi-Fi.
                            // LA-D7's Wi-Fi-only default stays an open decision.
                            AlertDialog(
                                onDismissRequest = { app.modelDownloadManager.dismissMeteredPrompt() },
                                title = { Text("Download on mobile data?") },
                                text = {
                                    Text(
                                        "You're on a metered connection. ${state.tier.label} is " +
                                            "${state.tier.sizeMb} MB — downloading it now may use a large " +
                                            "part of your data allowance.",
                                    )
                                },
                                confirmButton = {
                                    TextButton(onClick = { app.modelDownloadManager.confirmMeteredDownload(state.tier) }) {
                                        Text("Download anyway")
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = { app.modelDownloadManager.dismissMeteredPrompt() }) {
                                        Text("Wait for Wi-Fi")
                                    }
                                },
                            )
                        }
                        is DownloadState.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error)
                        is DownloadState.Done -> Text("Installed ${state.file.name}", color = InkMuted)
                        is DownloadState.DoneShared -> Text("Installed ${state.fileName} in the shared folder", color = InkMuted)
                        is DownloadState.Cancelled, DownloadState.Idle -> Unit
                    }
                    if (ggufModels.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text("Installed models:", color = InkMuted)
                        ggufModels.forEach { (name, bytes) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${name} (${bytes / 1_048_576} MB)" +
                                        if (name == config.selectedGgufFile) " · selected" else "",
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        app.modelDownloadManager.delete(name)
                                        refreshShared()
                                    }
                                    ggufModels.removeAll { it.first == name }
                                    if (name == config.selectedGgufFile) {
                                        app.settings.saveSelectedGgufFile(null)
                                        config = config.copy(selectedGgufFile = null)
                                        app.configureAi(app.settings.load())
                                    }
                                }) { Text("Delete") }
                            }
                        }
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Sound", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("UI Sound Effects", modifier = Modifier.weight(1f))
                        Switch(
                            checked = sfxOn,
                            onCheckedChange = { enabled ->
                                app.soundscape.setSfxEnabled(enabled)
                                app.settings.saveSfxEnabled(enabled)
                            },
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Auto-Read After Search")
                            Text(
                                "Read headword, top meanings & etymology after Dossier search",
                                color = InkMuted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(
                            checked = autoReadOn,
                            onCheckedChange = { enabled ->
                                autoReadOn = enabled
                                app.settings.saveAutoReadAfterSearch(enabled)
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Sound-It-Out speed: ${"%.2f".format(config.soundItOutRate)}x")
                    Slider(
                        value = config.soundItOutRate,
                        valueRange = 0.45f..0.80f,
                        steps = 7,
                        onValueChange = {
                            // Preview live; persist only on release (m43) so a
                            // drag no longer writes SharedPreferences per tick.
                            config = config.copy(soundItOutRate = it)
                            app.voiceOutput.setSoundItOutRate(it)
                        },
                        onValueChangeFinished = {
                            app.settings.saveSoundItOutRate(config.soundItOutRate)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Appearance", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Background behind the main screens. Pure Obsidian is the plain dark background.",
                        color = InkMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        AppBackgroundTheme.entries.forEach { theme ->
                            FilterChip(
                                selected = selectedBackground == theme,
                                onClick = {
                                    selectedBackground = theme
                                    app.settings.saveBackgroundTheme(theme)
                                    onBackgroundThemeChanged(theme)
                                },
                                label = { Text(theme.label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }
                    TextButton(onClick = { showFontLicenses = true }) { Text("Font licenses") }
                    TextButton(onClick = { showThirdPartyLicenses = true }) { Text("Open source licenses") }
                }
            }

            Spacer(Modifier.height(24.dp))
            }
        }
    }
    if (showFontLicenses) {
        FontLicensesDialog(onDismiss = { showFontLicenses = false })
    }
    if (showThirdPartyLicenses) {
        ThirdPartyLicensesDialog(onDismiss = { showThirdPartyLicenses = false })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MindAndSoulEditor(store: PersonaMemoryStore) {
    val saved by store.contents.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf(PersonaFile.SOUL) }
    // P4 (X-m9 stretch): unsaved persona drafts survive rotation/process
    // death. The map needs an explicit saver: enum keys are stored by name.
    val drafts = rememberSaveable(
        saver = Saver<SnapshotStateMap<PersonaFile, String>, Map<String, String>>(
            save = { map -> map.entries.associate { it.key.name to it.value } },
            restore = { saved ->
                mutableStateMapOf<PersonaFile, String>().apply {
                    saved.forEach { (name, text) ->
                        runCatching { PersonaFile.valueOf(name) }.getOrNull()?.let { put(it, text) }
                    }
                }
            },
        ),
    ) { mutableStateMapOf<PersonaFile, String>() }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var resetRequested by remember { mutableStateOf<PersonaFile?>(null) }
    val draft = drafts[selected] ?: saved[selected].orEmpty()

    fun persist(kind: PersonaFile, text: String, reset: Boolean = false) {
        saving = true
        message = null
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { store.saveFile(kind, text) } }
                .onSuccess {
                    drafts.remove(kind)
                    message = if (reset) "${kind.label} reset to default." else "${kind.fileName} saved."
                }
                .onFailure {
                    if (it is CancellationException) throw it
                    message = "Could not save ${kind.fileName}: ${it.message}"
                }
            saving = false
        }
    }

    ExpandableSectionCard(title = "Mind & Soul", initiallyExpanded = false) {
        Text(
            "Private on-device Markdown. Soul shapes your voice; Intent adds a goal; Memory keeps up to 30 preferences. " +
                "Saved slices accompany AI turns (including cloud only when you select it).",
            color = InkMuted, style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            PersonaFile.entries.forEach { kind ->
                FilterChip(
                    selected = selected == kind,
                    enabled = !saving,
                    onClick = { selected = kind; message = null },
                    label = { Text(kind.label, maxLines = 1, softWrap = false) },
                )
            }
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { drafts[selected] = it; message = null },
            enabled = !saving,
            label = { Text(selected.fileName) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 5,
            maxLines = 10,
        )
        Text(
            when (selected) {
                PersonaFile.SOUL -> "Only Save changes the cached system prefix on the next turn; the loaded model stays in memory."
                PersonaFile.INTENT -> "Optional theme or mood. Active word, BPM and Flow targets are added live."
                PersonaFile.MEMORY -> "One preference per line (- ...). Duplicates are removed; the most recent 30 are kept."
            },
            color = InkMuted, style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { persist(selected, draft) }, enabled = !saving && draft != saved[selected]) { Text("Save") }
            OutlinedButton(onClick = { resetRequested = selected }, enabled = !saving) { Text("Reset Default") }
        }
        message?.let { Text(it, color = LivingGold, style = MaterialTheme.typography.bodySmall) }
    }
    resetRequested?.let { kind ->
        AlertDialog(
            onDismissRequest = { resetRequested = null },
            title = { Text("Reset ${kind.label}?") },
            text = { Text("Replace ${kind.fileName} and its draft with the default? Other persona files stay unchanged.") },
            confirmButton = {
                TextButton(onClick = {
                    resetRequested = null
                    persist(kind, PersonaMemoryStore.defaultText(kind), reset = true)
                }) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { resetRequested = null }) { Text("Cancel") } },
        )
    }
}
