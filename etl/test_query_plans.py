#!/usr/bin/env python3
"""Query-plan verification harness (PF-2: PF-M12, PF-M15, PF-m10, PF-m11, PF-m12).

Runs EXPLAIN QUERY PLAN for the seven hot lexicon queries against a synthetic
scratch database (never the shipped asset) and asserts each plan uses an
index instead of a full-table scan.

Corrected assertion (SQ-M5 — do NOT use the book's version)
-----------------------------------------------------------
The Performance Profiling book's printed assertion,
``assert "SCAN" not in plan``, rejects ``SCAN … USING COVERING INDEX`` —
the fastest scan form — because it substring-matches ``SCAN`` over the
joined plan. Two plans in this repo would trip it (the doublet query and
``wordOfTheDay``). The corrected gate, per plan-detail-line:

* fail only on a detail line that is exactly ``SCAN <table>`` — a bare scan
  of a base table with no ``USING … INDEX`` clause;
* pass when at least one detail line shows ``SEARCH``, ``USING COVERING
  INDEX``, or ``MULTI-INDEX OR``;
* a bare ``SCAN`` of a recursive-CTE working table (``SCAN d`` / ``SCAN l``)
  or of a materialized subquery (``SCAN m``) is not a base-table scan and
  must be allow-listed per query with a reason, never silently ignored.

The index inventory under test is ``build_lexicon.LEXICON_INDEXES`` — the
14 indexes ``finalize_db`` creates in the shipped asset — not
``etl/schema.sql``, which carries zero ``CREATE INDEX`` (H-SQ-2).

What this gate does NOT prove
-----------------------------
* No live-device measurement exists for any perf claim in this repo: these
  are planner proofs on a synthetic fixture, not timings on the Moto G.
* The fixture is small (~3,000 words) and synthetic; plans on the 933k-word
  full asset can differ. The gate pins the *shape* (SEARCH vs bare SCAN),
  not the latency. ``etl/queries.py`` remains the timing harness and
  its numbers are re-baselined separately (PF-7).
* ``PRAGMA cache_size`` is deliberately unset here: the A/B that picks a
  size is a device measurement (see
  ``docs/benchmarks/cache-size-ab-runbook.md``), not a value from the book.

Sequencing notes
----------------
* SQ-P6 adds gate content (more queries) on top of this harness; it does not
  rebuild it.
* KG-P1 owns the cycle guard for the two recursive CTEs; PF-2 owns only the
  ``LIMIT`` half (``findRootCousins`` gains a ``limit`` parameter, default
  100, applied after ``GROUP BY`` so dedup happens first). The SQL strings
  below mirror ``LexiconRepository.kt``'s query shape, including the new
  LIMIT; KG-P1's ``path``/``instr()`` cycle guard is omitted — it does not
  change any gated plan (verified for findRootCousins both ways).
* KG-P2's two covering indexes (``idx_onto_rev``, ``idx_etym_parent_cov``)
  landed on main and are in the inventory below (count pin 13 after
  SQ-m2's ``idx_etym_child`` drop); the slim-build DELETE plan moves with
  them.
"""

import re
import sqlite3
from pathlib import Path

import pytest

import build_lexicon as builder

SCHEMA_SQL = Path(__file__).with_name("schema.sql")

# ---------------------------------------------------------------------------
# Corrected plan gate (SQ-M5)
# ---------------------------------------------------------------------------

_BARE_SCAN_RE = re.compile(r"^SCAN (\S+)$")


def plan_detail_lines(conn: sqlite3.Connection, sql: str, args=()) -> list[str]:
    """EXPLAIN QUERY PLAN detail strings for one query."""
    return [row[3] for row in conn.execute("EXPLAIN QUERY PLAN " + sql, args)]


def bare_scans(detail_lines: list[str]) -> list[str]:
    """Tables a plan bare-scans: detail lines that are exactly ``SCAN <table>``.

    Lines with a ``USING … INDEX`` clause, ``SCAN … VIRTUAL TABLE INDEX``
    (FTS5), ``SCAN CONSTANT ROW``, and ``MULTI-INDEX OR`` legs do not match.
    """
    return [
        match.group(1)
        for line in detail_lines
        if (match := _BARE_SCAN_RE.match(line)) is not None
    ]


