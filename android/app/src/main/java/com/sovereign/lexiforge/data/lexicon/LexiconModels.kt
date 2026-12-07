// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon
import androidx.compose.runtime.Immutable

data class WordSense(
    val order: Int,
    val definition: String,
    val tags: List<String>,
    val example: String?,
)

data class MorphemePart(
    val form: String,
    val kind: String,
    val meaning: String?,
)

@Immutable
data class WordDossier(
    val id: WordId,
    val lemma: String,
    val pos: String,
    val ipa: String?,
    val syllableText: String?,
    val syllableCount: Int?,
    val stressPattern: String?,
    val firstEra: String?,
    val etymologySummary: String?,
    val senses: List<WordSense>,
    val morphemes: List<MorphemePart>,
    val doublets: List<String>,
)

enum class RhymeTier { PERFECT, TAIL, SLANT }

@Immutable
data class RhymeMatch(
    val wordId: WordId,
    val lemma: String,
    val syllableCount: Int?,
    val stressPattern: String?,
    val tier: RhymeTier,
)

@Immutable
data class OntologyNeighbor(
    val wordId: WordId,
    val lemma: String,
    val relation: String, // SYN, ANT, HYPER, HYPO, MERO
)

@Immutable
data class EtymologyNode(
    val id: EtymologyNodeId,
    val depth: Int,
    val relType: String,
    val langCode: String,
    val eraLabel: String,
    val lemma: String,
    val gloss: String?,
    val wordId: WordId?,
)
