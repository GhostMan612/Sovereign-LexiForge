// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.lexicon.WordDossier
import com.sovereign.lexiforge.data.studio.MapId
import com.sovereign.lexiforge.data.studio.StudioDao
import com.sovereign.lexiforge.util.WordValidation
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import java.util.Locale

/**
 * Implements grounded lexicon/navigation tools and explicit creative preference learning.
 *
 * Tool results are plain compact strings the small on-device model can quote
 * verbatim, wrapped in the uniform [ToolResult] envelope (MC-2): every
 * [execute] result is `"ok: <payload>"`, `"ok: empty — <sentence>"` when the
 * lexicon has nothing, or `"error: <tool>:<code> — <sentence>. Fix: <hint>."`
 * when the call cannot be honoured. There is no silent `""` anywhere: an
 * empty list, an unknown word, a missing argument and an unknown enum value
 * all come back as explicit, self-healing text the model can act on. A
 * capped payload carries a `" | truncated: …"` suffix (MC-m3) so a shortened
 * result is never mistaken for a complete one; [ToolResult.listItems]
 * strips it. `lookup_word` and `trace_etymology` both carry the etymology
 * summary (truncated to [etymologyBudgetChars]: 260 chars on LITE, 500 on
 * BALANCED/PRO) so the model can answer "where does X come from" from the
 * tool result instead of inventing a lineage. The QLoRA dataset generator
 * (etl/generate_lora_dataset.py) mirrors these exact shapes.
 *
 * MC-3 pick rule (etymology triple overlap, MC-M4) — the three tools
 * cover the same ground, so the descriptions below tell the model
 * which to call when, and the tools are NOT merged: `lookup_word` is
 * meaning-first (senses/IPA/syllables, summary as context);
 * `get_etymology` is the one-call etymology packet (summary + chain +
 * morphemes + doublets) for "where does X come from" questions;
 * `trace_etymology` is the ancestor chain alone, only when the
 * question is the lineage itself; `find_root_cousins` is a workflow
 * tool over trace (it runs the trace internally — never call trace
 * first). `find_rhymes` labels every result with its tier (MC-M6):
 * `"lemma (TIER)"` with PERFECT / TAIL / SLANT.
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
    private val specsByName: Map<String, ToolSpec> by lazy { toolSpecs().associateBy { it.name } }

    fun toolSpecs(): List<ToolSpec> = listOf(
        ToolSpec("lookup_word", "Look up a word's senses, IPA, syllables, morphemes, doublets and etymology summary. Use for 'what does X mean' questions. For origin questions use get_etymology instead.",
            """{"type":"object","properties":{"lemma":{"type":"string","minLength":1,"maxLength":64,"description":"A single dictionary word to look up, e.g. melancholy. One word only: no spaces, phrases or punctuation."}},"required":["lemma"]}"""),
        ToolSpec("find_rhymes", "Find rhymes for a word, optionally filtered by syllable count. Returns up to 20 results as 'lemma (TIER)' — PERFECT, TAIL, or SLANT — most similar first.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"maxLength":64,"description":"A single dictionary word to find rhymes for, e.g. melancholy. One word only: no spaces, phrases or punctuation."},"syllables":{"type":"integer","minimum":1,"maximum":12,"description":"Exact syllable count the rhymes must have, 1 to 12, e.g. 2 for two-syllable rhymes. Omit to accept rhymes of any syllable count."}},"required":["word"]}"""),
        ToolSpec("get_ontology", "Get words related to a word by one ontology relation. SYN are synonyms, ANT antonyms, HYPER broader terms, HYPO narrower terms, DERIVED words derived from it, MERO parts of it.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"maxLength":64,"description":"A single dictionary word whose neighbours to fetch, e.g. melancholy. One word only: no spaces, phrases or punctuation."},"relation":{"type":"string","enum":["SYN","ANT","HYPER","HYPO","DERIVED","MERO"],"description":"The relation to follow. Required. SYN: synonyms. ANT: antonyms. HYPER: broader terms. HYPO: narrower terms. DERIVED: words derived from the word. MERO: parts of the word. Any other value is an error."}},"required":["word","relation"]}"""),
        ToolSpec("trace_etymology", "Trace the recursive ancestor lineage of a word back to PIE, with its etymology summary. Use only when the question is the lineage itself; for the full etymology packet use get_etymology.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"maxLength":64,"description":"A single dictionary word whose ancestor chain to trace, e.g. melancholy. One word only: no spaces, phrases or punctuation."}},"required":["word"]}"""),
        ToolSpec("get_etymology", "Get a word's etymology summary, ancestor chain, morphemes and doublets in one result. Use for 'where does X come from' / origin questions — the one-call etymology packet; do not call trace_etymology first.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"maxLength":64,"description":"A single dictionary word whose etymology to fetch, e.g. melancholy. One word only: no spaces, phrases or punctuation."}},"required":["word"]}"""),
        ToolSpec("find_root_cousins", "Find modern English words that share a word's deepest ancestor root. Workflow tool: it runs trace_etymology internally — do not call trace_etymology first.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"maxLength":64,"description":"A single dictionary word whose root cousins to find, e.g. melancholy. One word only: no spaces, phrases or punctuation."}},"required":["word"]}"""),
        ToolSpec("reverse_search", "Reverse-dictionary search across definitions using FTS5. Returns up to 15 matching lemmas.",
            """{"type":"object","properties":{"keywords":{"type":"string","minLength":1,"maxLength":200,"description":"Free-text description of the meaning sought, e.g. smell of rain for petrichor. Use plain words from the definition, not a lemma; every word must appear in a definition."}},"required":["keywords"]}"""),
        ToolSpec("pin_to_mindmap", "Pin a word onto the active mind map and link it to the seed node.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"maxLength":64,"description":"A single dictionary word to pin, e.g. melancholy. One word only: no spaces, phrases or punctuation."},"branch_type":{"type":"string","enum":["rhyme","rhymes","synonyms","root cousins"],"description":"Label stored as the new node's branch type. Default rhyme when omitted. The Mind Map Quick Spawn actions use rhymes, synonyms and root cousins."}},"required":["word"]}"""),
        ToolSpec("speak_word", "Pronounce a word normally or syllable-by-syllable via TTS.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"maxLength":64,"description":"A single dictionary word to pronounce, e.g. melancholy. One word only: no spaces, phrases or punctuation."},"mode":{"type":"string","enum":["normal","sound_it_out"],"description":"normal speaks the whole word; sound_it_out speaks it syllable by syllable. Default normal when omitted."}},"required":["word"]}"""),
        ToolSpec("open_word", "Navigate to a word's Dossier or Root Map in the UI.",
            """{"type":"object","properties":{"word":{"type":"string","minLength":1,"maxLength":64,"description":"A single dictionary word to open, e.g. melancholy. One word only: no spaces, phrases or punctuation."},"target":{"type":"string","enum":["dossier","root_map","root","roots","etymology"],"description":"Where to navigate. dossier opens the word's Dossier; root_map, root, roots and etymology all open its Root Map. Default dossier when omitted."}},"required":["word"]}"""),
        ToolSpec("remember_preference", "Save an explicitly stated creative style preference, never inferred personal facts or secrets.",
            """{"type":"object","properties":{"fact":{"type":"string","minLength":1,"maxLength":500,"description":"One creative style preference the user stated outright, e.g. I favor dark Greek roots. Save only what was explicitly stated; never personal facts, secrets, or anything inferred."}},"required":["fact"]}"""),
    )

    /**
     * Runs one tool call and returns a [ToolResult] envelope string — never
     * `""`, never a bare sentinel. Missing arguments, unknown enum values
     * and unknown words are explicit `error:` results with a fix hint, so
     * the model can retry instead of acting on a wrong default; empty
     * result sets are `ok: empty — …` answers. Callers that parse payloads
     * must use [ToolResult.payloadOf] / [ToolResult.listItems].
     */
    suspend fun execute(call: ToolCall, activeMapId: MapId = MapId(1)): String {
        // MB-m3 / MC-m5: schema bounds first — an over-long or out-of-range
        // arg is a loud invalid_arg error before any hand-rolled check or
        // lexicon query runs. Required/enum failures keep their specific
        // codes in the branches below; this gate covers only the bounds
        // the branches never checked.
        specsByName[call.name]?.let { spec ->
            ToolArgValidator.validateBounds(call, spec).firstOrNull()?.let { violation ->
                return ToolResult.error(
                    call.name, "invalid_arg",
                    "argument '${violation.arg}' ${violation.reason}",
                    "respect the tool schema bounds",
                )
            }
        }
        return when (call.name) {
        "remember_preference" -> {
            val fact = call.args["fact"].orEmpty()
            if (fact.isBlank()) return ToolResult.error(
                "remember_preference", "empty_fact",
                "no preference was given to save",
                "state the preference outright, e.g. 'remember that I favor dark Greek roots'",
            )
            // MC-9 (MC-m14): code-level denylist — "never secrets" was
            // prompt text only. A denied fact is a loud error, never a
            // silent "already saved"; the message names the shape, never
            // the fact itself. Checked before the store, so a denied fact
            // is refused even when memory is unavailable.
            if (PersonaMemoryStore.containsDeniedSecret(fact)) return ToolResult.error(
                "remember_preference", "denied_secret",
                "that looks like a secret (API key, password, token, or address) and cannot be saved as a preference",
                "save only creative style preferences; keep keys, passwords, and addresses out of memory",
            )
            val store = personaStore ?: return ToolResult.error(
                "remember_preference", "unavailable",
                "creative memory is unavailable on this device",
                "save the preference in Mind & Soul settings instead",
            )
            if (store.appendMemory(fact)) ToolResult.ok("memory_saved")
            else ToolResult.ok("memory_already_saved")
        }
        "lookup_word" -> {
            val w = call.args["lemma"].orEmpty()
            if (w.isBlank()) return missingArg("lookup_word", "lemma", "melancholy")
            val dossier = lexicon.lookupDossier(w) ?: return notFound("lookup_word", w)
            ToolResult.ok(lookupWordResult(dossier))
        }
        "find_rhymes" -> {
            val w = call.args["word"].orEmpty()
            if (w.isBlank()) return missingArg("find_rhymes", "word", "melancholy")
            val rawSyl = call.args["syllables"]
            val syl = rawSyl?.toIntOrNull()
            if (rawSyl != null && (syl == null || syl < 1)) return ToolResult.error(
                "find_rhymes", "invalid_arg",
                "syllables must be a whole number of 1 or more, got '$rawSyl'",
                "omit syllables to accept any count, or pass e.g. {\"syllables\": 2}",
            )
            // Probe one past the cap so a truncated result can say so (MC-m3).
            val matches = lexicon.findRhymes(w, syllables = syl, limit = RHYME_LIMIT + 1)
            if (matches.isEmpty()) return ToolResult.okEmpty("no rhymes found for '$w' in the lexicon")
            val shown = matches.take(RHYME_LIMIT)
            // MC-3 (MC-M6): label every rhyme with its tier — the
            // description promises PERFECT / TAIL / SLANT, and the bare
            // lemmas used to discard that work. Consumers that need bare
            // words (chips, spoken replies) strip via ToolResult.bareLemma.
            ToolResult.ok(
                shown.joinToString(",") { "${it.lemma} (${it.tier})" } +
                    overCapNote(matches.size, RHYME_LIMIT, "rhymes"),
            )
        }
        "get_ontology" -> {
            val w = call.args["word"].orEmpty()
            if (w.isBlank()) return missingArg("get_ontology", "word", "melancholy")
            // MC-M3: the relation is required and validated here. It used to
            // silently default to SYN when absent, so a model asking for
            // DERIVED (or a typo) got SYN neighbours with no warning. An
            // absent or unknown relation is now an explicit error the model
            // can see and retry, and the lexicon is never queried for it.
            val rawRelation = call.args["relation"]
                ?: return ToolResult.error(
                    "get_ontology", "missing_relation",
                    "no relation was given",
                    "call get_ontology with a 'relation' — one of SYN, ANT, HYPER, HYPO, DERIVED, MERO",
                )
            val rel = rawRelation.uppercase(Locale.ROOT)
            if (rel !in ONTOLOGY_RELATIONS) {
                return ToolResult.error(
                    "get_ontology", "unknown_relation",
                    "'$rawRelation' is not a known relation",
                    "use one of SYN, ANT, HYPER, HYPO, DERIVED, MERO",
                )
            }
            val dossier = lexicon.lookupDossier(w) ?: return notFound("get_ontology", w)
            val neighbors = lexicon.getOntology(dossier.id, rel)
            if (neighbors.isEmpty()) return ToolResult.okEmpty("no $rel neighbours found for '$w' in the lexicon")
            val shown = neighbors.take(ONTOLOGY_LIMIT)
            val note = if (neighbors.size > ONTOLOGY_LIMIT) {
                "${ToolResult.TRUNCATED_MARKER}showing $ONTOLOGY_LIMIT of ${neighbors.size} $rel neighbours"
            } else ""
            ToolResult.ok(shown.joinToString(",") { it.lemma } + note)
        }
        "trace_etymology" -> {
            val w = call.args["word"].orEmpty()
            if (w.isBlank()) return missingArg("trace_etymology", "word", "melancholy")
            val dossier = lexicon.lookupDossier(w) ?: return notFound("trace_etymology", w)
            traceEtymologyResult(dossier)?.let { ToolResult.ok(it) }
                ?: ToolResult.okEmpty("no etymology found for '$w' in the lexicon")
        }
        "get_etymology" -> {
            val w = call.args["word"].orEmpty()
            if (w.isBlank()) return missingArg("get_etymology", "word", "melancholy")
            val dossier = lexicon.lookupDossier(w) ?: return notFound("get_etymology", w)
            getEtymologyResult(dossier)?.let { ToolResult.ok(it) }
                ?: ToolResult.okEmpty("no etymology found for '$w' in the lexicon")
        }
        "find_root_cousins" -> {
            val w = call.args["word"].orEmpty()
            if (w.isBlank()) return missingArg("find_root_cousins", "word", "melancholy")
            val dossier = lexicon.lookupDossier(w) ?: return notFound("find_root_cousins", w)
            val chain = lexicon.traceEtymology(dossier.id)
            val deepest = chain.maxByOrNull { it.depth }
                ?: return ToolResult.okEmpty("no etymology found for '$w' in the lexicon")
            // PF-2 (PF-M15): the SQL LIMIT bounds the fetch in the query,
            // after GROUP BY dedup — same 10 rows, no over-fetch. The
            // Kotlin take() below stays as the envelope/truncation accounting.
            val cousins = lexicon.findRootCousins(deepest.id, limit = COUSIN_LIMIT).map { it.lemma }
                .filter { !it.equals(dossier.lemma, ignoreCase = true) }
                .distinctBy { it.lowercase(Locale.ROOT) }
            if (cousins.isEmpty()) return ToolResult.okEmpty("no words share the root of '$w' in the lexicon")
            val shown = cousins.take(COUSIN_LIMIT)
            val note = if (cousins.size > COUSIN_LIMIT) {
                "${ToolResult.TRUNCATED_MARKER}showing $COUSIN_LIMIT of ${cousins.size} root cousins"
            } else ""
            ToolResult.ok(shown.joinToString(",") + note)
        }
        "reverse_search" -> {
            val kw = call.args["keywords"].orEmpty()
            if (kw.isBlank()) return ToolResult.error(
                "reverse_search", "missing_arg",
                "no description was given to search for",
                "call reverse_search with 'keywords' describing the meaning, e.g. {\"keywords\": \"smell of rain\"}",
            )
            // Probe one past the cap so a truncated result can say so (MC-m3).
            val hits = lexicon.reverseSearch(kw, limit = REVERSE_LIMIT + 1)
            if (hits.isEmpty()) return ToolResult.okEmpty("no words found for \"$kw\" in the lexicon")
            val shown = hits.take(REVERSE_LIMIT)
            ToolResult.ok(
                shown.joinToString(",") { it.second } +
                    overCapNote(hits.size, REVERSE_LIMIT, "matches"),
            )
        }
        "pin_to_mindmap" -> {
            val w = call.args["word"].orEmpty()
            if (w.isBlank()) return missingArg("pin_to_mindmap", "word", "melancholy")
            // MC-m2: a branch_type outside the advertised enum used to be
            // stored verbatim as the node type. It is now a loud error.
            val branch = call.args["branch_type"] ?: "rhyme"
            if (branch !in VALID_BRANCH_TYPES) return ToolResult.error(
                "pin_to_mindmap", "invalid_arg",
                "'$branch' is not a known branch type",
                "use one of rhyme, rhymes, synonyms, root cousins, or omit branch_type",
            )
            studioDao.pinWord(activeMapId, w, branch)
            ToolResult.ok("pinned:$w")
        }
        "speak_word" -> {
            val w = call.args["word"].orEmpty().trim()
            if (w.isBlank()) return missingArg("speak_word", "word", "melancholy")
            // SE-m9: the model supplied this argument, and it used to reach
            // the speaker verbatim — a sentence, a paragraph, anything.
            // speak_word speaks ONE word: anything that is not a single
            // word (bounded, letters/hyphen/apostrophe only) is rejected
            // as invalid_arg, same shape as the mode check below, instead
            // of being spoken.
            if (!WordValidation.isSingleWord(w)) return ToolResult.error(
                "speak_word", "invalid_arg",
                "'$w' is not a single word",
                "pass one word (up to ${WordValidation.MAX_WORD_LENGTH} letters) to speak",
            )
            // MC-m1: a mode outside the advertised enum used to fall through
            // to normal speech silently. It is now a loud error.
            val mode = call.args["mode"] ?: "normal"
            if (mode !in VALID_SPEAK_MODES) return ToolResult.error(
                "speak_word", "invalid_arg",
                "'$mode' is not a known speak mode",
                "use normal or sound_it_out, or omit mode",
            )
            if (mode == "sound_it_out") {
                val syls = lexicon.lookupDossier(w)?.syllableText
                    ?.split("·")?.filter { it.isNotBlank() }?.ifEmpty { listOf(w) } ?: listOf(w)
                voiceOutput.soundItOut(syls)
            } else {
                voiceOutput.speakNormal(w)
            }
            ToolResult.ok("spoken:$w")
        }
        "open_word" -> {
            val w = call.args["word"].orEmpty()
            if (w.isBlank()) return missingArg("open_word", "word", "melancholy")
            // An unknown target used to fall through to the dossier
            // silently; it is now a loud error like every other enum.
            val target = when (call.args["target"]?.lowercase(Locale.ROOT)) {
                null, "dossier" -> NavigationTarget.DOSSIER
                "root_map", "root", "roots", "etymology" -> NavigationTarget.ROOT_MAP
                else -> return ToolResult.error(
                    "open_word", "invalid_arg",
                    "'${call.args["target"]}' is not a known navigation target",
                    "use dossier or root_map, or omit target",
                )
            }
            onOpenWord(w, target)
            ToolResult.ok("opened:$w -> $target")
        }
        else -> ToolResult.error(
            call.name, "unknown_tool",
            "'${call.name}' is not one of the 11 tools",
            "call one of: lookup_word, find_rhymes, get_ontology, trace_etymology, get_etymology, " +
                "find_root_cousins, reverse_search, pin_to_mindmap, speak_word, open_word, remember_preference",
        )
        }
    }

    /** MC-m5: a missing required word argument is a loud error, never an `""` lookup. */
    private fun missingArg(tool: String, arg: String, example: String): String =
        ToolResult.error(
            tool, "missing_arg",
            "no word was given to look up",
            "call $tool with a '$arg', e.g. {\"$arg\": \"$example\"}",
        )

    private fun notFound(tool: String, word: String): String =
        ToolResult.error(
            tool, "not_found",
            "'$word' is not in the local lexicon",
            "check the spelling or try a different word",
        )

    /**
     * MC-m3: the caller probed one past [cap]; a probe that came back full
     * means more rows exist than are shown, and the payload says so.
     */
    private fun overCapNote(probedSize: Int, cap: Int, noun: String): String =
        if (probedSize > cap) {
            "${ToolResult.TRUNCATED_MARKER}more than $cap $noun exist; showing the first $cap"
        } else ""

    private fun lookupWordResult(dossier: WordDossier): String {
        val notes = mutableListOf<String>()
        val firstDef = dossier.senses.firstOrNull()?.definition.orEmpty()
        val definition = firstDef.take(DEFINITION_BUDGET_CHARS)
        if (firstDef.length > DEFINITION_BUDGET_CHARS) notes += "definition shortened"
        val syllables = dossier.syllableCount?.let { "$it syl" } ?: "syllables unknown"
        val parts = mutableListOf("${dossier.lemma} (${dossier.pos}, $syllables): $definition")
        // MC-m4: the model used to see only the first sense — a word with
        // three senses answered as if it had one. Senses 2..SENSE_LIMIT
        // ride in a numbered section; the first-sense shape above is
        // unchanged, so the single-sense payload (and the ETL mirror of
        // it) is identical.
        val extraSenses = dossier.senses.drop(1).take(SENSE_LIMIT - 1)
        if (extraSenses.isNotEmpty()) {
            parts += "senses: " + extraSenses.mapIndexed { index, sense ->
                "${index + 2}. ${sense.definition.take(DEFINITION_BUDGET_CHARS)}"
            }.joinToString("; ")
            if (extraSenses.any { it.definition.length > DEFINITION_BUDGET_CHARS }) {
                notes += "sense shortened"
            }
        }
        if (dossier.senses.size > SENSE_LIMIT) {
            notes += "showing $SENSE_LIMIT of ${dossier.senses.size} senses"
        }
        val rawSummary = dossier.etymologySummary?.trim().orEmpty()
        val summary = rawSummary.take(etymologyBudgetChars)
        if (rawSummary.length > etymologyBudgetChars) notes += "etymology shortened"
        summary.takeIf { it.isNotBlank() }?.let { parts += "etym: $it" }
        morphemesText(dossier)?.let { parts += "morph: $it" }
        doubletsText(dossier)?.let { parts += "doublets: $it" }
        if (dossier.morphemes.size > MORPHEME_LIMIT) {
            notes += "showing $MORPHEME_LIMIT of ${dossier.morphemes.size} morphemes"
        }
        if (dossier.doublets.size > DOUBLET_LIMIT) {
            notes += "showing $DOUBLET_LIMIT of ${dossier.doublets.size} doublets"
        }
        if (notes.isNotEmpty()) parts += "truncated: ${notes.joinToString("; ")}"
        return parts.joinToString(" | ")
    }

    /** Null when the dossier carries no chain and no summary at all. */
    private fun traceEtymologyResult(dossier: WordDossier): String? {
        val chain = etymologyChainText(dossier)
        val rawSummary = dossier.etymologySummary?.trim().orEmpty()
        val summary = rawSummary.take(etymologyBudgetChars)
        val note = if (rawSummary.length > etymologyBudgetChars) " | truncated: etymology shortened" else ""
        return when {
            chain.isNotBlank() && summary.isNotBlank() -> "$chain | summary: $summary$note"
            chain.isNotBlank() -> chain
            summary.isNotBlank() -> "summary: $summary$note"
            else -> null
        }
    }

    /** Null when the dossier carries no etymology content at all. */
    private fun getEtymologyResult(dossier: WordDossier): String? {
        val notes = mutableListOf<String>()
        val parts = mutableListOf<String>()
        val rawSummary = dossier.etymologySummary?.trim().orEmpty()
        val summary = rawSummary.take(etymologyBudgetChars)
        if (rawSummary.length > etymologyBudgetChars) notes += "etymology shortened"
        summary.takeIf { it.isNotBlank() }?.let { parts += "etymology of ${dossier.lemma}: $it" }
        etymologyChainText(dossier).takeIf { it.isNotBlank() }?.let { parts += "chain: $it" }
        morphemesText(dossier)?.let { parts += "morph: $it" }
        doubletsText(dossier)?.let { parts += "doublets: $it" }
        if (dossier.morphemes.size > MORPHEME_LIMIT) {
            notes += "showing $MORPHEME_LIMIT of ${dossier.morphemes.size} morphemes"
        }
        if (dossier.doublets.size > DOUBLET_LIMIT) {
            notes += "showing $DOUBLET_LIMIT of ${dossier.doublets.size} doublets"
        }
        if (notes.isNotEmpty()) parts += "truncated: ${notes.joinToString("; ")}"
        return parts.joinToString(" | ").ifBlank { null }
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

        /** Branch types `pin_to_mindmap` accepts; anything else is an error (MC-m2). */
        val VALID_BRANCH_TYPES: Set<String> =
            setOf("rhyme", "rhymes", "synonyms", "root cousins")

        /** Speak modes `speak_word` accepts; anything else is an error (MC-m1). */
        val VALID_SPEAK_MODES: Set<String> = setOf("normal", "sound_it_out")

        /** Etymology summary budget on LITE (nCtx <= 1024); see ToolContextBudget. */
        const val LITE_ETYMOLOGY_BUDGET_CHARS = 260

        /** Etymology summary budget on BALANCED/PRO (nCtx >= 2048). */
        const val FULL_ETYMOLOGY_BUDGET_CHARS = 500

        const val DEFINITION_BUDGET_CHARS = 160
        const val MORPHEME_LIMIT = 6
        const val DOUBLET_LIMIT = 4

        /** Senses shown by `lookup_word` (MC-m4): the first sense heads the payload, the rest number on. */
        const val SENSE_LIMIT = 3

        /** Spoken top-N for deterministic replies and fast-path turns (MC-m10: one slice everywhere). */
        const val SPOKEN_TOP = 5

        /** Tappable-chip top-N for deterministic replies and fast-path turns (MC-m10). */
        const val CHIP_TOP = 12

        /** Max rhymes shown by `find_rhymes` (ToolSpec promises 20). */
        const val RHYME_LIMIT = 20

        /** Max hits shown by `reverse_search` (ToolSpec promises 15). */
        const val REVERSE_LIMIT = 15

        /** Max cousins shown by `find_root_cousins`. */
        const val COUSIN_LIMIT = 10

        /** Max neighbours shown by `get_ontology` in one result. */
        const val ONTOLOGY_LIMIT = 40
    }
}