def assert_plan_gate(
    detail_lines: list[str],
    *,
    query_name: str,
    allow_bare_scans: dict[str, str] | None = None,
) -> None:
    """Assert a plan uses an index; fail only on disallowed bare scans.

    ``allow_bare_scans`` maps a bare-scanned table/alias to the reason it is
    acceptable (recursive-CTE working table, materialized subquery, or a
    documented planner choice). Every entry must be used: an allow-list entry
    that matches nothing fails, so a plan improvement that removes the scan
    cannot leave a stale excuse behind.
    """
    allowed = allow_bare_scans or {}
    scans = bare_scans(detail_lines)
    disallowed = [table for table in scans if table not in allowed]
    assert not disallowed, (
        f"{query_name}: bare SCAN of {disallowed} in plan:\n"
        + "\n".join(f"    {line}" for line in detail_lines)
    )
    unused = [table for table in allowed if table not in scans]
    assert not unused, (
        f"{query_name}: allow-listed bare scan {unused} no longer appears — "
        "remove the entry (the plan improved) instead of carrying it"
    )
    indexed = any(
        "SEARCH" in line or "USING COVERING INDEX" in line or "MULTI-INDEX OR" in line
        for line in detail_lines
    )
    assert indexed, (
        f"{query_name}: no SEARCH / COVERING INDEX / MULTI-INDEX OR in plan:\n"
        + "\n".join(f"    {line}" for line in detail_lines)
    )


# ---------------------------------------------------------------------------
# Fixture: synthetic lexicon, shipped indexes, ANALYZE
# ---------------------------------------------------------------------------

# Rhyme keys of the probe word 'melancholy' (id 1), shared by every 7th word.
_RHYME_PRIMARY = "EH L AH N K AA L IY"
_RHYME_TAIL = "AA L IY"
_TAIL_VOWELS = "AA IY"


@pytest.fixture(scope="module")
def plan_db(tmp_path_factory):
    """Scratch DB from schema.sql + synthetic corpus + shipped indexes."""
    db_path = tmp_path_factory.mktemp("plan_gate") / "plan.db"
    conn = sqlite3.connect(db_path)
    conn.executescript(SCHEMA_SQL.read_text(encoding="utf-8"))
    cur = conn.cursor()
    word_count = 3000
    words = [
        (
            i,
            f"word{i:04d}",
            f"word{i:04d}",
            "noun",
            None,
            "a-b",
            2,
            "10",
            i % 80000,
            "Modern English",
            "summary",
        )
        for i in range(1, word_count + 1)
    ]
    words[0] = (
        1,
        "melancholy",
        "melancholy",
        "noun",
        "/x/",
        "mel-an-chol-y",
        4,
        "1020",
        46099,
        "Modern English",
        "summary",
    )
    cur.executemany("INSERT INTO words VALUES (?,?,?,?,?,?,?,?,?,?,?)", words)
    phonetics = []
    for i in range(1, word_count + 1):
        if i % 7 == 0:
            primary, tail, vowels = _RHYME_PRIMARY, _RHYME_TAIL, _TAIL_VOWELS
        else:
            primary, tail, vowels = f"K{i % 97} AA L IY", f"T{i % 89} IY", f"V{i % 53}"
        phonetics.append(
            (i, i, 0, "M EH1 L", primary, tail, "EH AH AA IY", vowels, "", "M")
        )
    cur.executemany(
        "INSERT INTO phonetics "
        "(id, word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail,"
        " vowel_skeleton, tail_vowels, consonant_tail, onset) "
        "VALUES (?,?,?,?,?,?,?,?,?,?)",
        phonetics,
    )
    cur.executemany(
        "INSERT INTO senses VALUES (?,?,?, ?, '', '')",
        [
            (i, i, 0, f"definition of word{i:04d} about rain and sorrow")
            for i in range(1, word_count + 1)
        ],
    )
    # Synonym legs: two oewn edges (excluded by the leg's source filter) and
    # two curated edges, so the shape matches production.
    cur.executemany(
        "INSERT INTO ontology_edges VALUES (?,?,?,?)",
        [(1, 2, "SYN", "oewn"), (1, 3, "SYN", "oewn"), (1, 4, "SYN", "seed")]
        + [(i, i + 1, "SYN", "oewn") for i in range(10, 500)],
    )
    # Etymology: a 12-node chain for traceEtymology, plus a PIE root (9000)
    # with 400 modern descendants for findRootCousins.
    nodes = [(i, "en", "Modern English", f"word{i:04d}", None, i) for i in range(1, 13)]
    nodes.append((9000, "ine-pro", "Proto-Indo-European", "*root", "core meaning", None))
    nodes += [
        (9100 + i, "en", "Modern English", f"word{i:04d}", None, i)
        for i in range(100, 500)
    ]
    cur.executemany("INSERT INTO etymology_nodes VALUES (?,?,?,?,?,?)", nodes)
    edges = [(i, i + 1, "der") for i in range(1, 12)]
    edges += [(9100 + i, 9000, "der") for i in range(100, 500)]
    cur.executemany("INSERT INTO etymology_edges VALUES (?,?,?)", edges)
    cur.executemany(
        "INSERT INTO doublet_pairs VALUES (?,?,?)",
        [(i, i + 1, None) for i in range(1, 100)],
    )
    cur.execute("DELETE FROM lexicon_fts")
    cur.execute(
        "INSERT INTO lexicon_fts (word_id, lemma, definitions)"
        " SELECT w.id, w.lemma, GROUP_CONCAT(s.definition, ' | ')"
        " FROM words w JOIN senses s ON s.word_id = w.id GROUP BY w.id"
    )
    for ddl in builder.LEXICON_INDEXES:
        cur.execute(ddl)
    conn.commit()
    cur.execute("ANALYZE")
    conn.commit()
    yield conn
    conn.close()


