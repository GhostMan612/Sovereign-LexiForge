-- Copyright (c) 2026 Glenn Lee Clark IV
-- SPDX-License-Identifier: MIT

-- Schema-shape decisions recorded here (C2-B04). The table DDL below is
-- pinned by etl/test_fixture_drift.py against the Kotlin test fixtures,
-- so a shape change here must move the fixtures in the same PR; these
-- notes record the decisions so a reader does not re-litigate them.
--
-- FTS5 shape (m19, KG-m6, KG-P11 — decision recorded, no DDL change):
-- lexicon_fts stays CONTENT-STORING. External-content FTS5 is structurally
-- impossible for this table: `definitions` is a computed GROUP_CONCAT over
-- senses, not a column in any content table, so there is no content table
-- to map it to. The duplication cost is measured on every build instead
-- (build_lexicon.py finalize_db prints the FTS5 rebuild time, row count
-- and DB byte delta — PF-m13). Wave-2 Spec 3 recommends no migration
-- (saving ~23 MB on the slim asset); no sync triggers are needed because
-- finalize_db() rebuilds the index wholesale (DELETE + INSERT ... SELECT).
--
-- STRICT (m23 — decided, no retrofit): wave-2 Spec 8 — STRICT on *new*
-- tables going forward, no retrofit of the tables below. The same retrofit
-- (SQ-m8/m9, incl. WITHOUT ROWID on the four junction tables) stays
-- SQ-P7/D1-gated; if that gate call goes the other way it revisits this
-- note. Do not add STRICT/WITHOUT ROWID here without that call.
--
-- Source attribution (OE-m10): ontology_edges.source is the only per-row
-- source column because ontology_edges is the only multi-source table
-- ('oewn' vs 'wikt'). Every other table is single-source on the shipped
-- build path (Kaikki for words/senses/etymology/morphemes/doublets, CMU
-- for phonetics); the staged pipeline's multi-input builds are dev-only.
-- If a staged input ever ships, revisit per-row source then.
--
-- user_version (KG-M6 — decided, do NOT set): PRAGMA user_version is
-- intentionally unused and stays 0 in shipped assets; db_meta is the
-- version source (LexiconRepository.kt, EXPECTED_SCHEMA_VERSION). The
-- remaining KG-M6 half — a SHA-256 release manifest — is written by
-- build_lexicon.py build() as <out>.sha256 (KG-P7); this file sets no
-- user_version.

PRAGMA foreign_keys = ON;

