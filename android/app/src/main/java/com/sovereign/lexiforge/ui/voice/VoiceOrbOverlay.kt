// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.voice

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sovereign.lexiforge.ai.VoiceUiState
import com.sovereign.lexiforge.ui.theme.DoubletCoral
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.InkPrimary
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.SlantViolet
import com.sovereign.lexiforge.ui.theme.SlateSurface
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceOrbOverlay(
    state: VoiceUiState,
    onListen: () -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
    onWordPicked: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onHintPicked: (String) -> Unit = {},
    ttsError: String? = null,
) {
    // P5: the sealed VoiceUiState is resolved exhaustively here — the phase
    // locals drive the button / status / banner lines, while the turn
    // record (transcript / reply / tool events / suggestions) is shared by
    // every phase and is read from `state` directly below. No `else`: a
    // new variant breaks the build here.
    val isListening: Boolean
    val isGenerating: Boolean
    val isReconnecting: Boolean
    val errorMessage: String?
    val opensSettings: Boolean
    when (state) {
        is VoiceUiState.Idle -> {
            isListening = false; isGenerating = false; isReconnecting = false
            errorMessage = null; opensSettings = state.requiresModelSetup
        }
        is VoiceUiState.Listening -> {
            isListening = true; isGenerating = false; isReconnecting = state.isReconnecting
            errorMessage = null; opensSettings = false
        }
        is VoiceUiState.Generating -> {
            isListening = false; isGenerating = true; isReconnecting = false
            errorMessage = null; opensSettings = false
        }
        is VoiceUiState.Error -> {
            isListening = false; isGenerating = false; isReconnecting = false
            errorMessage = state.message
            opensSettings = state.opensSettings || state.requiresModelSetup
        }
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = SlateSurface),
        border = BorderStroke(1.dp, SlantViolet),
        shape = RoundedCornerShape(20.dp),
        // m45: cap the overlay and scroll it, so a long reply can no longer
        // push the word chips off-screen with no way to reach them.
        modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(max = 420.dp),
    ) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
            Text("LexiForge Voice Orb", color = LivingGold)
            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = if (isListening) onStop else onListen) {
                    Text(if (isListening) "Stop" else "Speak")
                }
                OutlinedButton(onClick = onDismiss) { Text("Close") }
            }

            if (isGenerating) {
                Spacer(Modifier.height(6.dp))
                Text("Generating on-device…", color = LivingGold)
            }
            if (isReconnecting) {
                Spacer(Modifier.height(6.dp))
                Text("Reconnecting…", color = LivingGold)
            }
            if (state.transcript.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text("Heard: ${state.transcript}", color = InkMuted)
            }
            if (state.reply.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(state.reply, color = InkPrimary)
            }
            if (state.toolEvents.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("Tools: ${state.toolEvents.joinToString(", ")}", color = InkMuted)
            }
            if (errorMessage != null) {
                Spacer(Modifier.height(6.dp))
                Text(errorMessage, color = DoubletCoral)
            }
            ttsError?.let { Spacer(Modifier.height(6.dp)); Text(it, color = DoubletCoral) }
            if (opensSettings) {
                OutlinedButton(onClick = onOpenSettings) { Text("Open Settings") }
            }

            // Chips come only from real tool results. Before any turn has run,
            // show starter hints (labeled as such); never hardcoded words.
            val uniqueChips = state.suggestedWords.distinctBy { it.lowercase(Locale.ROOT) }
            if (uniqueChips.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    uniqueChips.take(8).forEach { chip ->
                        AssistChip(
                            onClick = { onWordPicked(chip) },
                            label = { Text(chip, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            } else if (state.transcript.isBlank() && state.reply.isBlank() && state.toolEvents.isEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("Try asking:", color = InkMuted)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    STARTER_HINTS.forEach { hint ->
                        AssistChip(
                            onClick = { onHintPicked(hint) },
                            label = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
        }
    }
}

private val STARTER_HINTS = listOf(
    "What rhymes would go with this word?",
    "Where does this word come from?",
    "Define this word",
)