# ---------------------------------------------------------------------------
# Hot-query SQL, mirrored verbatim from LexiconRepository.kt
# ---------------------------------------------------------------------------

WORDS_LOOKUP_SQL = (
    "SELECT id, lemma, pos, ipa, syllable_text, syllable_count, stress_pattern"
    " FROM words WHERE lemma_lower = ?"
)

FIND_RHYMES_SQL = """SELECT id, lemma, syllable_count, stress_pattern, tier,
                      MIN(
                          tier * 1000000000000000 +
                          is_upper * 100000000000000 +
                          freq_clamped * 10000000 +
                          id
                      ) AS rank_key
               FROM (
                   SELECT w.id AS id,
                          w.lemma AS lemma,
                          w.lemma_lower AS lemma_lower,
                          w.syllable_count AS syllable_count,
                          w.stress_pattern AS stress_pattern,
                          CASE WHEN p.rhyme_key_primary = ? THEN 1
                               WHEN p.rhyme_key_tail = ? THEN 2
                               ELSE 3 END AS tier,
                          CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END AS is_upper,
                          CASE WHEN w.freq_rank < 0 THEN 0
                               WHEN w.freq_rank > 9999999 THEN 9999999
                               ELSE w.freq_rank END AS freq_clamped
                   FROM phonetics p
                   JOIN words w ON w.id = p.word_id
                   WHERE (p.rhyme_key_primary = ? OR p.rhyme_key_tail = ? OR p.tail_vowels = ?)
                     AND w.lemma_lower != ?
               )
               GROUP BY lemma_lower
               ORDER BY rank_key ASC
               LIMIT ?"""

# PF-2: LIMIT is applied after GROUP BY / ORDER BY, so dedup happens first
# (KG-P1's recommended shape); callers pass their old Kotlin truncation
# counts (10 / 8 / 6) and the default 100 bounds the unbounded callers.
FIND_ROOT_COUSINS_SQL = """WITH RECURSIVE descendants(node_id, rel_type, depth) AS (
                   SELECT ?, '', 0
                   UNION ALL
                   SELECT e.child_id, e.rel_type, d.depth + 1
                   FROM etymology_edges e JOIN descendants d ON e.parent_id = d.node_id
                   WHERE d.depth < ?
               )
               SELECT id, depth, rel_type, lang_code, era_label, lemma, gloss, word_id,
                      MIN(
                          depth * 1000000000000000 +
                          is_upper * 100000000000000 +
                          freq_clamped * 10000000 +
                          id
                      ) AS rank_key
               FROM (
                   SELECT n.id AS id,
                          d.depth AS depth,
                          d.rel_type AS rel_type,
                          n.lang_code AS lang_code,
                          n.era_label AS era_label,
                          COALESCE(w.lemma, n.lemma) AS lemma,
                          COALESCE(w.lemma_lower, LOWER(n.lemma)) AS lemma_lower,
                          n.gloss AS gloss,
                          n.word_id AS word_id,
                          CASE WHEN COALESCE(w.lemma, n.lemma) = COALESCE(w.lemma_lower, LOWER(n.lemma)) THEN 0 ELSE 1 END AS is_upper,
                          CASE WHEN COALESCE(w.freq_rank, 999999) < 0 THEN 0
                               WHEN COALESCE(w.freq_rank, 999999) > 9999999 THEN 9999999
                               ELSE COALESCE(w.freq_rank, 999999) END AS freq_clamped
                   FROM descendants d
                   JOIN etymology_nodes n ON n.id = d.node_id
                   LEFT JOIN words w ON w.id = n.word_id
                   WHERE d.depth > 0 AND n.word_id IS NOT NULL
               )
               GROUP BY lemma_lower
               ORDER BY rank_key ASC, lemma_lower ASC
               LIMIT ?"""

