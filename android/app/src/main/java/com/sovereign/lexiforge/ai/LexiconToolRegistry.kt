// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.studio.StudioDao
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import java.util.Locale

/**
 * Implements grounded lexicon/navigation tools and explicit creative preference learning.
 *
 * Tool results are plain compact strings the small on-device model can quote
 * verbatim. lookup_word and trace_etymology both carry the etymology summary
 * (truncated to [etymologyBudgetChars]: 260 chars on LITE, 500 on
 * BALANCED/PRO) so the model can answer "where does X come from" from the
 * tool result instead of inventing a lineage. The QLoRA dataset generator
 * (etl/generate_lora_dataset.py) mirrors these exact shapes.
 */
class LexiconToolRegistry(
    private val lexicon: LexiconRepository,
    private val studioDao: StudioDao,
    private val voiceOutput: VoiceOutputEngine,
    private val onOpenWord: (String, NavigationTarget) -> Unit = { _, _ -> Unit },
    private val etymologyBudgetChars: Int = LITE_ETYMOLOGY_BUDGET_CHARS,
    private val personaStore: PersonaMemoryStore? = null,
) {
    /** Tool definitions advertised to the LLM in OpenAI function-calling format. */
    fun toolSpecs(): List<ToolSpec> = listOf(
        ToolSpec("lookup_word", "Look up a word's senses, IPA, syllables, morphemes, doublets and etymology summary. Use for 'what does X mean' questions.",
            """{"type":"object","properties":{"lemma":{"type":"string","minLength":1,"description":"A single dictionary word to look up, e.g. melancholy. One word only: no spaces, phrases or punctuation."}},"required":["lemma"]}"""),
        ToolSpec("find_rhymes", "Find rhymes for a word, optionally filtered by syllable count. Returns up to 20 plain lemmas, most similar first.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"description":"A single dictionary word to find rhymes for, e.g. melancholy. One word only: no spaces, phrases or punctuation."},"syllables":{"type":"integer","minimum":1,"description":"Exact syllable count the rhymes must have, 1 or more, e.g. 2 for two-syllable rhymes. Omit to accept rhymes of any syllable count."}},"required":["word"]}"""),
        ToolSpec("get_ontology", "Get words related to a word by one ontology relation. SYN are synonyms, ANT antonyms, HYPER broader terms, HYPO narrower terms, DERIVED words derived from it, MERO parts of it.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"description":"A single dictionary word whose neighbours to fetch, e.g. melancholy. One word only: no spaces, phrases or punctuation."},"relation":{"type":"string","enum":["SYN","ANT","HYPER","HYPO","DERIVED","MERO"],"description":"The relation to follow. Required. SYN: synonyms. ANT: antonyms. HYPER: broader terms. HYPO: narrower terms. DERIVED: words derived from the word. MERO: parts of the word. Any other value is an error."}},"required":["word","relation"]}"""),
        ToolSpec("trace_etymology", "Trace the recursive ancestor lineage of a word back to PIE, with its etymology summary.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"description":"A single dictionary word whose ancestor chain to trace, e.g. melancholy. One word only: no spaces, phrases or punctuation."}},"required":["word"]}"""),
        ToolSpec("get_etymology", "Get a word's etymology summary, ancestor chain, morphemes and doublets in one result.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"description":"A single dictionary word whose etymology to fetch, e.g. melancholy. One word only: no spaces, phrases or punctuation."}},"required":["word"]}"""),
        ToolSpec("find_root_cousins", "Find modern English words that share a word's deepest ancestor root.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"description":"A single dictionary word whose root cousins to find, e.g. melancholy. One word only: no spaces, phrases or punctuation."}},"required":["word"]}"""),
        ToolSpec("reverse_search", "Reverse-dictionary search across definitions using FTS5. Returns up to 15 matching lemmas.",
            """{"type":"object","properties":{"keywords":{"type":"string","minLength":1,"description":"Free-text description of the meaning sought, e.g. smell of rain for petrichor. Use plain words from the definition, not a lemma; every word must appear in a definition."}},"required":["keywords"]}"""),
        ToolSpec("pin_to_mindmap", "Pin a word onto the active mind map and link it to the seed node.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"description":"A single dictionary word to pin, e.g. melancholy. One word only: no spaces, phrases or punctuation."},"branch_type":{"type":"string","enum":["rhyme","rhymes","synonyms","root cousins"],"description":"Label stored as the new node's branch type. Default rhyme when omitted. The Mind Map Quick Spawn actions use rhymes, synonyms and root cousins."}},"required":["word"]}"""),
        ToolSpec("speak_word", "Pronounce a word normally or syllable-by-syllable via TTS.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"description":"A single dictionary word to pronounce, e.g. melancholy. One word only: no spaces, phrases or punctuation."},"mode":{"type":"string","enum":["normal","sound_it_out"],"description":"normal speaks the whole word; sound_it_out speaks it syllable by syllable. Default normal when omitted."}},"required":["word"]}"""),
        ToolSpec("open_word", "Navigate to a word's Dossier or Root Map in the UI.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"description":"A single dictionary word to open, e.g. melancholy. One word only: no spaces, phrases or punctuation."},"target":{"type":"string","enum":["dossier","root_map","root","roots","etymology"],"description":"Where to navigate. dossier opens the word's Dossier; root_map, root, roots and etymology all open its Root Map. Default dossier when omitted."}},"required":["word"]}"""),
        ToolSpec("remember_preference", "Save an explicitly stated creative style preference, never inferred personal facts or secrets.",
            """{"type":"object","properties":{"fact":{"type":"string","minLength":1,"description":"One creative style preference the user stated outright, e.g. I favor dark Greek roots. Save only what was explicitly stated; never personal facts, secrets, or anything inferred."}},"required":["fact"]}"""),
    )

    suspend fun execute(call: ToolCall, activeMapId: Long = 1L): String {
        return when (call.name) {
        "remember_preference" -> {
            val fact = call.args["fact"].orEmpty()
            if (fact.isBlank()) return "memory_error:empty_fact"
            val store = personaStore ?: return "memory_error:unavailable"
            if (store.appendMemory(fact)) "memory_saved" else "memory_already_saved"
        }
        "lookup_word" -> {
            val w = call.args["lemma"].orEmpty()
            val dossier = lexicon.lookupDossier(w) ?: return "not_found"
            lookupWordResult(dossier)
        }
        "find_rhymes" -> {
            val w = call.args["word"].orEmpty()
            val syl = call.args["syllables"]?.toIntOrNull()
            lexicon.findRhymes(w, syllables = syl, limit = 20).joinToString(",") { it.lemma }
        }
        "get_ontology" -> {
            val w = call.args["word"].orEmpty()
            // MC-M3: the relation is required and validated here. It used to
            // silently default to SYN when absent, so a model asking for
            // DERIVED (or a typo) got SYN neighbours with no warning. An
            // absent or unknown relation is now an explicit error the model
            // can see and retry, and the lexicon is never queried for it.
            val rawRelation = call.args["relation"]
                ?: return "ontology_error:missing_relation (valid: SYN, ANT, HYPER, HYPO, DERIVED, MERO)"
            val rel = rawRelation.uppercase(Locale.ROOT)
            if (rel !in ONTOLOGY_RELATIONS) {
                return "ontology_error:unknown_relation:$rawRelation (valid: SYN, ANT, HYPER, HYPO, DERIVED, MERO)"
            }
            val dossier = lexicon.lookupDossier(w) ?: return "not_found"
            lexicon.getOntology(dossier.id, rel).joinToString(",") { it.lemma }
        }
        "trace_etymology" -> {
            val w = call.args["word"].orEmpty()
            val dossier = lexicon.lookupDossier(w) ?: return "not_found"
            traceEtymologyResult(dossier)
        }
        "get_etymology" -> {
            val w = call.args["word"].orEmpty()
            val dossier = lexicon.lookupDossier(w) ?: return "not_found"
            getEtymologyResult(dossier)
        }
        "find_root_cousins" -> {
            val w = call.args["word"].orEmpty()
            val dossier = lexicon.lookupDossier(w) ?: return "not_found"
            val chain = lexicon.traceEtymology(dossier.id)
            val deepest = chain.maxByOrNull { it.depth } ?: return "no_etymology"
            lexicon.findRootCousins(deepest.id).map { it.lemma }
                .filter { !it.equals(dossier.lemma, ignoreCase = true) }
                .distinctBy { it.lowercase(Locale.ROOT) }
                .take(10)
                .joinToString(",")
        }
        "reverse_search" -> {
            val kw = call.args["keywords"].orEmpty()
            lexicon.reverseSearch(kw).joinToString(",") { it.second }
        }
        "pin_to_mindmap" -> {
            val w = call.args["word"].orEmpty()
            val branch = call.args["branch_type"] ?: "rhyme"
            studioDao.pinWord(activeMapId, w, branch)
            "pinned:$w"
        }
        "speak_word" -> {
            val w = call.args["word"].orEmpty()
            if (call.args["mode"] == "sound_it_out") {
                val syls = lexicon.lookupDossier(w)?.syllableText
                    ?.split("·")?.filter { it.isNotBlank() }?.ifEmpty { listOf(w) } ?: listOf(w)
                voiceOutput.soundItOut(syls)
            } else {
                voiceOutput.speakNormal(w)
            }
            "spoken:$w"
        }
        "open_word" -> {
            val w = call.args["word"].orEmpty()
            val target = when (call.args["target"]?.lowercase(Locale.ROOT)) {
                "root_map", "root", "roots", "etymology" -> NavigationTarget.ROOT_MAP
                else -> NavigationTarget.DOSSIER
            }
            onOpenWord(w, target)
            "opened:$w -> $target"
        }
        else -> "unknown_tool:${call.name}"
        }
    }

    private fun lookupWordResult(dossier: WordDossier): String {
        val definition = dossier.senses.firstOrNull()?.definition?.take(DEFINITION_BUDGET_CHARS).orEmpty()
        val syllables = dossier.syllableCount?.let { "$it syl" } ?: "syllables unknown"
        val parts = mutableListOf("${dossier.lemma} (${dossier.pos}, $syllables): $definition")
        dossier.etymologySummary?.take(etymologyBudgetChars)?.trim()
            ?.takeIf { it.isNotBlank() }?.let { parts += "etym: $it" }
        morphemesText(dossier)?.let { parts += "morph: $it" }
        doubletsText(dossier)?.let { parts += "doublets: $it" }
        return parts.joinToString(" | ")
    }

    private fun traceEtymologyResult(dossier: WordDossier): String {
        val chain = etymologyChainText(dossier)
        val summary = dossier.etymologySummary?.take(etymologyBudgetChars)?.trim()
        return when {
            chain.isNotBlank() && !summary.isNullOrBlank() -> "$chain | summary: $summary"
            chain.isNotBlank() -> chain
            !summary.isNullOrBlank() -> "summary: $summary"
            else -> "no_etymology"
        }
    }

    private fun getEtymologyResult(dossier: WordDossier): String {
        val parts = mutableListOf<String>()
        dossier.etymologySummary?.take(etymologyBudgetChars)?.trim()
            ?.takeIf { it.isNotBlank() }?.let { parts += "etymology of ${dossier.lemma}: $it" }
        etymologyChainText(dossier).takeIf { it.isNotBlank() }?.let { parts += "chain: $it" }
        morphemesText(dossier)?.let { parts += "morph: $it" }
        doubletsText(dossier)?.let { parts += "doublets: $it" }
        return parts.joinToString(" | ").ifBlank { "no_etymology" }
    }

    private fun etymologyChainText(dossier: WordDossier): String =
        lexicon.traceEtymology(dossier.id)
            .joinToString(" -> ") { "${it.eraLabel}:${it.lemma}(${it.gloss.orEmpty()})" }

    private fun morphemesText(dossier: WordDossier): String? =
        dossier.morphemes.take(MORPHEME_LIMIT)
            .joinToString(", ") { "${it.form} (${it.kind})" }
            .takeIf { it.isNotBlank() }

    private fun doubletsText(dossier: WordDossier): String? =
        dossier.doublets.take(DOUBLET_LIMIT).joinToString(", ").takeIf { it.isNotBlank() }

    companion object {
        /**
         * Relations stored in `ontology_edges`: SYN/ANT/HYPER/HYPO/DERIVED
         * from the Kaikki map (`etl/build_lexicon.py` REL_MAP) plus MERO,
         * written by `ingest_oewn`. This is the single source of truth for
         * the `get_ontology` relation enum in [toolSpecs] and the loud-fail
         * check in [execute]; keep the three in sync.
         */
        val ONTOLOGY_RELATIONS: Set<String> =
            setOf("SYN", "ANT", "HYPER", "HYPO", "DERIVED", "MERO")

        /** Etymology summary budget on LITE (nCtx <= 1024); see ToolContextBudget. */
        const val LITE_ETYMOLOGY_BUDGET_CHARS = 260

        /** Etymology summary budget on BALANCED/PRO (nCtx >= 2048). */
        const val FULL_ETYMOLOGY_BUDGET_CHARS = 500

        const val DEFINITION_BUDGET_CHARS = 160
        const val MORPHEME_LIMIT = 6
        const val DOUBLET_LIMIT = 4
    }
}
