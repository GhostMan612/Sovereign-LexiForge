package com.sovereign.lexiforge.ui.voice

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sovereign.lexiforge.ai.VoiceUiState
import com.sovereign.lexiforge.ui.theme.DoubletCoral
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.InkPrimary
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.SlantViolet
import com.sovereign.lexiforge.ui.theme.SlateSurface

@Composable
fun VoiceOrbOverlay(
    state: VoiceUiState,
    onListen: () -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
    onWordPicked: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = SlateSurface),
        border = BorderStroke(1.dp, SlantViolet),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("LexiForge Voice Orb", color = LivingGold)
            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = if (state.isListening) onStop else onListen) {
                    Text(if (state.isListening) "Stop" else "Speak")
                }
                OutlinedButton(onClick = onDismiss) { Text("Close") }
            }

            if (state.isGenerating) {
                Spacer(Modifier.height(6.dp))
                Text("Generating on-device…", color = LivingGold)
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
            if (state.error != null) {
                Spacer(Modifier.height(6.dp))
                Text(state.error, color = DoubletCoral)
            }
            if (state.requiresModelSetup) {
                OutlinedButton(onClick = onOpenSettings) { Text("Open Settings") }
            }

            Spacer(Modifier.height(10.dp))
            val chips = state.suggestedWords.ifEmpty { listOf("petrichor", "sorrow", "cordial") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chips.take(8).forEach { chip ->
                    AssistChip(onClick = { onWordPicked(chip) }, label = { Text(chip) })
                }
            }
        }
    }
}
