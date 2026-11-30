package com.sovereign.lexiforge.ui.dossier

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sovereign.lexiforge.ui.theme.DoubletCoral
import com.sovereign.lexiforge.ui.theme.HairlineBorder
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.InkPrimary
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.ObsidianBg
import com.sovereign.lexiforge.ui.theme.OntologyEmerald
import com.sovereign.lexiforge.ui.theme.RhymeCyan
import com.sovereign.lexiforge.ui.theme.SlateSurface
import com.sovereign.lexiforge.voice.SoundscapeManager
import com.sovereign.lexiforge.voice.VoiceOutputEngine

private val RELATIONS = listOf("SYN", "ANT", "HYPER", "HYPO", "MERO")
private val EXPLORE_SEEDS = listOf("melancholy", "petrichor", "cordial", "fragile", "hollow", "nostalgia")

@Composable
fun WordDossierScreen(
    vm: DossierViewModel,
    onOpenRootMap: (String) -> Unit,
    voiceOutput: VoiceOutputEngine,
    soundscape: SoundscapeManager,
) {
    val state by vm.uiState.collectAsState()
    val activeSyl by voiceOutput.activeSyllableIndex.collectAsState()

    LaunchedEffect(state.dossier?.lemma) {
        if (state.dossier != null) soundscape.playWordOpen()
    }
    val syllables = state.dossier?.syllableText
        ?.split("·")
        ?.filter { it.isNotBlank() }
        ?: emptyList()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        OutlinedTextField(
            value = state.query,
            onValueChange = vm::onQueryChange,
            label = { Text("Search LexiForge (or reverse-describe)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(12.dp))
        if (state.isLoading) Text("Loading…", color = InkMuted, fontSize = 13.sp)
        state.error?.let { Text(it, color = DoubletCoral, fontSize = 13.sp) }

        if (state.dossier == null) {
            Spacer(Modifier.height(8.dp))
            Text("Explore the seed lexicon", color = LivingGold, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EXPLORE_SEEDS.forEach { seed ->
                    AssistChip(onClick = { vm.selectWord(seed) }, label = { Text(seed) })
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        state.dossier?.let { dossier ->
            Card(
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                border = BorderStroke(1.dp, HairlineBorder),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text(dossier.lemma.replaceFirstChar { it.uppercase() }, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = LivingGold)
                    Spacer(Modifier.height(8.dp))

                    // Pills come from hyphenation in lexicon.db; the highlight follows TTS playback.
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        syllables.forEachIndexed { index, syllable ->
                            val lit = index == activeSyl
                            Surface(
                                color = if (lit) LivingGold else ObsidianBg,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, if (lit) LivingGold else HairlineBorder),
                            ) {
                                Text(
                                    text = syllable,
                                    color = if (lit) ObsidianBg else InkPrimary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text(
                        "IPA: ${dossier.ipa ?: "—"}  •  Stress: ${dossier.stressPattern ?: "—"}  •  ${dossier.pos}",
                        color = InkMuted,
                        fontSize = 13.sp,
                    )
                    dossier.firstEra?.let { Text("First attested: $it", color = InkMuted, fontSize = 13.sp) }

                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { voiceOutput.speakNormal(dossier.lemma) },
                            colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
                        ) { Text("Pronounce") }
                        OutlinedButton(onClick = { voiceOutput.soundItOut(syllables) }) {
                            Text("Sound It Out", color = RhymeCyan)
                        }
                        OutlinedButton(onClick = { onOpenRootMap(dossier.lemma) }) {
                            Text("Root Map", color = LivingGold)
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Section("Etymology") {
                Text(dossier.etymologySummary ?: "No etymology summary in the local lexicon.", color = InkPrimary)
            }

            Spacer(Modifier.height(16.dp))
            Section("Meanings") {
                dossier.senses.forEach { sense ->
                    Text("${sense.order + 1}. ${sense.definition}", color = InkPrimary)
                    if (sense.tags.isNotEmpty()) Text(sense.tags.joinToString(" · "), color = InkMuted, fontSize = 12.sp)
                    sense.example?.let { Text("“$it”", color = InkMuted, fontSize = 12.sp) }
                    Spacer(Modifier.height(6.dp))
                }
            }

            Spacer(Modifier.height(16.dp))
            Section("Morphemes") {
                if (dossier.morphemes.isEmpty()) Text("No decomposition indexed.", color = InkMuted)
                else dossier.morphemes.forEach {
                    Text("${it.form} · ${it.kind} · ${it.meaning ?: "—"}", color = InkPrimary)
                }
            }

            Spacer(Modifier.height(16.dp))
            Section("Doublets") {
                WordChips(dossier.doublets, RhymeCyan, vm::selectWord)
            }

            Spacer(Modifier.height(16.dp))
            Section("Rhymes") {
                WordChips(state.rhymes.map { it.lemma }, RhymeCyan, vm::selectWord)
            }

            Spacer(Modifier.height(16.dp))
            Section("Ontology") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RELATIONS.forEach { relation ->
                        FilterChip(
                            selected = state.relation == relation,
                            onClick = { vm.setRelation(relation) },
                            label = { Text(relation) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                WordChips(state.ontology.map { it.lemma }, OntologyEmerald, vm::selectWord)
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Text(title, color = LivingGold, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    Spacer(Modifier.height(6.dp))
    content()
}

@Composable
private fun WordChips(words: List<String>, color: Color, onClick: (String) -> Unit) {
    if (words.isEmpty()) {
        Text("Nothing indexed yet.", color = InkMuted)
        return
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(words.take(24)) { word ->
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, color),
                onClick = { onClick(word) },
            ) {
                Text(word, color = color, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
    }
}
