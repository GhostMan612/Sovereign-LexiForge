// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ui.dossier

import com.sovereign.lexiforge.data.lexicon.WordDossier

/**
 * Formats WordDossier sections into clean, natural newline-delimited cadence lines
 * for VoiceOutputEngine.speakCadence().
 */
object DossierSpeechFormatter {
    private val RECONSTRUCTED_ASTERISK = Regex("""(?<=^|[\s(])\*(?=\S)""")
    private val MULTI_WHITESPACE = Regex("""\s+""")

    /** Strips reconstructed-form asterisks and collapses internal whitespace for crisp TTS delivery. */
    fun cleanForSpeech(raw: String): String =
        raw.replace(RECONSTRUCTED_ASTERISK, "")
            .replace(MULTI_WHITESPACE, " ")
            .trim()

    fun formatEtymology(dossier: WordDossier): String {
        val summary = dossier.etymologySummary?.let(::cleanForSpeech).orEmpty()
        return if (summary.isBlank()) {
            "No etymology summary indexed for ${dossier.lemma}."
        } else {
            "Etymology of ${dossier.lemma}.\n$summary"
        }
    }

    fun formatMeanings(dossier: WordDossier, maxSenses: Int = 3): String {
        val limit = maxSenses.coerceAtLeast(1)
        val senses = dossier.senses
            .map { cleanForSpeech(it.definition) }
            .filter { it.isNotBlank() }
            .take(limit)
        return when (senses.size) {
            0 -> "No meanings indexed for ${dossier.lemma}."
            1 -> "Meaning of ${dossier.lemma}.\n${senses.first()}"
            else -> buildString {
                append("Meanings of ${dossier.lemma}.")
                senses.forEachIndexed { idx, definition ->
                    append('\n')
                    append("${idx + 1}. $definition")
                }
            }
        }
    }

    /** Formats headword, top meanings (up to [maxSenses]), and etymology summary for read-aloud. */
    fun formatOverview(dossier: WordDossier, maxSenses: Int = 3): String {
        val limit = maxSenses.coerceAtLeast(1)
        val lines = mutableListOf("${dossier.lemma}.")
        val senses = dossier.senses
            .map { cleanForSpeech(it.definition) }
            .filter { it.isNotBlank() }
            .take(limit)
        when (senses.size) {
            0 -> Unit
            1 -> lines += "Meaning: ${senses.first()}"
            else -> senses.forEachIndexed { idx, definition ->
                lines += "${idx + 1}. $definition"
            }
        }
        val etymology = dossier.etymologySummary?.let(::cleanForSpeech).orEmpty()
        if (etymology.isNotBlank()) {
            lines += "Etymology: $etymology"
        }
        return lines.joinToString("\n")
    }
}
