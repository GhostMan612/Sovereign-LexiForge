// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.dossier

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sovereign.lexiforge.R
import com.sovereign.lexiforge.data.lexicon.UnlinkedMention
import com.sovereign.lexiforge.ui.theme.DoubletCoral
import com.sovereign.lexiforge.ui.theme.HairlineBorder
import com.sovereign.lexiforge.ui.theme.InkMuted
import com.sovereign.lexiforge.ui.theme.InkPrimary
import com.sovereign.lexiforge.ui.theme.LexiMonoFamily
import com.sovereign.lexiforge.ui.theme.LivingGold
import com.sovereign.lexiforge.ui.theme.ObsidianBg
import com.sovereign.lexiforge.ui.theme.OntologyEmerald
import com.sovereign.lexiforge.ui.theme.RhymeCyan
import com.sovereign.lexiforge.ui.theme.SlateSurface
import com.sovereign.lexiforge.voice.SoundscapeManager
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import com.sovereign.lexiforge.ui.components.ExpandableSectionCard

private val RELATIONS = listOf("SYN", "ANT", "HYPER", "HYPO", "MERO")
private val EXPLORE_SEEDS = listOf("melancholy", "petrichor", "cordial", "fragile", "hollow", "nostalgia")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordDossierScreen(
    vm: DossierViewModel,
    onOpenRootMap: (String) -> Unit,
    voiceOutput: VoiceOutputEngine,
    soundscape: SoundscapeManager,
    onOpenSettings: () -> Unit = {},
) {
    val state by vm.uiState.collectAsStateWithLifecycle()
    // P5: the sealed UiState is resolved exhaustively here — Loading shows
    // the previous dossier under a "Loading…" line (and the transition art
    // only when there is no dossier yet), Ready shows its content, Error
    // shows its content plus the message banner. No `else`: a new variant
    // breaks the build here. The rest of the body reads the resolved
    // content, never the variants.
    // `when (val s = state)`: `state` is a delegated property, which
    // the compiler will not smart-cast — the fresh local `s` it is.
    val (content, showLoading, errorMessage) = when (val s = state) {
        is DossierViewModel.UiState.Loading -> Triple(s.content, true, null)
        is DossierViewModel.UiState.Ready -> Triple(s, false, null)
        is DossierViewModel.UiState.Error -> Triple(s.content, false, s.message)
    }
    val isSpeaking by voiceOutput.isSpeaking.collectAsStateWithLifecycle()
    var activeReadSection by remember(content.dossier?.lemma) { mutableStateOf<String?>(null) }
    // L3: the backlink filter dialog opens from the Linked references
    // section's filter button; dismissed state drops with the dialog.
    var showBacklinkFilterDialog by remember { mutableStateOf(false) }

    LaunchedEffect(isSpeaking) {
        if (!isSpeaking) activeReadSection = null
    }

    LaunchedEffect(content.dossier?.lemma) {
        if (content.dossier != null) soundscape.playWordOpen()
    }
    // Syllable pills come from hyphenation in lexicon.db. When a word has no
    // syllable data, fall back to the whole word so Sound It Out still speaks
    // it once instead of silently doing nothing.
    val syllables = content.dossier?.let { dossier ->
        dossier.syllableText?.split("·")?.filter { it.isNotBlank() }
            ?.ifEmpty { listOf(dossier.lemma) }
            ?: listOf(dossier.lemma)
    } ?: emptyList()
    val syllablesAreFallback = content.dossier?.syllableText.isNullOrBlank()

    // The initial load (Word of the Day on a cold launch, no dossier yet)
    // paints the Asset Pack 13 loading/transition art behind the content.
    // Later searches keep the previous dossier on screen, so they do not
    // flash this state.
    Box(Modifier.fillMaxSize()) {
        if (showLoading && content.dossier == null) {
            Image(
                painter = painterResource(R.drawable.bg_loading_transition),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp)),
        ) {
        OutlinedTextField(
            value = content.query,
            onValueChange = vm::onQueryChange,
            label = { Text("Search LexiForge (or reverse-describe)") },
            singleLine = true,
            trailingIcon = if (content.query.isNotEmpty()) {
                {
                    IconButton(onClick = vm::clearQuery) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            tint = InkMuted,
                        )
                    }
                }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(12.dp))
        if (showLoading) Text("Loading…", color = InkMuted, fontSize = 13.sp)
        // W5 summary-first: the dossier header is already on screen while
        // rhymes/ontology finish loading.
        if (content.companionsLoading) Text("Loading rhymes & related words…", color = InkMuted, fontSize = 13.sp)
        errorMessage?.let { Text(it, color = DoubletCoral, fontSize = 13.sp) }
        content.companionNote?.let { Text(it, color = LivingGold, fontSize = 13.sp) }
        content.ttsError?.let { Text(it, color = DoubletCoral, fontSize = 13.sp) }
        content.starterSeedWords?.let { words ->
            Card(
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                border = BorderStroke(1.dp, HairlineBorder),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp)) {
                    // SW-J1/SW-k1: a quarantined download is not just "starter
                    // lexicon" — say what was lost. "Open Settings" below is
                    // the re-download path (Slim/Full buttons live there).
                    content.quarantineNotice?.let { notice ->
                        Text(
                            notice,
                            color = DoubletCoral,
                            fontSize = 13.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(
                        "$words-word starter lexicon — Download Slim (175k) or Full (933k) in Settings",
                        color = LivingGold,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onOpenSettings) { Text("Open Settings") }
                        if (content.quarantineNotice != null) {
                            OutlinedButton(onClick = vm::dismissQuarantineNotice) { Text("Dismiss") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        if (content.dossier == null) {
            Spacer(Modifier.height(8.dp))
            if (content.reverseMatches.isNotEmpty()) {
                Text("No exact match — closest words:", color = LivingGold, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                WordChips(content.reverseMatches, RhymeCyan, vm::selectWord)
                Spacer(Modifier.height(12.dp))
            }
            ExploreSection(excludeWord = null, onSelect = vm::selectWord)
            Spacer(Modifier.height(12.dp))
        }

        content.dossier?.let { dossier ->
            Card(
                colors = CardDefaults.cardColors(containerColor = SlateSurface),
                border = BorderStroke(1.dp, HairlineBorder),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp)) {
                    if (content.query.isBlank() && content.isWordOfTheDay) {
                        Text(
                            text = "WORD OF THE DAY",
                            color = RhymeCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.2.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(dossier.lemma.replaceFirstChar { it.uppercase() }, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = LivingGold)
                    Spacer(Modifier.height(8.dp))

                    // Pills come from hyphenation in lexicon.db; the highlight follows TTS playback.
                    // The syllable index is collected inside SyllablePills so only
                    // the pill row recomposes per syllable, not the whole dossier.
                    SyllablePills(syllables = syllables, voiceOutput = voiceOutput)

                    Spacer(Modifier.height(10.dp))
                    Text(
                        "IPA: ${dossier.ipa ?: "—"}  •  Stress: ${dossier.stressPattern ?: "—"}  •  ${dossier.pos}",
                        color = InkMuted,
                        fontFamily = LexiMonoFamily,
                        fontSize = 13.sp,
                    )
                    dossier.firstEra?.let { Text("First attested: $it", color = InkMuted, fontSize = 13.sp) }

                    Spacer(Modifier.height(14.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Button(
                            onClick = { voiceOutput.speakNormal(dossier.lemma) },
                            colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
                        ) { Text("Pronounce", maxLines = 1, softWrap = false) }
                        OutlinedButton(
                            onClick = { voiceOutput.soundItOut(syllables) },
                            enabled = syllables.isNotEmpty(),
                        ) {
                            Text("Sound It Out", color = RhymeCyan, maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = { onOpenRootMap(dossier.lemma) }) {
                            Text("Root Map", color = LivingGold, maxLines = 1, softWrap = false)
                        }
                    }
                    if (syllablesAreFallback) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "No syllable data in this lexicon — sounding out the whole word.",
                            color = InkMuted,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            if (content.query.isBlank()) {
                Spacer(Modifier.height(14.dp))
                ExploreSection(excludeWord = dossier.lemma, onSelect = vm::selectWord)
            }

            // W5 offline badge (Wikipedia's offline Toast, adapted):
            // LexiForge dossiers are always served from the local lexicon,
            // so the badge names the lexicon build date instead of a
            // per-page save date.
            content.offlineSavedAt?.let { savedAt ->
                Spacer(Modifier.height(10.dp))
                Text("Saved offline · lexicon built $savedAt", color = InkMuted, fontSize = 12.sp)
            }

            // W6: the body sections render from the section model
            // (content.sections) — order, titles and anchors come from
            // buildDossierPage; the rich per-section content stays here.
            // The lead section (id 0) is the header card above, not a
            // body section. The "Read Etymology & Meanings" button sits
            // between the two listenable sections and the rest, so the
            // body renders in two passes.
            content.sections.filter { !it.isLead && it.anchor in setOf(DossierAnchors.ETYMOLOGY, DossierAnchors.MEANINGS) }.forEach { section ->
                Spacer(Modifier.height(16.dp))
                when (section.anchor) {
                    DossierAnchors.ETYMOLOGY -> Section(
                        title = section.title,
                        action = {
                            val readingEtymology = isSpeaking && activeReadSection == "etymology"
                            SectionListenAction(
                                isActive = readingEtymology,
                                enabled = !dossier.etymologySummary.isNullOrBlank(),
                                onClick = {
                                    if (readingEtymology) {
                                        voiceOutput.stop()
                                    } else {
                                        activeReadSection = "etymology"
                                        voiceOutput.speakCadence(DossierSpeechFormatter.formatEtymology(dossier))
                                    }
                                },
                            )
                        },
                    ) {
                        Text(dossier.etymologySummary ?: "No etymology summary in the local lexicon.", color = InkPrimary)
                        // OE-M5: the summary is Wiktionary's recorded
                        // etymology (via Kaikki) — a sourced claim, not a
                        // verified fact. Say so under the text instead of
                        // presenting it as settled.
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Source: English Wiktionary via Kaikki — recorded etymology, not a verified fact.",
                            color = InkMuted, fontSize = 12.sp,
                        )
                    }
                    DossierAnchors.MEANINGS -> Section(
                        title = section.title,
                        action = {
                            val readingMeanings = isSpeaking && activeReadSection == "meanings"
                            SectionListenAction(
                                isActive = readingMeanings,
                                enabled = dossier.senses.isNotEmpty(),
                                onClick = {
                                    if (readingMeanings) {
                                        voiceOutput.stop()
                                    } else {
                                        activeReadSection = "meanings"
                                        voiceOutput.speakCadence(DossierSpeechFormatter.formatMeanings(dossier, maxSenses = 3))
                                    }
                                },
                            )
                        },
                    ) {
                        dossier.senses.forEachIndexed { idx, sense ->
                            Text("${idx + 1}. ${sense.definition}", color = InkPrimary)
                            if (sense.tags.isNotEmpty()) Text(sense.tags.joinToString(" · "), color = InkMuted, fontSize = 12.sp)
                            sense.example?.let { Text("“$it”", color = InkMuted, fontSize = 12.sp) }
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                    else -> {}
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    if (isSpeaking) {
                        voiceOutput.stop()
                    } else {
                        activeReadSection = "overview"
                        voiceOutput.speakCadence(DossierSpeechFormatter.formatOverview(dossier, maxSenses = 3))
                    }
                },
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, if (isSpeaking) DoubletCoral else RhymeCyan),
            ) {
                Icon(
                    imageVector = if (isSpeaking) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = if (isSpeaking) DoubletCoral else RhymeCyan,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isSpeaking) "Stop Reading" else "Read Etymology & Meanings",
                    color = if (isSpeaking) DoubletCoral else RhymeCyan,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            // W6: the remaining body sections, same model-driven loop as
            // above (the Read button above splits the two passes).
            // L3: the two backlink slots are count-gated here, not in
            // buildDossierPage — the model always carries all nine fixed
            // slots, and this filter drops the backlink sections (and
            // their spacer) entirely when their list is empty, so a
            // zero-count word pays no section at all (§1.5).
            content.sections.filter { section ->
                !section.isLead && section.anchor !in setOf(DossierAnchors.ETYMOLOGY, DossierAnchors.MEANINGS) &&
                    !(section.anchor == DossierAnchors.LINKED_REFERENCES && content.linkedReferences.isEmpty()) &&
                    !(section.anchor == DossierAnchors.UNLINKED_MENTIONS && content.unlinkedMentions.isEmpty())
            }.forEach { section ->
                Spacer(Modifier.height(16.dp))
                when (section.anchor) {
                    DossierAnchors.MORPHEMES -> Section(section.title) {
                        if (dossier.morphemes.isEmpty()) Text("No decomposition indexed.", color = InkMuted)
                        else dossier.morphemes.forEach {
                            Text("${it.form} · ${it.kind} · ${it.meaning ?: "—"}", color = InkPrimary)
                        }
                    }
                    DossierAnchors.DOUBLETS -> Section(section.title) {
                        WordChips(dossier.doublets, RhymeCyan, vm::selectWord)
                    }
                    DossierAnchors.RHYMES -> Section(section.title) {
                        WordChips(content.rhymes.map { it.lemma }, RhymeCyan, vm::selectWord)
                    }
                    DossierAnchors.ONTOLOGY -> Section(section.title) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            RELATIONS.forEach { relation ->
                                FilterChip(
                                    selected = content.relation == relation,
                                    onClick = { vm.setRelation(relation) },
                                    label = { Text(relation, maxLines = 1, softWrap = false) },
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        WordChips(content.ontology.map { it.lemma }, OntologyEmerald, vm::selectWord)
                    }
                    DossierAnchors.LINKED_REFERENCES -> Section(
                        title = section.title,
                        action = {
                            BacklinkFilterAction(
                                state = content.backlinkFilter.state,
                                onClick = { showBacklinkFilterDialog = true },
                            )
                        },
                    ) {
                        WordChips(content.linkedReferences.map { it.lemma }, OntologyEmerald, vm::selectWord)
                    }
                    DossierAnchors.UNLINKED_MENTIONS -> Section(section.title) {
                        content.unlinkedMentions.forEach { mention ->
                            UnlinkedMentionRow(
                                mention = mention,
                                onLink = { vm.convertMentionToLink(mention) },
                            )
                        }
                    }
                    else -> {}
                }
            }

            // L3: the per-word backlink filter dialog, opened from the
            // Linked references filter button. Save wires to
            // vm.setBacklinkFilter, Clear to vm.clearBacklinkFilter.
            if (showBacklinkFilterDialog) {
                BacklinkFilterDialog(
                    initialInclude = content.backlinkFilter.include.joinToString(", "),
                    initialExclude = content.backlinkFilter.exclude.joinToString(", "),
                    onDismiss = { showBacklinkFilterDialog = false },
                    onSave = { include, exclude ->
                        showBacklinkFilterDialog = false
                        vm.setBacklinkFilter(include, exclude)
                    },
                    onClear = {
                        showBacklinkFilterDialog = false
                        vm.clearBacklinkFilter()
                    },
                )
            }
        }
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyllablePills(syllables: List<String>, voiceOutput: VoiceOutputEngine) {
    // Scoped collector: only this row recomposes as Sound It Out advances.
    val activeSyl by voiceOutput.activeSyllableIndex.collectAsStateWithLifecycle()
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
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
                    fontFamily = LexiMonoFamily,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExploreSection(excludeWord: String?, onSelect: (String) -> Unit) {
    val seeds = EXPLORE_SEEDS.filterNot { excludeWord != null && it.equals(excludeWord, ignoreCase = true) }
    Text("Explore", color = LivingGold, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    Spacer(Modifier.height(6.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        seeds.forEach { seed ->
            AssistChip(
                onClick = { onSelect(seed) },
                label = { Text(seed, maxLines = 1, softWrap = false) },
            )
        }
    }
}

@Composable
private fun Section(
    title: String,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    ExpandableSectionCard(title = title, action = action) {
        content()
    }
}

@Composable
private fun SectionListenAction(
    isActive: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val accent = if (isActive) DoubletCoral else RhymeCyan
    OutlinedButton(
        onClick = onClick,
        enabled = enabled || isActive,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, if (enabled || isActive) accent else HairlineBorder),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
        modifier = Modifier.height(30.dp),
    ) {
        Icon(
            imageVector = if (isActive) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp,
            contentDescription = null,
            tint = if (enabled || isActive) accent else InkMuted,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = if (isActive) "Stop" else "Listen",
            color = if (enabled || isActive) accent else InkMuted,
            fontSize = 12.sp,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** SW-l13: max chips rendered in one row; the rest are counted, not hidden. */
internal const val WORD_CHIP_CAP = 24

/** SW-l13: how many words past the rendered cap exist, for the "+N more" chip. */
internal fun wordChipOverflowCount(totalWords: Int, cap: Int = WORD_CHIP_CAP): Int =
    (totalWords - cap).coerceAtLeast(0)

@Composable
private fun WordChips(words: List<String>, color: Color, onClick: (String) -> Unit) {
    if (words.isEmpty()) {
        Text("Nothing indexed yet.", color = InkMuted)
        return
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // PF-m1: chips need stable keys — without them a dossier change
        // reuses the wrong chip's remembered state (scroll/ripple) for a
        // different word. The key is index-qualified: chip lemmas are not
        // guaranteed unique (rhymes/ontology lists can repeat a lemma).
        itemsIndexed(words.take(WORD_CHIP_CAP), key = { index, word -> "$index:$word" }) { _, word ->
            Surface(
                color = SlateSurface,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, color),
                onClick = { onClick(word) },
            ) {
                Text(word, color = color, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
        // SW-l13: the cap is visible now — a trailing chip names the hidden remainder.
        val overflow = wordChipOverflowCount(words.size)
        if (overflow > 0) {
            items(1) {
                Surface(
                    color = SlateSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, InkMuted),
                ) {
                    Text(
                        "+$overflow more",
                        color = InkMuted,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * L3: the colour-coded backlink filter button in the Linked references
 * header — same pill shape as [SectionListenAction]. NONE is the
 * default muted state; INCLUDE_ONLY / EXCLUDE_ONLY / BOTH each get a
 * distinct accent, so an active filter is visible at a glance (§1.4).
 */
@Composable
private fun BacklinkFilterAction(
    state: FilterState,
    onClick: () -> Unit,
) {
    val accent = when (state) {
        FilterState.NONE -> InkMuted
        FilterState.INCLUDE_ONLY -> RhymeCyan
        FilterState.EXCLUDE_ONLY -> DoubletCoral
        FilterState.BOTH -> LivingGold
    }
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, accent),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
        modifier = Modifier.height(30.dp),
    ) {
        Text(
            text = when (state) {
                FilterState.NONE -> "Filter"
                FilterState.INCLUDE_ONLY -> "Include"
                FilterState.EXCLUDE_ONLY -> "Exclude"
                FilterState.BOTH -> "Filtered"
            },
            color = accent,
            fontSize = 12.sp,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * L3: the per-word backlink filter dialog — include/exclude text
 * fields taking comma-separated lemmas, Save persisting via
 * [DossierViewModel.setBacklinkFilter] and Clear via
 * [DossierViewModel.clearBacklinkFilter]. The VM normalises the
 * lemmas (lowercase, dedupe, sort), so the fields take raw text.
 */
@Composable
private fun BacklinkFilterDialog(
    initialInclude: String,
    initialExclude: String,
    onDismiss: () -> Unit,
    onSave: (List<String>, List<String>) -> Unit,
    onClear: () -> Unit,
) {
    // Entered fresh each time the dialog opens (it leaves the
    // composition on dismiss, so remembered text never goes stale).
    var includeText by remember { mutableStateOf(initialInclude) }
    var excludeText by remember { mutableStateOf(initialExclude) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filter linked references", color = InkPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Only referrers whose references include every include lemma, and none of the exclude lemmas, are shown. Comma-separated lemmas.",
                    color = InkMuted,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = includeText,
                    onValueChange = { includeText = it },
                    label = { Text("Include lemmas") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = excludeText,
                    onValueChange = { excludeText = it },
                    label = { Text("Exclude lemmas") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        includeText.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                        excludeText.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = LivingGold, contentColor = ObsidianBg),
            ) { Text("Save") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onClear) { Text("Clear", color = DoubletCoral) }
                OutlinedButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/**
 * L3: one unlinked mention — the source lemma, the FTS5 snippet with
 * its `<b>…</b>` match markers rendered bold, and a one-tap Link
 * button that converts the mention into a user edge.
 */
@Composable
private fun UnlinkedMentionRow(
    mention: UnlinkedMention,
    onLink: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                mention.sourceLemma,
                color = InkPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
            )
            Text(
                snippetToAnnotated(mention.snippet),
                color = InkMuted,
                fontSize = 12.sp,
            )
        }
        OutlinedButton(
            onClick = onLink,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, OntologyEmerald),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
            modifier = Modifier.height(30.dp),
        ) {
            Text("Link", color = OntologyEmerald, fontSize = 12.sp, maxLines = 1, softWrap = false)
        }
    }
}

/**
 * L3: renders an FTS5 `snippet()` string, turning its `<b>…</b>` match
 * markers into bold spans and dropping the tags. Unbalanced input
 * degrades to plain text, never a crash — the snippet comes from the
 * database, so a stray marker must not break the row.
 */
private fun snippetToAnnotated(snippet: String): AnnotatedString {
    val builder = AnnotatedString.Builder()
    var rest = snippet
    while (true) {
        val open = rest.indexOf("<b>")
        if (open < 0) {
            builder.append(rest)
            break
        }
        builder.append(rest.substring(0, open))
        val close = rest.indexOf("</b>", open + 3)
        if (close < 0) {
            builder.append(rest.substring(open + 3))
            break
        }
        builder.pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = InkPrimary))
        builder.append(rest.substring(open + 3, close))
        builder.pop()
        rest = rest.substring(close + 4)
    }
    return builder.toAnnotatedString()
}
