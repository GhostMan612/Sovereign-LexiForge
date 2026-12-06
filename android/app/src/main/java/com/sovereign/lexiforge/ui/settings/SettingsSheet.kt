package com.sovereign.lexiforge.ui.settings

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.R
import com.sovereign.lexiforge.ai.AiEngineMode
import com.sovereign.lexiforge.ai.DeviceSpecInspector
import com.sovereign.lexiforge.ai.DownloadState
import com.sovereign.lexiforge.ai.GgufTier
import com.sovereign.lexiforge.ai.LocalGgufLlmProvider
import com.sovereign.lexiforge.ai.PersonaFile
import com.sovereign.lexiforge.ai.PersonaMemoryStore
import com.sovereign.lexiforge.data.lexicon.LexiconTier
import com.sovereign.lexiforge.ui.theme.AppBackgroundTheme
import com.sovereign.lexiforge.ui.theme.HairlineBorder
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.ObsidianBg
import com.sovereign.lexiforge.ui.components.ExpandableSectionCard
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
    // App-scoped download state: closing this sheet does not cancel the job.
    val lexDownloadState by app.lexiconDownloadManager.state.collectAsStateWithLifecycle()
    val downloading = lexDownloadState is com.sovereign.lexiforge.data.lexicon.LexiconDownloadState.Downloading
    val downloadingTier = (lexDownloadState as? com.sovereign.lexiforge.data.lexicon.LexiconDownloadState.Downloading)?.tier
    val progress = (lexDownloadState as? com.sovereign.lexiforge.data.lexicon.LexiconDownloadState.Downloading)?.progress ?: 0f
    val downloadError = (lexDownloadState as? com.sovereign.lexiforge.data.lexicon.LexiconDownloadState.Failed)?.message
    var config by remember { mutableStateOf(app.settings.load()) }
    var draftBaseUrl by remember { mutableStateOf(config.baseUrl) }
    var draftModel by remember { mutableStateOf(config.model) }
    var draftApiKey by remember { mutableStateOf(config.apiKey) }
    var settingsError by remember { mutableStateOf(app.settings.takeSettingsResetNotice() ?: app.settings.apiKeyError) }
    val ggufModels = remember { mutableStateListOf<Pair<String, Long>>() }
    val engineBusy by app.engineBusy.collectAsStateWithLifecycle()
    val sfxOn by app.soundscape.sfxEnabled.collectAsStateWithLifecycle()
    var autoReadOn by remember { mutableStateOf(app.settings.isAutoReadAfterSearchEnabled()) }
    val downloadState by app.modelDownloadManager.state.collectAsStateWithLifecycle()
    val spec = remember { app.deviceSpec }
    var selectedTier by remember {
        mutableStateOf(
            config.selectedGgufFile?.let { GgufTier.fromFileName(it) } ?: spec.tier,
        )
    }
    var selectedBackground by remember { mutableStateOf(app.settings.loadBackgroundTheme()) }
    var showFontLicenses by rememberSaveable { mutableStateOf(false) }

    fun refreshMeta() {
        scope.launch {
            meta = withContext(Dispatchers.IO) { app.lexiconRepo.readMeta() }
            quarantineNotice = withContext(Dispatchers.IO) {
                app.lexiconRepo.peekQuarantineNotice()?.userMessage()
            }
        }
    }

    LaunchedEffect(Unit) { refreshMeta() }
    LaunchedEffect(lexDownloadState) {
        if (lexDownloadState is com.sovereign.lexiforge.data.lexicon.LexiconDownloadState.Done) {
            app.lexiconDownloadManager.consumeDone()
            refreshMeta()
        }
    }
    LaunchedEffect(Unit, downloadState) {
        ggufModels.clear()
        ggufModels.addAll(LocalGgufLlmProvider(app).modelInfo())
        // A finished download becomes the selected model so the next turn uses it.
        val done = downloadState as? DownloadState.Done
        if (done != null) {
            app.settings.saveSelectedGgufFile(done.file.name)
            config = config.copy(selectedGgufFile = done.file.name)
            selectedTier = GgufTier.fromFileName(done.file.name) ?: selectedTier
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
                    }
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
                            AiEngineMode.ONBOARD_GGUF -> if (ggufModels.isEmpty()) {
                                "No model installed. Download your recommended GGUF in On-Device AI below."
                            } else {
                                "Detected: " + ggufModels.joinToString(", ") { (name, bytes) ->
                                    "$name (${"%.0f".format(bytes / 1_048_576f)} MB)"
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
                    Text("Recommended: ${spec.tier.label} — ${spec.tier.description}", color = LivingGold)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        GgufTier.entries.forEach { tier ->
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
                        onClick = { app.modelDownloadManager.download(selectedTier) },
                        enabled = downloadState !is DownloadState.Downloading,
                        colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
                    ) {
                        Text(
                            if (selectedTier == spec.tier) "Download Recommended Model"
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
                        is DownloadState.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error)
                        is DownloadState.Done -> Text("Installed ${state.file.name}", color = InkMuted)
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
                                    app.modelDownloadManager.delete(name)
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
                }
            }

            Spacer(Modifier.height(24.dp))
            }
        }
    }
    if (showFontLicenses) {
        FontLicensesDialog(onDismiss = { showFontLicenses = false })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MindAndSoulEditor(store: PersonaMemoryStore) {
    val saved by store.contents.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf(PersonaFile.SOUL) }
    val drafts = remember { mutableStateMapOf<PersonaFile, String>() }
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
                .onFailure { message = "Could not save ${kind.fileName}: ${it.message}" }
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
