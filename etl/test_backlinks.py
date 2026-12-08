#!/usr/bin/env python3
"""Backlink tests for queries.py (L3 backlinks, ETL side).

In-memory fixture DB built from ``etl/schema.sql`` + a small seed, plus a
larger seeded lexicon for the inverse-join timing test. Covers acceptance
criteria 1, 2, 3, 5, 6, 7 and 10 (see BUILD-NOTES.md coverage map);
criteria 4, 8 and 9 are VM/Room tests on the Kotlin side and criterion 11
is inspection (no source-app identifiers anywhere in the diff).

Fixture lexicon (word ids are pinned by the tests):

    1 alpha (noun)      <- the target word W in most tests
    2 alpha (verb)      <- same-lemma multi-POS id of W
    3 beta  (noun)      <- SYN alias of W (edge 1 -> 3 SYN)
    4 gamma (noun)      <- ontology referrer: 4 -> 1 HYPER
    5 delta (noun)      <- ontology referrer: 5 -> 1 HYPO and 5 -> 2 HYPO
                           (same-lemma expansion: edge_count 2)
    6 zeta  (noun)      <- alias referrer: 6 -> 3 HYPER (links to the alias)
    7 eta   (noun)      <- forward edge 7 -> 4 HYPER; unlinked mention of W
    8 theta (noun)      <- doublet partner of W (pair 1, 8); its etymology
                           node is a child of eta's node (ancestor test)
    9 iota  (noun)      <- etymology referrer: node child of W's node
    10 kappa (noun)     <- A in the A -> B -> C chain (10 -> 11 -> 12)
    11 lambda (noun)    <- B in the chain; unlinked mention of W
    12 mu    (noun)     <- C in the chain
    13 nu    (noun)     <- no edges at all (zero-count case)

Self edges that must never appear: 1 -> 1 HYPER and 2 -> 1 HYPER (the
latter is a same-lemma id, excluded by the alias expansion, not just by
a ``src <> word_id`` check).
"""

import sqlite3
import time
from pathlib import Path

import pytest

import queries

SCHEMA_SQL = Path(__file__).with_name("schema.sql")
if not SCHEMA_SQL.exists():
    # Work-dir copy: the ground schema lives next to this work dir.
    SCHEMA_SQL = Path(__file__).resolve().parent.parent / "ground" / "etl_schema.sql"

# Shipped index inventory, verbatim from build_lexicon.LEXICON_INDEXES at
# main 16f9677d (pinned by etl/test_query_plans.py). The timing fixture
# applies it so the inverse join plans the way the shipped asset does;
# the dst-first ontology index (idx_onto_rev) is the one this feature
# depends on.
_SHIPPED_INDEXES = [
    "CREATE INDEX IF NOT EXISTS idx_words_lemma ON words(lemma_lower, freq_rank)",
    "CREATE INDEX IF NOT EXISTS idx_senses_word ON senses(word_id, sense_order)",
    "CREATE INDEX IF NOT EXISTS idx_phon_word ON phonetics(word_id)",
    "CREATE INDEX IF NOT EXISTS idx_phon_rhyme_pri ON phonetics(rhyme_key_primary)",
    "CREATE INDEX IF NOT EXISTS idx_phon_rhyme_tail ON phonetics(rhyme_key_tail)",
    "CREATE INDEX IF NOT EXISTS idx_phon_slant ON phonetics(tail_vowels)",
    "CREATE INDEX IF NOT EXISTS idx_phon_onset ON phonetics(onset)",
    "CREATE INDEX IF NOT EXISTS idx_onto_src ON ontology_edges(src_word_id, rel_type)",
    "CREATE INDEX IF NOT EXISTS idx_onto_rev ON ontology_edges(dst_word_id, rel_type, src_word_id, source)",
    "CREATE INDEX IF NOT EXISTS idx_etym_parent ON etymology_edges(parent_id)",
    "CREATE INDEX IF NOT EXISTS idx_etym_parent_cov ON etymology_edges(parent_id, rel_type, child_id)",
    "CREATE INDEX IF NOT EXISTS idx_etym_word ON etymology_nodes(word_id)",
    "CREATE INDEX IF NOT EXISTS idx_word_morph ON word_morphemes(word_id, position)",
    "CREATE INDEX IF NOT EXISTS idx_doublet_b ON doublet_pairs(word_id_b, word_id_a)",
]

