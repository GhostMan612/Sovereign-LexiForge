-- Copyright (c) 2026 Glenn Lee Clark IV
-- SPDX-License-Identifier: MIT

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
    example TEXT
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
    onset TEXT NOT NULL                 -- leading consonants before first vowel (alliteration)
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