TRACE_ETYMOLOGY_SQL = """WITH RECURSIVE lineage(node_id, parent_id, rel_type, depth) AS (
                   SELECT e.child_id, e.parent_id, e.rel_type, 1
                   FROM etymology_edges e
                   JOIN etymology_nodes n ON n.id = e.child_id
                   WHERE n.word_id = ?
                   UNION ALL
                   SELECT e.child_id, e.parent_id, e.rel_type, l.depth + 1
                   FROM etymology_edges e
                   JOIN lineage l ON e.child_id = l.parent_id
                   WHERE l.depth < 10
               )
               SELECT p.id, l.depth, l.rel_type, p.lang_code, p.era_label, p.lemma, p.gloss, p.word_id
               FROM lineage l JOIN etymology_nodes p ON p.id = l.parent_id"""

GET_ONTOLOGY_SQL = """SELECT id, lemma, rel_type,
                      MIN(
                          is_upper * 100000000000000 +
                          freq_clamped * 10000000 +
                          id
                      ) AS rank_key
               FROM (
                   SELECT w.id AS id,
                          w.lemma AS lemma,
                          w.lemma_lower AS lemma_lower,
                          o.rel_type AS rel_type,
                          CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END AS is_upper,
                          CASE WHEN w.freq_rank < 0 THEN 0
                               WHEN w.freq_rank > 9999999 THEN 9999999
                               ELSE w.freq_rank END AS freq_clamped
                   FROM ontology_edges o
                   JOIN words w ON w.id = o.dst_word_id
                   WHERE o.src_word_id = ? AND o.rel_type = ?
               )
               GROUP BY lemma_lower
               ORDER BY rank_key ASC
               LIMIT 40"""

WORD_OF_THE_DAY_SQL = """SELECT lemma,
                          MIN(
                              (CASE WHEN freq_rank < 0 THEN 0 WHEN freq_rank > 9999999 THEN 9999999 ELSE freq_rank END) * 10000000 +
                              id
                          ) AS rank_key
                   FROM (
                       SELECT id, lemma, lemma_lower, freq_rank
                       FROM words
                       WHERE id <= 8000
                         AND lemma = lemma_lower
                         AND pos IN ('noun', 'verb', 'adj', 'adv')
                         AND length(lemma) >= 4
                         AND lemma NOT GLOB '*[^a-z]*'
                         AND syllable_text IS NOT NULL AND TRIM(syllable_text) != ''
                         AND etymology_summary IS NOT NULL AND TRIM(etymology_summary) != ''
                   )
                   GROUP BY lemma_lower
                   ORDER BY rank_key ASC, lemma_lower ASC
                   LIMIT 365"""

REVERSE_SEARCH_SQL = """SELECT m.word_id, w.lemma,
                  MIN(
                      (CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END) * 1000.0 +
                      m.fts_bm25 +
                      (w.freq_rank / 10000.0) +
                      (m.word_id * 1e-9)
                  ) AS rank_key
           FROM (
               SELECT word_id, bm25(lexicon_fts) AS fts_bm25
               FROM lexicon_fts
               WHERE lexicon_fts MATCH ?
               ORDER BY rank
               LIMIT ?
           ) m
           JOIN words w ON w.id = m.word_id
           GROUP BY w.lemma_lower
           ORDER BY rank_key ASC
           LIMIT ?"""

SYNONYM_LEG_SQL = """SELECT DISTINCT w2.lemma_lower
                   FROM words w1
                   JOIN ontology_edges o ON o.src_word_id = w1.id AND o.rel_type = 'SYN'
                   JOIN words w2 ON w2.id = o.dst_word_id
                   WHERE w1.lemma_lower = ? AND o.source != 'oewn'
                     AND w2.lemma_lower GLOB '[a-z]*' AND w2.lemma_lower NOT GLOB '*[^a-z-]*'
                   ORDER BY w2.freq_rank ASC
                   LIMIT 8"""