_WORDS = [
    (1, "alpha", "alpha", "noun"),
    (2, "alpha", "alpha", "verb"),
    (3, "beta", "beta", "noun"),
    (4, "gamma", "gamma", "noun"),
    (5, "delta", "delta", "noun"),
    (6, "zeta", "zeta", "noun"),
    (7, "eta", "eta", "noun"),
    (8, "theta", "theta", "noun"),
    (9, "iota", "iota", "noun"),
    (10, "kappa", "kappa", "noun"),
    (11, "lambda", "lambda", "noun"),
    (12, "mu", "mu", "noun"),
    (13, "nu", "nu", "noun"),
]

_SENSES = [
    (1, 1, 0, "alpha is the first letter of the Greek alphabet"),
    (2, 2, 0, "to alpha as a verb, to begin"),
    (3, 3, 0, "beta is the second letter"),
    (4, 4, 0, "gamma is the third letter"),
    (5, 5, 0, "delta is the fourth letter and alpha is mentioned here"),
    (6, 6, 0, "zeta is the last letter and alpha appears in this definition"),
    (7, 7, 0, "eta comes after zeta and alpha is discussed here"),
    (8, 8, 0, "theta is the eighth letter"),
    (9, 9, 0, "iota is the ninth letter"),
    (10, 10, 0, "kappa is the tenth letter"),
    (11, 11, 0, "lambda is the eleventh letter and alpha appears here"),
    (12, 12, 0, "mu is the twelfth letter"),
    (13, 13, 0, "nu is the thirteenth letter"),
]

_ONTOLOGY_EDGES = [
    (1, 3, "SYN", "wikt"),    # alias edge: beta is a SYN alias of alpha
    (1, 1, "HYPER", "wikt"),  # self-loop: must never appear as a backlink
    (2, 1, "HYPER", "wikt"),  # same-lemma id -> W: self via alias expansion
    (4, 1, "HYPER", "wikt"),
    (5, 1, "HYPO", "wikt"),
    (5, 2, "HYPO", "wikt"),   # delta links to BOTH same-lemma ids
    (6, 3, "HYPER", "wikt"),  # zeta links to the alias, not to W directly
    (7, 4, "HYPER", "wikt"),  # eta references gamma (ancestor test)
    (10, 11, "HYPER", "wikt"),  # A -> B
    (11, 12, "HYPER", "wikt"),  # B -> C
]

# Etymology nodes: 101 = alpha's node, 103 = eta's node, 104 = theta's
# node (child of eta's), 109 = iota's node (child of alpha's).
_ETYMOLOGY_NODES = [
    (101, "en", "Modern English", "alpha", None, 1),
    (103, "en", "Modern English", "eta", None, 7),
    (104, "en", "Modern English", "theta", None, 8),
    (109, "en", "Modern English", "iota", None, 9),
]

_ETYMOLOGY_EDGES = [
    (104, 103, "der"),  # theta's parent is eta (ancestor chain)
    (109, 101, "der"),  # iota's parent is alpha (etymology backlink)
]


def build_fixture_db() -> sqlite3.Connection:
    """Small in-memory lexicon: schema.sql + the seed above + FTS5 rows."""
    conn = sqlite3.connect(":memory:")
    conn.executescript(SCHEMA_SQL.read_text(encoding="utf-8"))
    cur = conn.cursor()
    cur.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos) VALUES (?,?,?,?)",
        _WORDS,
    )
    cur.executemany(
        "INSERT INTO senses (id, word_id, sense_order, definition) VALUES (?,?,?,?)",
        _SENSES,
    )
    cur.executemany("INSERT INTO ontology_edges VALUES (?,?,?,?)", _ONTOLOGY_EDGES)
    cur.executemany(
        "INSERT INTO etymology_nodes VALUES (?,?,?,?,?,?)", _ETYMOLOGY_NODES
    )
    cur.executemany("INSERT INTO etymology_edges VALUES (?,?,?)", _ETYMOLOGY_EDGES)
    cur.execute("INSERT INTO doublet_pairs VALUES (1, 8, NULL)")
    cur.execute("DELETE FROM lexicon_fts")
    cur.execute(
        "INSERT INTO lexicon_fts (word_id, lemma, definitions)"
        " SELECT w.id, w.lemma, GROUP_CONCAT(s.definition, ' | ')"
        " FROM words w JOIN senses s ON s.word_id = w.id GROUP BY w.id"
    )
    conn.commit()
    return conn


