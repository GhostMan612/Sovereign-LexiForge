package com.sovereign.lexiforge.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.sovereign.lexiforge.LexiForgeApp
import com.sovereign.lexiforge.ai.AiEngineMode
import com.sovereign.lexiforge.ai.LocalGgufLlmProvider
import com.sovereign.lexiforge.ui.theme.HairlineBorder
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.ObsidianBg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(app: LexiForgeApp, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var meta by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var progress by remember { mutableFloatStateOf(0f) }
    var downloading by remember { mutableStateOf(false) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var config by remember { mutableStateOf(app.settings.load()) }
    val ggufModels = remember { mutableStateListOf<Pair<String, Long>>() }
    val engineBusy by app.engineBusy.collectAsState()
    val sfxOn by app.soundscape.sfxEnabled.collectAsState()
    val bgmOn by app.soundscape.bgmEnabled.collectAsState()

    fun refreshMeta() {
        scope.launch {
            meta = withContext(Dispatchers.IO) { app.lexiconRepo.readMeta() }
        }
    }

    LaunchedEffect(Unit) { refreshMeta() }
    LaunchedEffect(config.engineMode) {
        ggufModels.clear()
        ggufModels.addAll(LocalGgufLlmProvider(app).modelInfo())
    }

    fun updateConfig(next: com.sovereign.lexiforge.ai.AiConfig) {
        config = next
        app.settings.save(next)
        app.voiceOutput.setSoundItOutRate(next.soundItOutRate)
        app.configureAi(next)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = ObsidianBg) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Settings", color = LivingGold, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Lexicon Status", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text("words: ${meta["word_count"] ?: "seed bundle"}", color = InkMuted)
                    Text("schema: ${meta["schema_version"] ?: "seed"}", color = InkMuted)
                    Text("built: ${meta["built_at"] ?: "bundled seed"}", color = InkMuted)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            downloading = true
                            downloadError = null
                            progress = 0f
                            scope.launch {
                                val result = app.lexiconDownloadManager.downloadFullLexicon { value ->
                                    scope.launch(Dispatchers.Main) { progress = value }
                                }
                                downloading = false
                                result.onSuccess {
                                    app.lexiconRepo.invalidate()
                                    refreshMeta()
                                }.onFailure { error ->
                                    downloadError = error.message ?: "download failed"
                                }
                            }
                        },
                        enabled = !downloading,
                        colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
                    ) { Text(if (downloading) "Downloading…" else "Download / Upgrade Full Lexicon") }
                    if (downloading) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Text("${(progress * 100).toInt()}%", color = InkMuted)
                    }
                    downloadError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder)) {
                Column(Modifier.padding(16.dp)) {
                    Text("AI Engine Mode", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AiEngineMode.entries.forEach { mode ->
                            FilterChip(
                                selected = config.engineMode == mode,
                                onClick = { updateConfig(config.copy(engineMode = mode)) },
                                label = { Text(mode.name.replace('_', ' ')) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        when (config.engineMode) {
                            AiEngineMode.OFFLINE_FAST_PATH -> "No network: deterministic dictionary, rhyme and root lookup."
                            AiEngineMode.CLOUD_AI -> "Optional hybrid path: grounded tool loop over an OpenAI-compatible cloud endpoint."
                            AiEngineMode.ONBOARD_GGUF -> if (ggufModels.isEmpty()) {
                                "No .gguf found in filesDir/models/."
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
                        value = config.baseUrl,
                        onValueChange = { updateConfig(config.copy(baseUrl = it)) },
                        label = { Text("Cloud Base URL (https)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                    OutlinedTextField(
                        value = config.model,
                        onValueChange = { updateConfig(config.copy(model = it)) },
                        label = { Text("Model") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = config.apiKey,
                        onValueChange = { updateConfig(config.copy(apiKey = it)) },
                        label = { Text("API key (optional)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = androidx.compose.foundation.BorderStroke(1.dp, HairlineBorder)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Audio Controls", color = LivingGold, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("SFX", modifier = Modifier.weight(1f))
                        Switch(checked = sfxOn, onCheckedChange = { app.soundscape.setSfxEnabled(it) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text("Ambient BGM", modifier = Modifier.weight(1f))
                        Switch(checked = bgmOn, onCheckedChange = { app.soundscape.setBgmEnabled(it) })
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Sound-It-Out speed: ${"%.2f".format(config.soundItOutRate)}x")
                    Slider(
                        value = config.soundItOutRate,
                        valueRange = 0.45f..0.80f,
                        steps = 7,
                        onValueChange = { updateConfig(config.copy(soundItOutRate = it)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}