DOUBLET_SQL = """SELECT w.lemma,
                          MIN(
                              (CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END) * 100000000000000 +
                              (CASE WHEN w.freq_rank < 0 THEN 0 WHEN w.freq_rank > 9999999 THEN 9999999 ELSE w.freq_rank END) * 10000000 +
                              w.id
                          ) AS rank_key
                   FROM (
                       SELECT d.word_id_b AS other_id FROM doublet_pairs d WHERE d.word_id_a = ?
                       UNION ALL
                       SELECT d.word_id_a AS other_id FROM doublet_pairs d WHERE d.word_id_b = ?
                   ) p
                   JOIN words w ON w.id = p.other_id
                   GROUP BY w.lemma_lower
                   ORDER BY rank_key ASC"""


# ---------------------------------------------------------------------------
# Gate tests: one per hot query
# ---------------------------------------------------------------------------


def test_shipped_index_inventory_is_fourteen(plan_db):
    """Pin the inventory count: 12 + KG-P2's two covering indexes
    (idx_onto_rev, idx_etym_parent_cov) = 14, minus SQ-m2's redundant
    idx_etym_child drop = 13, plus SQ-m3's idx_doublet_b = 14. SQ-P3's
    drop moved this deliberately, not silently: the etymology_edges PK
    (child_id, parent_id, rel_type) already autoindexes child_id, and
    child-led lookups SEARCH that autoindex as a covering index
    (verified by EXPLAIN QUERY PLAN)."""
    assert len(builder.LEXICON_INDEXES) == 14
    names = {ddl.split()[5] for ddl in builder.LEXICON_INDEXES}
    assert names == {
        "idx_words_lemma",
        "idx_senses_word",
        "idx_phon_word",
        "idx_phon_rhyme_pri",
        "idx_phon_rhyme_tail",
        "idx_phon_slant",
        "idx_phon_onset",
        "idx_onto_src",
        "idx_onto_rev",
        "idx_etym_parent",
        "idx_etym_parent_cov",
        "idx_etym_word",
        "idx_word_morph",
        "idx_doublet_b",
    }
    for name in names:
        assert plan_db.execute(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'index' AND name = ?",
            (name,),
        ).fetchone()[0] == 1


def test_words_lookup_searches(plan_db):
    lines = plan_detail_lines(plan_db, WORDS_LOOKUP_SQL, ("melancholy",))
    assert_plan_gate(lines, query_name="words lookup")
    assert any("idx_words_lemma" in line for line in lines)


def test_find_rhymes_uses_multi_index_or(plan_db):
    """PF-M12: the slowest hot query. Its OR over three rhyme keys resolves
    as MULTI-INDEX OR over the three phonetics indexes — not a table scan."""
    lines = plan_detail_lines(
        plan_db,
        FIND_RHYMES_SQL,
        (
            _RHYME_PRIMARY,
            _RHYME_TAIL,
            _RHYME_PRIMARY,
            _RHYME_TAIL,
            _TAIL_VOWELS,
            "melancholy",
            "20",
        ),
    )
    assert_plan_gate(lines, query_name="findRhymes")
    assert any("MULTI-INDEX OR" in line for line in lines)
    for index in ("idx_phon_rhyme_pri", "idx_phon_rhyme_tail", "idx_phon_slant"):
        assert any(index in line for line in lines), f"{index} missing from rhyme plan"


def test_find_root_cousins_recursive_step_searches(plan_db):
    """PF-M15: the recursive step is SEARCH on idx_etym_parent_cov (KG-P2's
    covering parent-led index superseded idx_etym_parent for this step —
    same parent_id lookup, rel_type/child_id covered, no table fetch; the
    audit's measurement on the slim copy, reproduced here). ``SCAN d`` is the
    recursive-CTE working table, not a base table."""
    lines = plan_detail_lines(plan_db, FIND_ROOT_COUSINS_SQL, ("9000", "10", "100"))
    assert_plan_gate(
        lines,
        query_name="findRootCousins",
        allow_bare_scans={
            "d": "recursive-CTE working table (the queue); every WITH RECURSIVE plan scans it",
        },
    )
    assert any("SEARCH e USING COVERING INDEX idx_etym_parent_cov" in line for line in lines)