def build_large_db(word_count: int = 5000, referrers: int = 1999) -> sqlite3.Connection:
    """Larger seeded lexicon for the timing test: ``referrers`` words link
    to word 1, plus a chain of ontology edges across the rest."""
    conn = sqlite3.connect(":memory:")
    conn.executescript(SCHEMA_SQL.read_text(encoding="utf-8"))
    cur = conn.cursor()
    cur.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos) VALUES (?,?,?,?)",
        [(i, f"word{i:05d}", f"word{i:05d}", "noun") for i in range(1, word_count + 1)],
    )
    cur.execute("UPDATE words SET lemma = 'alpha', lemma_lower = 'alpha' WHERE id = 1")
    cur.executemany(
        "INSERT INTO ontology_edges VALUES (?,?,?,?)",
        [(i, 1, "HYPER", "wikt") for i in range(2, referrers + 2)]
        + [(i, i + 1, "HYPER", "wikt") for i in range(2, word_count)],
    )
    for ddl in _SHIPPED_INDEXES:
        cur.execute(ddl)
    conn.commit()
    cur.execute("ANALYZE")
    conn.commit()
    return conn


@pytest.fixture()
def db():
    conn = build_fixture_db()
    yield conn
    conn.close()


def _matches(effective: set[int], include: set[int], exclude: set[int]) -> bool:
    """The filter predicate from the design doc (DQ5), in set terms:
    include is AND (all include terms present), exclude is NONE."""
    return include <= effective and not (exclude & effective)


# ---------------------------------------------------------------------------
# Criterion 1 — exact backlink set (no self, no hidden)
# ---------------------------------------------------------------------------


def test_backlinks_exact_set_no_self(db):
    assert queries.backlinks(db, 1) == [
        (5, "delta", "HYPO", 2),
        (4, "gamma", "HYPER", 1),
        (9, "iota", "der", 1),
        (8, "theta", "DOUBLET", 1),
        (6, "zeta", "HYPER", 1),
    ]


def test_backlinks_unknown_word_is_empty(db):
    assert queries.backlinks(db, 999) == []
    assert queries.backlink_counts(db, 999) == {
        "total": 0,
        "ontology": 0,
        "etymology": 0,
        "doublet": 0,
    }


def test_backlinks_excluded_ids(db):
    assert [row[0] for row in queries.backlinks(db, 1, excluded_ids=(5, 6))] == [4, 9, 8]
    assert queries.backlinks(db, 1, excluded_ids=(4, 5, 6, 8, 9)) == []


# ---------------------------------------------------------------------------
# Criterion 2 — alias links appear (SYN + same-lemma multi-POS)
# ---------------------------------------------------------------------------


def test_resolve_alias_target_ids(db):
    # W=1: same-lemma ids {1, 2} + SYN dst {3} (+ SYN src to W: none extra).
    assert queries.resolve_alias_target_ids(db, 1) == {1, 2, 3}
    # beta=3: same-lemma {3} + SYN src to it {1}.
    assert queries.resolve_alias_target_ids(db, 3) == {1, 3}
    # gamma=4: no aliases.
    assert queries.resolve_alias_target_ids(db, 4) == {4}


def test_alias_link_appears_as_backlink(db):
    # zeta links to beta (the SYN alias of alpha), never to alpha itself,
    # yet appears in alpha's backlinks via the alias expansion.
    referrers = {row[0] for row in queries.backlinks(db, 1)}
    assert 6 in referrers
    # And the same-lemma expansion counts delta's two edges (to id 1 and
    # to id 2) as one referrer with edge_count 2.
    delta = [row for row in queries.backlinks(db, 1) if row[0] == 5]
    assert delta == [(5, "delta", "HYPO", 2)]


# ---------------------------------------------------------------------------
# Criterion 3 — unlinked/linked disjointness
# ---------------------------------------------------------------------------


def test_unlinked_mentions_exact_set(db):
    mentions = queries.unlinked_mentions(db, "alpha", 1)
    assert {row[0] for row in mentions} == {7, 11}
    for _src_id, _lemma, snippet in mentions:
        assert "alpha" in snippet.lower()
        assert "<b>" in snippet and "</b>" in snippet


def test_unlinked_and_linked_are_disjoint(db):
    linked = {row[0] for row in queries.backlinks(db, 1)}
    unlinked = {row[0] for row in queries.unlinked_mentions(db, "alpha", 1)}
    assert linked & unlinked == set()
    # delta and zeta both mention alpha in their definitions but link to
    # it (zeta via the alias), so they are linked-only, never unlinked.
    assert 5 in linked and 5 not in unlinked
    assert 6 in linked and 6 not in unlinked
    # The word itself and its same-lemma other-POS id are in neither list.
    assert 1 not in linked and 1 not in unlinked
    assert 2 not in linked and 2 not in unlinked


def test_unlinked_mentions_excluded_ids(db):
    mentions = queries.unlinked_mentions(db, "alpha", 1, excluded_ids=(7,))
    assert [row[0] for row in mentions] == [11]