CREATE TABLE db_meta (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE words (
    id INTEGER PRIMARY KEY,
    lemma TEXT NOT NULL,
    lemma_lower TEXT NOT NULL,
    pos TEXT NOT NULL,                  -- noun, verb, adj, adv, intj, other
    ipa TEXT,
    syllable_text TEXT,                 -- e.g. "mel·an·chol·y" for Sound-It-Out UI
    syllable_count INTEGER,
    stress_pattern TEXT,                -- e.g. "1020" (1=primary, 2=secondary, 0=unstressed)
    freq_rank INTEGER NOT NULL DEFAULT 80000,  -- SW-L3: was 999999, the same
    -- value as the wordfreq-missing fallback sentinel (build_lexicon.py
    -- SENTINEL_FREQ_RANK). That made "no rank supplied" indistinguishable
    -- from "degraded build", so check_rank_distribution() could not gate on
    -- it exactly. 80000 is wordfreq's own rank for an unknown word
    -- (zipf_frequency() returns 0.0 -> int((8.0 - 0.0) * 10000)), i.e. the
    -- honest "no frequency information" value. All production inserts set
    -- freq_rank explicitly, so no shipped row changes; the app fingerprint
    -- (REQUIRED_COLUMNS) checks column names only and is unaffected.
    first_era TEXT,                     -- e.g. "14c Middle English", "Old English"
    etymology_summary TEXT,
    UNIQUE(lemma_lower, pos)
);

CREATE TABLE senses (
    id INTEGER PRIMARY KEY,
    word_id INTEGER NOT NULL REFERENCES words(id),
    sense_order INTEGER NOT NULL,
    definition TEXT NOT NULL,
    tags TEXT,                          -- pipe-delimited: "archaic|poetic|slang"
    example TEXT,
    -- OE-D5: one row per (word, sense position). Duplicate Kaikki entries
    -- for the same (lemma, pos) previously re-inserted identical senses.
    UNIQUE(word_id, sense_order)
);

CREATE TABLE phonetics (
    id INTEGER PRIMARY KEY,
    word_id INTEGER NOT NULL REFERENCES words(id),
    pron_variant INTEGER NOT NULL DEFAULT 0,
    arpabet TEXT NOT NULL,              -- "M EH1 L AH0 N K AA2 L IY0"
    rhyme_key_primary TEXT NOT NULL,    -- from last '1' vowel to end (digits stripped)
    rhyme_key_tail TEXT NOT NULL,       -- from last '1' or '2' vowel to end (digits stripped)
    vowel_skeleton TEXT NOT NULL,       -- all vowels, e.g. "EH AH AA IY"
    tail_vowels TEXT NOT NULL,          -- last 2 vowels, e.g. "AA IY" (slant/assonance)
    consonant_tail TEXT NOT NULL,       -- trailing consonants after last vowel
    onset TEXT NOT NULL,                -- leading consonants before first vowel (alliteration)
    -- OE-D5: one pronunciation per (word, variant). Duplicate ids in
    -- lemma_to_ids previously fan-out-inserted identical rows.
    UNIQUE(word_id, pron_variant)
);

CREATE TABLE ontology_edges (
    src_word_id INTEGER NOT NULL REFERENCES words(id),
    dst_word_id INTEGER NOT NULL REFERENCES words(id),
    rel_type TEXT NOT NULL,             -- SYN, ANT, HYPER, HYPO, MERO, HOLO, DERIVED
    source TEXT NOT NULL,               -- 'oewn' or 'wikt'
    PRIMARY KEY (src_word_id, dst_word_id, rel_type)
);

-- Deep Etymology Layer 1: Lineage & Cognate Graph
CREATE TABLE etymology_nodes (
    id INTEGER PRIMARY KEY,
    lang_code TEXT NOT NULL,            -- 'en', 'enm', 'fro', 'la', 'grc', 'gem-pro', 'ine-pro'
    era_label TEXT NOT NULL DEFAULT 'Historical',
    lemma TEXT NOT NULL,
    gloss TEXT,                         -- short English meaning of the ancient root
    word_id INTEGER REFERENCES words(id),
    UNIQUE(lang_code, lemma)
);

CREATE TABLE etymology_edges (
    child_id INTEGER NOT NULL REFERENCES etymology_nodes(id),
    parent_id INTEGER NOT NULL REFERENCES etymology_nodes(id),
    rel_type TEXT NOT NULL,             -- 'inh', 'bor', 'der', 'cog', 'calque'
    PRIMARY KEY (child_id, parent_id, rel_type)
);

-- Deep Etymology Layer 2: Proto-Indo-European Root Atlas
CREATE TABLE pie_roots (
    id INTEGER PRIMARY KEY,
    root_lemma TEXT NOT NULL UNIQUE,    -- e.g. "*ḱḗr"
    core_meaning TEXT NOT NULL,         -- e.g. "heart"
    notes TEXT,
    etym_node_id INTEGER REFERENCES etymology_nodes(id)
);

-- Deep Etymology Layer 3: Morpheme & Affix Decomposition
CREATE TABLE morphemes (
    id INTEGER PRIMARY KEY,
    form TEXT NOT NULL,                 -- e.g. "melan-", "-choly", "petr-"
    kind TEXT NOT NULL,                 -- 'prefix', 'root', 'suffix', 'combining'
    origin_lang TEXT,
    meaning TEXT,
    UNIQUE(form, kind)
);

CREATE TABLE word_morphemes (
    word_id INTEGER NOT NULL REFERENCES words(id),
    morpheme_id INTEGER NOT NULL REFERENCES morphemes(id),
    position INTEGER NOT NULL,
    PRIMARY KEY (word_id, morpheme_id, position)
);

-- Deep Etymology Layer 4: Etymological Doublets (e.g. fragile <-> frail, guard <-> ward)
CREATE TABLE doublet_pairs (
    word_id_a INTEGER NOT NULL REFERENCES words(id),
    word_id_b INTEGER NOT NULL REFERENCES words(id),
    shared_root_hint TEXT,
    PRIMARY KEY (word_id_a, word_id_b)
);

-- Instant prefix lookup + reverse-dictionary search
CREATE VIRTUAL TABLE lexicon_fts USING fts5(
    word_id UNINDEXED,
    lemma,
    definitions,
    tokenize = 'porter unicode61'
);