def test_find_root_cousins_limit_matches_truncation(plan_db):
    """PF-2 LIMIT half: LIMIT 10 after GROUP BY / ORDER BY returns exactly
    the first 10 rows the unbounded query returns."""
    unlimited = plan_db.execute(
        FIND_ROOT_COUSINS_SQL.replace("LIMIT ?", "LIMIT -1"), ("9000", "10")
    ).fetchall()
    assert len(unlimited) == 400
    limited = plan_db.execute(FIND_ROOT_COUSINS_SQL, ("9000", "10", "10")).fetchall()
    assert limited == unlimited[:10]


def test_trace_etymology_recursive_step_searches(plan_db):
    """The recursive step SEARCHes the covering PK autoindex. The outer join
    is allow-listed, not hidden: the planner SCANs etymology_nodes ``p`` and
    probes the small lineage via an automatic index + bloom filter. On the
    full asset that is a ~557k-row scan per call — measure on the shipped
    slim before deciding whether to force the join order (SQ-P9 follow-up)."""
    lines = plan_detail_lines(plan_db, TRACE_ETYMOLOGY_SQL, ("1",))
    assert_plan_gate(
        lines,
        query_name="traceEtymology",
        allow_bare_scans={
            "l": "recursive-CTE working table (the queue)",
            "p": "planner scans etymology_nodes and probes the small lineage; "
            "see docstring — measure on the shipped slim before rewriting",
        },
    )
    assert any("SEARCH e USING COVERING INDEX" in line for line in lines)


def test_get_ontology_searches(plan_db):
    lines = plan_detail_lines(plan_db, GET_ONTOLOGY_SQL, ("1", "SYN"))
    assert_plan_gate(lines, query_name="getOntology")


def test_word_of_the_day_searches(plan_db):
    """SQ-M5 regression case: the plan is ``SEARCH words USING INTEGER
    PRIMARY KEY`` — the book's ``assert "SCAN" not in plan`` would pass
    here, but the doublet test below is the case it fails."""
    lines = plan_detail_lines(plan_db, WORD_OF_THE_DAY_SQL)
    assert_plan_gate(lines, query_name="wordOfTheDay")


def test_reverse_search_fts_scans_virtual_table_index(plan_db):
    """The FTS leg is a VIRTUAL TABLE INDEX scan; ``SCAN m`` is the
    materialized inner result (<= 200 rows), not a base table."""
    lines = plan_detail_lines(
        plan_db, REVERSE_SEARCH_SQL, ('"rain"', "200", "10")
    )
    assert_plan_gate(
        lines,
        query_name="reverseSearch",
        allow_bare_scans={
            "m": "materialized inner FTS result set (candidateLimit rows)",
        },
    )
    assert any("SCAN lexicon_fts VIRTUAL TABLE INDEX" in line for line in lines)


def test_synonym_leg_searches(plan_db):
    lines = plan_detail_lines(plan_db, SYNONYM_LEG_SQL, ("melancholy",))
    assert_plan_gate(lines, query_name="reverseSearch synonym leg")


def test_doublet_union_all_searches_a_arm(plan_db):
    """PF-m9 (C2-B03) + SQ-m3 (C2-B16): the doublet query is UNION ALL
    over the two orientations instead of one OR-branch. The a-arm
    SEARCHes the PK covering index (word_id_a = ?); the b-arm SEARCHes
    idx_doublet_b (word_id_b = ?) — the reverse index SQ-m3 added, so
    the covering-index scan that used to be the documented plan for that
    arm is gone. "SCAN p" is the UNION ALL co-routine, allow-listed as a
    materialized subquery, not a base table. SQ-M5's corrected gate
    passes both forms; the book's `assert "SCAN" not in plan` would
    still reject this plan.
    """
    lines = plan_detail_lines(plan_db, DOUBLET_SQL, ("1", "1"))
    assert any("SEARCH d USING COVERING INDEX" in line for line in lines)
    assert any("SEARCH d USING COVERING INDEX idx_doublet_b" in line for line in lines)
    assert_plan_gate(
        lines,
        query_name="doublet lookup",
        allow_bare_scans={
            "p": "UNION ALL co-routine (the two orientation arms)",
        },
    )
    with pytest.raises(AssertionError):
        assert "SCAN" not in "\n".join(lines), "book's assertion (SQ-M5)"


# ---------------------------------------------------------------------------
# Gate-helper unit tests (no DB): the corrected assertion itself
# ---------------------------------------------------------------------------