# ---------------------------------------------------------------------------
# Criterion 5 — include/exclude semantics
# ---------------------------------------------------------------------------


def test_effective_references_forward_edges(db):
    # Transitive closure: eta -> gamma -> alpha -> {beta (SYN), theta
    # (doublet)}; the chain keeps going past the first hop.
    assert queries.effective_references(db, 7) == {1, 3, 4, 8}
    assert queries.effective_references(db, 10) == {11, 12}
    assert queries.effective_references(db, 13) == set()


def test_include_exclude_semantics(db):
    eff_theta = queries.effective_references(db, 8)
    assert _matches(eff_theta, {4}, set()) is True
    assert _matches(eff_theta, {11}, set()) is False
    # Exclude is NONE: eta (7) is in theta's effective set, so excluding
    # it fails the match even though the include term is present.
    assert _matches(eff_theta, {4}, {7}) is False
    assert _matches(eff_theta, set(), {7}) is False
    assert _matches(eff_theta, set(), {99}) is True


# ---------------------------------------------------------------------------
# Criterion 6 — ancestor-inheritance
# ---------------------------------------------------------------------------


def test_ancestor_inheritance(db):
    # theta (8) has no own forward ontology edge; its etymology parent is
    # eta (7), which references gamma (4), which references alpha (1),
    # which references beta (3). Theta inherits the whole chain.
    assert queries.effective_references(db, 8) == {1, 3, 4, 7}
    assert _matches(queries.effective_references(db, 8), {4}, set()) is True
    # The inheritance is transitive through the doublet edge too: alpha
    # (1) -> theta (8, doublet) -> eta (7, etymology parent) -> gamma (4).
    assert queries.effective_references(db, 1) == {3, 4, 7, 8}


# ---------------------------------------------------------------------------
# Criterion 7 — A -> B -> C exclusion-pruning
# ---------------------------------------------------------------------------


def test_exclusion_pruning_chain(db):
    assert queries.effective_references(db, 10) == {11, 12}
    # Excluding B (11) means C (12) is never reached: B is never
    # included and never expanded through.
    assert queries.effective_references(db, 10, excluded_ids=(11,)) == set()
    assert _matches(
        queries.effective_references(db, 10, excluded_ids=(11,)), {12}, set()
    ) is False
    # Excluding only C still reaches B.
    assert queries.effective_references(db, 10, excluded_ids=(12,)) == {11}
    # Same pruning shape through the doublet/etymology path of word 1:
    # excluding theta (8) cuts off eta (7) and gamma (4) as well.
    assert queries.effective_references(db, 1, excluded_ids=(8,)) == {3}
    # An excluded start word has no effective references at all.
    assert queries.effective_references(db, 10, excluded_ids=(10,)) == set()


# ---------------------------------------------------------------------------
# Count query (criterion 8's gate, DQ8)
# ---------------------------------------------------------------------------


def test_backlink_counts(db):
    assert queries.backlink_counts(db, 1) == {
        "total": 5,
        "ontology": 3,
        "etymology": 1,
        "doublet": 1,
    }
    # total equals the backlink list length while under the LIMIT 40.
    assert queries.backlink_counts(db, 1)["total"] == len(queries.backlinks(db, 1))
    assert queries.backlink_counts(db, 13) == {
        "total": 0,
        "ontology": 0,
        "etymology": 0,
        "doublet": 0,
    }
    assert queries.backlinks(db, 13) == []
    assert queries.unlinked_mentions(db, "nu", 13) == []


# ---------------------------------------------------------------------------
# Criterion 10 — inverse-join performance (no text scan at display time)
# ---------------------------------------------------------------------------

# Stated bound for the backlink query on the 5,000-word seeded lexicon
# with 1,999 referrers to word 1 (LIMIT 40 applies to the returned list,
# the traversal still resolves the full referrer set). The query is an
# indexed inverse join, not a text scan; on this VM it runs in a few ms.
_BACKLINK_TIME_BOUND_S = 1.0


def test_backlink_query_has_no_text_scan_and_is_fast():
    conn = build_large_db()
    try:
        traced: list[str] = []
        conn.set_trace_callback(traced.append)
        t0 = time.perf_counter()
        rows = queries.backlinks(conn, 1)
        dt = time.perf_counter() - t0
        conn.set_trace_callback(None)
        assert len(rows) == 40  # LIMIT 40, from 1,999 referrers
        assert dt < _BACKLINK_TIME_BOUND_S, f"backlinks took {dt:.3f}s"
        backlink_sql = "\n".join(traced)
        assert "lexicon_fts" not in backlink_sql
        assert "MATCH" not in backlink_sql
    finally:
        conn.close()
