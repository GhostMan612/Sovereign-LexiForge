# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""MC-6 (MC-m7): contract test — the QLoRA dataset generator's tool-result
mirrors must return the exact runtime strings.

The fixture reproduces the Kotlin side's mock data word-for-word
(`LexiconToolRegistryTest`: `melancholy()` + `chain()` — melancholy with a
Middle-English -> Old-French chain, holly/molly/jolly rhymes, sorrow as the
root cousin), and the goldens below are the identical strings the Kotlin
tests assert. If either side changes a shape, the other side's test still
passes — but this file pins the shared strings, so a drift is caught here
the moment the mirror and the runtime disagree.

Covers the four mirrored tools: trace_etymology, find_rhymes (tiered,
MC-3), find_root_cousins, lookup_word. get_etymology has no Python mirror
(Pattern A teaches trace_etymology); reverse_search / get_ontology /
pin_to_mindmap are built inline in main() from the same primitives.
"""

import sqlite3

import generate_lora_dataset as gen


def _fixture():
    conn = sqlite3.connect(":memory:")
    cur = conn.cursor()
    cur.execute(
        "CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT, lemma_lower TEXT,"
        " pos TEXT, syllable_count INTEGER, freq_rank INTEGER, etymology_summary TEXT)"
    )
    cur.execute("CREATE TABLE senses (word_id INTEGER, sense_order INTEGER, definition TEXT)")
    cur.execute(
        "CREATE TABLE phonetics (word_id INTEGER, pron_variant INTEGER,"
        " rhyme_key_primary TEXT, rhyme_key_tail TEXT, tail_vowels TEXT, vowel_skeleton TEXT)"
    )
    cur.execute(
        "CREATE TABLE etymology_nodes (id INTEGER PRIMARY KEY, lang_code TEXT,"
        " era_label TEXT, lemma TEXT, gloss TEXT, word_id INTEGER)"
    )
    cur.execute(
        "CREATE TABLE etymology_edges (child_id INTEGER, parent_id INTEGER, rel_type TEXT)"
    )
    cur.execute("CREATE TABLE morphemes (id INTEGER PRIMARY KEY, form TEXT, kind TEXT, meaning TEXT)")
    cur.execute(
        "CREATE TABLE word_morphemes (word_id INTEGER, morpheme_id INTEGER, position INTEGER)"
    )
    cur.execute(
        "CREATE TABLE doublet_pairs (word_id_a INTEGER, word_id_b INTEGER, shared_root_hint TEXT)"
    )
    summary = "From Greek melas, black, and khole, bile."
    cur.execute(
        "INSERT INTO words VALUES (1, 'melancholy', 'melancholy', 'adj', 4, 46099, ?)",
        (summary,),
    )
    cur.execute("INSERT INTO senses VALUES (1, 0, 'a gloomy mood')")
    cur.execute(
        "INSERT INTO phonetics VALUES (1, 0, 'EH L AH N K AA L IY', 'AA L IY', 'AA IY', 'EH AH AA IY')"
    )
    # PERFECT: same primary + tail. TAIL: same tail only. SLANT: vowels only.
    cur.execute("INSERT INTO words VALUES (2, 'sorrow', 'sorrow', 'noun', 2, 2000, NULL)")
    cur.execute("INSERT INTO words VALUES (3, 'melancholia', 'melancholia', 'noun', 5, 90000, NULL)")
    cur.execute("INSERT INTO words VALUES (4, 'holly', 'holly', 'noun', 2, 1000, NULL)")
    cur.execute(
        "INSERT INTO phonetics VALUES (4, 0, 'EH L AH N K AA L IY', 'AA L IY', 'AA IY', 'EH AH AA IY')"
    )
    cur.execute("INSERT INTO words VALUES (5, 'molly', 'molly', 'noun', 2, 2000, NULL)")
    cur.execute("INSERT INTO phonetics VALUES (5, 0, 'M AA L IY', 'AA L IY', 'AA IY', 'AA IY')")
    cur.execute("INSERT INTO words VALUES (6, 'jolly', 'jolly', 'noun', 2, 3000, NULL)")
    cur.execute("INSERT INTO phonetics VALUES (6, 0, 'JH AA L IY', 'IY AH', 'AA IY', 'AA IY')")
    # Chain: the word's own node (9) -> Middle English (10) -> Old French (11).
    # Sorrow (12) hangs off the same deepest ancestor (11): the root cousin.
    cur.execute(
        "INSERT INTO etymology_nodes VALUES (9, 'en', 'Modern English', 'melancholy', NULL, 1)"
    )
    cur.execute(
        "INSERT INTO etymology_nodes VALUES (10, 'enm', 'Middle English', 'malencolie', NULL, NULL)"
    )
    cur.execute(
        "INSERT INTO etymology_nodes VALUES (11, 'fro', 'Old French', 'melancolie', NULL, NULL)"
    )
    cur.execute(
        "INSERT INTO etymology_nodes VALUES (12, 'en', 'Modern English', 'sorrow', NULL, 2)"
    )
    cur.execute("INSERT INTO etymology_edges VALUES (9, 10, 'inh')")
    cur.execute("INSERT INTO etymology_edges VALUES (10, 11, 'inh')")
    cur.execute("INSERT INTO etymology_edges VALUES (12, 11, 'inh')")
    cur.execute("INSERT INTO morphemes VALUES (1, 'melan-', 'root', 'black')")
    cur.execute("INSERT INTO word_morphemes VALUES (1, 1, 0)")
    cur.execute("INSERT INTO doublet_pairs VALUES (1, 3, NULL)")
    conn.commit()
    return conn


def test_trace_etymology_mirror_matches_runtime():
    cur = _fixture().cursor()
    assert gen.trace_etymology_result(cur, "melancholy", 1, "From Greek melas, black, and khole, bile.") == (
        "ok: Middle English:malencolie() -> Old French:melancolie()"
        " | summary: From Greek melas, black, and khole, bile."
    )


def test_trace_etymology_empty_names_the_word_like_the_runtime():
    cur = _fixture().cursor()
    # Holly has no etymology node and no summary: the empty shape must
    # name the word, exactly as the runtime's okEmpty does.
    assert gen.trace_etymology_result(cur, "holly", 4, "") == (
        "ok: empty — no etymology found for 'holly' in the lexicon"
    )


def test_trace_etymology_chain_only_without_summary():
    cur = _fixture().cursor()
    assert gen.trace_etymology_result(cur, "melancholy", 1, "") == (
        "ok: Middle English:malencolie() -> Old French:melancolie()"
    )


def test_rhymes_mirror_labels_tiers_like_the_runtime():
    cur = _fixture().cursor()
    assert gen.rhymes_for(cur, "melancholy", "EH L AH N K AA L IY", "AA L IY", "AA IY") == [
        ("holly", "PERFECT"),
        ("molly", "TAIL"),
        ("jolly", "SLANT"),
    ]
    assert ", ".join(
        f"{lemma} ({tier})"
        for lemma, tier in gen.rhymes_for(
            cur, "melancholy", "EH L AH N K AA L IY", "AA L IY", "AA IY"
        )
    ) == "holly (PERFECT), molly (TAIL), jolly (SLANT)"


def test_root_cousins_mirror_matches_runtime():
    cur = _fixture().cursor()
    assert gen.root_cousins(cur, 1) == ["sorrow"]


def test_lookup_word_mirror_matches_runtime():
    cur = _fixture().cursor()
    assert gen.lookup_word_result(
        cur, 1, "melancholy", "adj", 4, "a gloomy mood",
        "From Greek melas, black, and khole, bile.",
    ) == (
        "ok: melancholy (adj, 4 syl): a gloomy mood"
        " | etym: From Greek melas, black, and khole, bile."
        " | morph: melan- (root) | doublets: melancholia"
    )


def test_lookup_word_mirror_lists_extra_senses_like_the_runtime():
    # MC-m4: the runtime returns up to SENSE_LIMIT senses; the mirror
    # queries the same senses, so the numbered section must match too.
    conn = _fixture()
    cur = conn.cursor()
    cur.execute("INSERT INTO senses VALUES (1, 1, 'a pensive sadness')")
    cur.execute("INSERT INTO senses VALUES (1, 2, 'a medieval humour of black bile')")
    conn.commit()
    assert gen.lookup_word_result(
        cur, 1, "melancholy", "adj", 4, "a gloomy mood",
        "From Greek melas, black, and khole, bile.",
    ) == (
        "ok: melancholy (adj, 4 syl): a gloomy mood"
        " | senses: 2. a pensive sadness; 3. a medieval humour of black bile"
        " | etym: From Greek melas, black, and khole, bile."
        " | morph: melan- (root) | doublets: melancholia"
    )
