// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// QV-P4 (audit #28) / D14 test-data builders: shared lexicon fixtures for the
// JVM lexicon tests (LexiconDownloadManagerTest, LexiconRepositoryDedupeTest).
//
// Every helper emits exactly the SQL the hand-written INSERTs used to emit —
// values pass through unchanged (single quotes doubled), so converting a call
// site cannot change the seeded rows. `lemma_lower` is derived from the lemma
// (Locale.ROOT lowercase); the conversion script verified every converted row
// renders byte-identical SQL to the INSERT it replaced.

package com.sovereign.lexiforge.data.lexicon

import java.sql.Statement
import java.util.Locale

private fun sqlStr(value: String?): String =
    if (value == null) "NULL" else "'${value.replace("'", "''")}'"

private fun sqlInt(value: Int?): String = value?.toString() ?: "NULL"

/**
 * One words row. Column shape follows the optional fields, matching the three
 * shapes the tests used to write by hand: bare (freq_rank only), syllable
 * text (download-manager fixtures), or syllable count + stress pattern
 * (rhyme fixtures).
 */
fun makeWord(
    st: Statement,
    id: Int,
    lemma: String,
    pos: String,
    freqRank: Int,
    syllableText: String? = null,
    syllableCount: Int? = null,
    stressPattern: String? = null,
) {
    val lower = lemma.lowercase(Locale.ROOT)
    when {
        syllableText != null ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, freq_rank) VALUES ($id, ${sqlStr(lemma)}, ${sqlStr(lower)}, ${sqlStr(pos)}, ${sqlStr(syllableText)}, $freqRank)")
        syllableCount != null ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, syllable_count, stress_pattern, freq_rank) VALUES ($id, ${sqlStr(lemma)}, ${sqlStr(lower)}, ${sqlStr(pos)}, $syllableCount, ${sqlStr(stressPattern)}, $freqRank)")
        else ->
            st.execute("INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES ($id, ${sqlStr(lemma)}, ${sqlStr(lower)}, ${sqlStr(pos)}, $freqRank)")
    }
}

/** One senses row (sense_order defaults to 0, as every hand-written row had). */
fun makeSense(st: Statement, wordId: Int, definition: String, senseOrder: Int = 0) {
    st.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES ($wordId, $senseOrder, ${sqlStr(definition)})")
}

/** One phonetics row (pron_variant is always 0 in the fixtures). */
fun makePhonetics(
    st: Statement,
    wordId: Int,
    arpabet: String,
    rhymeKeyPrimary: String,
    rhymeKeyTail: String,
    vowelSkeleton: String,
    tailVowels: String,
    consonantTail: String,
    onset: String,
) {
    st.execute("INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) VALUES ($wordId, 0, ${sqlStr(arpabet)}, ${sqlStr(rhymeKeyPrimary)}, ${sqlStr(rhymeKeyTail)}, ${sqlStr(vowelSkeleton)}, ${sqlStr(tailVowels)}, ${sqlStr(consonantTail)}, ${sqlStr(onset)})")
}

/** One etymology_nodes row. */
fun makeEtymologyNode(
    st: Statement,
    id: Int,
    langCode: String,
    eraLabel: String,
    lemma: String,
    gloss: String?,
    wordId: Int?,
) {
    st.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES ($id, ${sqlStr(langCode)}, ${sqlStr(eraLabel)}, ${sqlStr(lemma)}, ${sqlStr(gloss)}, ${sqlInt(wordId)})")
}

/** One pie_roots row. */
fun makePieRoot(st: Statement, rootLemma: String, coreMeaning: String, etymNodeId: Int?) {
    st.execute("INSERT INTO pie_roots (root_lemma, core_meaning, etym_node_id) VALUES (${sqlStr(rootLemma)}, ${sqlStr(coreMeaning)}, ${sqlInt(etymNodeId)})")
}

/** One lexicon_fts row. */
fun makeFtsEntry(st: Statement, wordId: Int, lemma: String, definitions: String) {
    st.execute("INSERT INTO lexicon_fts (word_id, lemma, definitions) VALUES ($wordId, ${sqlStr(lemma)}, ${sqlStr(definitions)})")
}

/** One ontology_edges row (SYN/wikt is the fixture default). */
fun makeOntologyEdge(st: Statement, srcWordId: Int, dstWordId: Int, relType: String = "SYN", source: String = "wikt") {
    st.execute("INSERT INTO ontology_edges VALUES ($srcWordId, $dstWordId, ${sqlStr(relType)}, ${sqlStr(source)})")
}

/** One etymology_edges row. */
fun makeEtymologyEdge(st: Statement, childId: Int, parentId: Int, relType: String) {
    st.execute("INSERT INTO etymology_edges VALUES ($childId, $parentId, ${sqlStr(relType)})")
}

/** One doublet_pairs row. */
fun makeDoubletPair(st: Statement, wordIdA: Int, wordIdB: Int, sharedRootHint: String?) {
    st.execute("INSERT INTO doublet_pairs VALUES ($wordIdA, $wordIdB, ${sqlStr(sharedRootHint)})")
}

/**
 * A complete minimal entry: word + sense + phonetics + FTS row. Used by the
 * download-manager 'vigilant' seed; etymology nodes / pie roots are added
 * separately with [makeEtymologyNode] / [makePieRoot] where the fixture needs
 * them.
 */
fun makeEntry(
    st: Statement,
    id: Int,
    lemma: String,
    pos: String,
    definition: String,
    arpabet: String,
    rhymeKeyPrimary: String,
    rhymeKeyTail: String,
    vowelSkeleton: String,
    tailVowels: String,
    consonantTail: String,
    onset: String,
    syllableText: String? = null,
    freqRank: Int = 80000,
) {
    makeWord(st, id, lemma, pos, freqRank, syllableText = syllableText)
    makeSense(st, id, definition)
    makePhonetics(st, id, arpabet, rhymeKeyPrimary, rhymeKeyTail, vowelSkeleton, tailVowels, consonantTail, onset)
    makeFtsEntry(st, id, lemma, definition)
}