def test_gate_rejects_bare_scan():
    with pytest.raises(AssertionError, match="bare SCAN"):
        assert_plan_gate(["SCAN words"], query_name="unit")


def test_gate_accepts_covering_index_scan():
    assert_plan_gate(
        [
            "SCAN d USING COVERING INDEX sqlite_autoindex_doublet_pairs_1",
            "SEARCH w USING INTEGER PRIMARY KEY (rowid=?)",
        ],
        query_name="unit",
    )


def test_gate_accepts_multi_index_or():
    assert_plan_gate(
        [
            "MULTI-INDEX OR",
            "SEARCH p USING INDEX idx_phon_rhyme_pri (rhyme_key_primary=?)",
        ],
        query_name="unit",
    )


def test_gate_allow_list_entry_must_be_used():
    with pytest.raises(AssertionError, match="no longer appears"):
        assert_plan_gate(
            ["SEARCH words USING INDEX idx_words_lemma (lemma_lower=?)"],
            query_name="unit",
            allow_bare_scans={"d": "stale excuse"},
        )


# ---------------------------------------------------------------- C2-B17
# SQ-m5 (Studio map_edges OR-delete): the plan pin lives here, not in
# StudioDaoJvmTest — reading EXPLAIN QUERY PLAN back through
# SupportSQLiteDatabase under Robolectric proved unreliable (the plan
# assertion failed on every run shape: empty table, DAO-seeded table +
# ANALYZE — while the identical SQL plans SEARCH here), and the raw
# execSQL seed path throws SQLiteConstraintException in that harness
# in every shape tried. StudioDaoJvmTest pins the scoping BEHAVIOUR
# (deleting a node removes only its own map's edges); this test pins
# the PLAN against the Room DDL mirrored exactly below.
#
# MIRROR NOTE: the DDL mirrors StudioEntities.kt MapEdgeEntity
# (table map_edges, FK to mind_maps, only Index("mapId")) and the SQL
# mirrors StudioDao.deleteEdgesForNodeInMap. If either changes — a new
# index, a new column, a different delete predicate — update this
# mirror in the same PR, or this test pins a stale shape.


def test_b17_studio_map_edges_scoped_delete_uses_map_id_index():
    conn = sqlite3.connect(":memory:")
    conn.executescript("""
        CREATE TABLE IF NOT EXISTS `mind_maps` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `mode` TEXT NOT NULL DEFAULT 'song', `bpm` INTEGER, `updatedAt` INTEGER NOT NULL);
        CREATE TABLE IF NOT EXISTS `map_edges` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `mapId` INTEGER NOT NULL, `srcNodeId` INTEGER NOT NULL, `dstNodeId` INTEGER NOT NULL, `edgeType` TEXT NOT NULL DEFAULT 'rhyme', `label` TEXT, FOREIGN KEY(`mapId`) REFERENCES `mind_maps`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE);
        CREATE INDEX IF NOT EXISTS `index_map_edges_mapId` ON `map_edges` (`mapId`);
    """)
    cur = conn.cursor()
    for m in range(1, 51):
        cur.execute("INSERT INTO mind_maps VALUES (?,?, 'song', NULL, 0)", (m, f"m{m}"))
        for e in range(1, 41):
            cur.execute(
                "INSERT INTO map_edges VALUES (NULL, ?, ?, ?, 'rhyme', NULL)",
                (m, (m - 1) * 20 + e, (m - 1) * 20 + e + 1),
            )
    conn.commit()
    cur.execute("ANALYZE")
    conn.commit()
    scoped = [
        row[3]
        for row in cur.execute(
            "EXPLAIN QUERY PLAN DELETE FROM map_edges "
            "WHERE mapId = 2 AND (srcNodeId = 25 OR dstNodeId = 25)"
        )
    ]
    assert any("SEARCH map_edges USING INDEX index_map_edges_mapId" in line for line in scoped), scoped
    assert not any(line == "SCAN map_edges" for line in scoped), scoped
    # The unscoped OR-delete this replaced: documents the before/after.
    unscoped = [
        row[3]
        for row in cur.execute(
            "EXPLAIN QUERY PLAN DELETE FROM map_edges "
            "WHERE srcNodeId = 25 OR dstNodeId = 25"
        )
    ]
    assert any(line == "SCAN map_edges" for line in unscoped), unscoped
    conn.close()
