#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Print measured lookup, rhyme, FTS5 and recursive etymology timings; no latency bound is assumed."""
import argparse
import re
import sqlite3
import time
from pathlib import Path

STOPWORDS = {
    "a", "an", "and", "are", "as", "at", "be", "by", "for", "from",
    "in", "into", "is", "it", "of", "on", "or", "that", "the", "to", "with",
}


def reverse_search(conn: sqlite3.Connection, query: str, limit: int = 10, stoplist=None) -> list[tuple[int, str]]:
    """BM25 + Zipf-ranked FTS5 reverse search with Wiktionary/seed synonym expansion.

    Q1: the stopword set is pluggable. stoplist=None keeps the built-in
    STOPWORDS; pass a set loaded from a plain-text file (see
    build_lexicon.load_stoplist, the staged pipeline's --stoplist) to
    search with a per-language stoplist instead. An empty set searches
    every token, stopwords included.
    """
    stopwords = STOPWORDS if stoplist is None else set(stoplist)
    raw_tokens = [
        tok.strip("'-")
        for tok in re.split(r'[\s,.;:!?()\[\]{}"]+', query.strip().lower())
        if tok.strip("'-")
    ]
    if not raw_tokens:
        return []
    tokens = [tok for tok in raw_tokens if tok not in stopwords] or raw_tokens
    groups = []
    for tok in tokens:
        syns = [
            row[0]
            for row in conn.execute(
                """SELECT DISTINCT w2.lemma_lower
                   FROM words w1
                   JOIN ontology_edges o ON o.src_word_id = w1.id AND o.rel_type = 'SYN'
                   JOIN words w2 ON w2.id = o.dst_word_id
                   WHERE w1.lemma_lower = ? AND o.source != 'oewn'
                     AND w2.lemma_lower GLOB '[a-z]*' AND w2.lemma_lower NOT GLOB '*[^a-z-]*'
                   ORDER BY w2.freq_rank ASC
                   LIMIT 8""",
                (tok,),
            ).fetchall()
            if row[0] and row[0] != tok
        ]
        terms = [tok] + syns
        quoted = ['"' + term.replace('"', '""') + '"' for term in terms]
        groups.append(quoted[0] if len(quoted) == 1 else "(" + " OR ".join(quoted) + ")")
    fts_expr = " AND ".join(groups)
    candidate_limit = max(limit * 8, 200)
    # Materialize inner FTS5 bm25(lexicon_fts) scan with LIMIT before joining words and grouping
    # by lemma_lower via a single composite MIN() rank key (SQLite 3.19+ bare-column rule).
    rows = conn.execute(
        """SELECT m.word_id, w.lemma,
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
           LIMIT ?""",
        (fts_expr, candidate_limit, limit),
    ).fetchall()
    return [(row[0], row[1]) for row in rows]


def _in_placeholders(n: int) -> str:
    return "(" + ", ".join("?" * n) + ")"


def _targets_cte_sql(target_count: int) -> str:
    """VALUES CTE holding the expanded target ids for one backlink query."""
    rows = ", ".join("(?) " for _ in range(target_count))
    return f"WITH targets(tid) AS (VALUES {rows})"


def _inverse_raw_sql() -> str:
    """UNION ALL of the three stored-edge inverse legs.

    One row per stored edge whose target is in ``targets``: (ref_id,
    relation, kind). Rhyme is deliberately NOT a leg here: rhymes are
    computed by ``phonetics`` key equality, there is no rhyme edge table,
    and the design doc (BUILD-NOTES §3/DQ6) corrects the spec on this
    point — backlinks cover ontology + etymology + doublet stored edges
    only, and rhymes stay in the dossier's own Rhymes section.
    """
    return """SELECT o.src_word_id AS ref_id, o.rel_type AS relation, 'ontology' AS kind
           FROM ontology_edges o JOIN targets t ON o.dst_word_id = t.tid
           UNION ALL
           SELECT n2.word_id AS ref_id, e.rel_type AS relation, 'etymology' AS kind
           FROM etymology_nodes nw
           JOIN etymology_edges e ON e.parent_id = nw.id
           JOIN etymology_nodes n2 ON n2.id = e.child_id
           JOIN targets t ON nw.word_id = t.tid
           WHERE n2.word_id IS NOT NULL
           UNION ALL
           SELECT d.word_id_b AS ref_id, 'DOUBLET' AS relation, 'doublet' AS kind
           FROM doublet_pairs d JOIN targets t ON d.word_id_a = t.tid
           UNION ALL
           SELECT d.word_id_a AS ref_id, 'DOUBLET' AS relation, 'doublet' AS kind
           FROM doublet_pairs d JOIN targets t ON d.word_id_b = t.tid"""


def resolve_alias_target_ids(conn: sqlite3.Connection, word_id: int) -> set[int]:
    """Expanded backlink target ids for one word (DQ3).

    {all ``words.id`` sharing the word's ``lemma_lower``} (same-lemma
    multi-POS ids) ∪ {dst ids of SYN edges from the word} ∪ {src ids of
    SYN edges to the word}. SYN edges are the only alias-like data that
    exists — there is no alias table (BUILD-NOTES §1).
    """
    rows = conn.execute(
        """SELECT id FROM words
           WHERE lemma_lower = (SELECT lemma_lower FROM words WHERE id = ?)
           UNION
           SELECT dst_word_id FROM ontology_edges
           WHERE src_word_id = ? AND rel_type = 'SYN'
           UNION
           SELECT src_word_id FROM ontology_edges
           WHERE dst_word_id = ? AND rel_type = 'SYN'""",
        (word_id, word_id, word_id),
    ).fetchall()
    return {row[0] for row in rows}


def backlinks(
    conn: sqlite3.Connection, word_id: int, excluded_ids=()
) -> list[tuple[int, str, str, int]]:
    """Direct backlinks of a word: (word_id, lemma, relation, edge_count).

    Inverse join over the stored edges only (ontology + etymology +
    doublet; no rhyme — see ``_inverse_raw_sql``). The union runs over
    ALL target ids from ``resolve_alias_target_ids`` (DQ3), excludes
    self (any referrer that is itself a target id) and ``excluded_ids``
    (DQ4 — the per-word filter exclude list feeds this parameter).
    One row per referrer; ``relation`` is the rel_type with the highest
    edge count for that referrer (ties broken by rel_type ASC);
    ``edge_count`` is the referrer's total edge count across rel_types.
    Ordered by edge_count DESC, lemma ASC; LIMIT 40 like ``getOntology``.
    """
    targets = sorted(resolve_alias_target_ids(conn, word_id))
    if not targets:
        return []
    excluded = sorted(set(excluded_ids) - set(targets))
    sql = (
        _targets_cte_sql(len(targets))
        + """,
           raw AS ("""
        + _inverse_raw_sql()
        + """),
           per_rel AS (
               SELECT ref_id, relation, COUNT(*) AS cnt FROM raw
               GROUP BY ref_id, relation
           ),
           ranked AS (
               SELECT ref_id, relation, cnt,
                      SUM(cnt) OVER (PARTITION BY ref_id) AS edge_count,
                      ROW_NUMBER() OVER (
                          PARTITION BY ref_id ORDER BY cnt DESC, relation ASC
                      ) AS rn
               FROM per_rel
           )
           SELECT w.id, w.lemma, r.relation, r.edge_count
           FROM ranked r JOIN words w ON w.id = r.ref_id
           WHERE r.rn = 1 AND r.ref_id NOT IN (SELECT tid FROM targets)"""
        + (" AND r.ref_id NOT IN " + _in_placeholders(len(excluded)) if excluded else "")
        + """
           ORDER BY r.edge_count DESC, w.lemma ASC
           LIMIT 40"""
    )
    params: list = list(targets) + list(excluded)
    return [
        (row[0], row[1], row[2], row[3])
        for row in conn.execute(sql, params).fetchall()
    ]


def backlink_counts(conn: sqlite3.Connection, word_id: int) -> dict:
    """Cheap count query for count-gating (DQ8): distinct referrers.

    Returns ``{"total": n, "ontology": n, "etymology": n, "doublet": n}``
    where each value counts distinct referrers for that leg and
    ``total`` counts distinct referrers across all legs, with the same
    alias expansion and self-exclusion as :func:`backlinks` (no
    ``excluded_ids`` parameter — the count gates whether the sections
    render at all, before any filter is applied). ``total`` equals
    ``len(backlinks(...))`` whenever the referrer count is within the
    LIMIT 40; above that the count keeps growing while the list caps.
    """
    targets = sorted(resolve_alias_target_ids(conn, word_id))
    if not targets:
        return {"total": 0, "ontology": 0, "etymology": 0, "doublet": 0}
    sql = (
        _targets_cte_sql(len(targets))
        + """,
           raw AS ("""
        + _inverse_raw_sql()
        + """)
           SELECT 'total' AS kind, COUNT(DISTINCT ref_id) AS n FROM raw
           WHERE ref_id NOT IN (SELECT tid FROM targets)
           UNION ALL
           SELECT kind, COUNT(DISTINCT ref_id) AS n FROM raw
           WHERE ref_id NOT IN (SELECT tid FROM targets)
           GROUP BY kind"""
    )
    counts = {"total": 0, "ontology": 0, "etymology": 0, "doublet": 0}
    for kind, n in conn.execute(sql, list(targets)).fetchall():
        counts[kind] = n
    return counts


def unlinked_mentions(
    conn: sqlite3.Connection, word: str, word_id: int, excluded_ids=()
) -> list[tuple[int, str, str]]:
    """Unlinked mentions: (source_word_id, source_lemma, snippet).

    FTS5 ``MATCH`` on the quoted lemma phrase against ``lexicon_fts``
    (definitions only — FTS5 does not index ``senses.example`` or
    ``etymology_nodes.gloss``; BUILD-NOTES §4 limitation, not widened
    with a LIKE scan). Excludes the word itself, same-lemma other-POS
    rows, any source that already links to the word (or any alias
    target) via ontology/etymology/doublet inverse sets — the same NOT
    IN shapes as :func:`backlinks`, so the two lists are disjoint by
    construction — and ``excluded_ids``. ``snippet`` is
    ``snippet(lexicon_fts, 2, ...)`` on the definitions column
    (column index 2: 0 word_id, 1 lemma, 2 definitions). LIMIT 40.
    """
    targets = sorted(resolve_alias_target_ids(conn, word_id))
    if not targets:
        targets = [word_id]
    excluded = sorted(set(excluded_ids) - set(targets) - {word_id})
    fts_expr = '"' + word.replace('"', '""') + '"'
    sql = (
        _targets_cte_sql(len(targets))
        + """,
           linked AS ("""
        + _inverse_raw_sql()
        + """)
           SELECT w.id, w.lemma,
                  snippet(lexicon_fts, 2, '<b>', '</b>', '…', 20)
           FROM lexicon_fts
           JOIN words w ON w.id = lexicon_fts.word_id
           WHERE lexicon_fts MATCH ?
             AND w.lemma_lower <> ?
             AND w.id NOT IN (SELECT tid FROM targets)
             AND w.id NOT IN (SELECT ref_id FROM linked)"""
        + (" AND w.id NOT IN " + _in_placeholders(len(excluded)) if excluded else "")
        + """
           ORDER BY rank
           LIMIT 40"""
    )
    params: list = list(targets) + [fts_expr, word.lower()] + list(excluded)
    return [
        (row[0], row[1], row[2]) for row in conn.execute(sql, params).fetchall()
    ]


# Bound on the effective-reference traversal (DQ5): stop expanding once
# more than this many distinct words have been visited.
_MAX_EFFECTIVE_TRAVERSAL = 500


def effective_references(
    conn: sqlite3.Connection, word_id: int, excluded_ids=()
) -> set[int]:
    """Transitive forward references of a word, with exclusion-pruning (DQ5).

    BFS from ``word_id`` over forward edges — ontology out-edges,
    etymology child→parent via nodes (so each etymology-ancestor word
    is visited and its own forward edges are included: ancestor
    inheritance), doublet both sides — with a visited set. Traversal
    NEVER includes an excluded word and NEVER expands through one, so
    references reachable only through an excluded word are not in the
    result (A→B→C with exclude={B} yields {} — criterion 7). Stops
    expanding once ``_MAX_EFFECTIVE_TRAVERSAL`` distinct words have
    been visited. Rhyme is not a forward edge (see
    :func:`_inverse_raw_sql`).
    """
    excluded = set(excluded_ids)
    if word_id in excluded:
        return set()
    seen = {word_id}
    result: set[int] = set()
    stack = [word_id]
    while stack:
        if len(seen) > _MAX_EFFECTIVE_TRAVERSAL:
            break
        cur = stack.pop()
        neighbours: list[int] = []
        neighbours.extend(
            row[0]
            for row in conn.execute(
                "SELECT dst_word_id FROM ontology_edges WHERE src_word_id = ?",
                (cur,),
            ).fetchall()
        )
        neighbours.extend(
            row[0]
            for row in conn.execute(
                """SELECT pn.word_id
                   FROM etymology_nodes cn
                   JOIN etymology_edges e ON e.child_id = cn.id
                   JOIN etymology_nodes pn ON pn.id = e.parent_id
                   WHERE cn.word_id = ? AND pn.word_id IS NOT NULL""",
                (cur,),
            ).fetchall()
        )
        neighbours.extend(
            row[0]
            for row in conn.execute(
                """SELECT CASE WHEN word_id_a = ? THEN word_id_b ELSE word_id_a END
                   FROM doublet_pairs WHERE word_id_a = ? OR word_id_b = ?""",
                (cur, cur, cur),
            ).fetchall()
        )
        for nxt in neighbours:
            if nxt in excluded or nxt in seen:
                continue
            seen.add(nxt)
            result.add(nxt)
            stack.append(nxt)
    return result


def bench(label: str, fn):
    t0 = time.perf_counter()
    res = fn()
    dt = (time.perf_counter() - t0) * 1000
    print(f"[{dt:6.2f} ms] {label} -> {len(res)} rows")
    for row in res[:5]:
        print("   ", row)
    return res


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--db", type=Path, required=True)
    parser.add_argument("--word", default="melancholy")
    parser.add_argument("--stoplist", type=Path, default=None,
                        help="Plain-text stoplist file (one token per line) "
                        "for the FTS5 reverse search; default is the built-in "
                        "STOPWORDS set (Q1: same file shape as the staged "
                        "pipeline's --stoplist)")
    parser.add_argument("--backlinks", action="store_true",
                        help="Probe the L3 backlink queries for --word: "
                        "backlink count + top referrers + unlinked-mention "
                        "count, via bench")
    args = parser.parse_args()

    stoplist = None
    if args.stoplist is not None:
        # Local import: queries.py is the probe tool, build_lexicon.py owns
        # the stoplist loader; importing at call time keeps `import queries`
        # free of the builder's import cost.
        from build_lexicon import load_stoplist

        stoplist = load_stoplist(args.stoplist)

    conn = sqlite3.connect(f"file:{args.db}?mode=ro", uri=True)
    cur = conn.cursor()

    matches = bench(f"Exact lookup '{args.word}'", lambda: cur.execute(
        "SELECT id, lemma, pos, ipa, syllable_text, syllable_count, stress_pattern FROM words WHERE lemma_lower = ?",
        (args.word.lower(),),
    ).fetchall())
    if not matches:
        raise SystemExit(f"Probe word not found: {args.word}")

    row = cur.execute(
        """SELECT w.id, p.rhyme_key_primary, p.rhyme_key_tail, p.tail_vowels
           FROM words w JOIN phonetics p ON p.word_id = w.id
           WHERE w.lemma_lower = ?
           ORDER BY CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END ASC, w.freq_rank ASC, p.pron_variant ASC
           LIMIT 1""",
        (args.word.lower(),),
    ).fetchone()

    if row:
        wid, r_pri, r_tail, t_vow = row
        bench(f"Perfect + Slant rhymes for '{args.word}'", lambda: [
            (r[0], r[1], r[2]) for r in cur.execute(
                """SELECT lemma, syllable_count,
                          CASE tier WHEN 1 THEN 'PERFECT' WHEN 2 THEN 'TAIL' ELSE 'SLANT' END AS tier_label,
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
                   LIMIT 20""",
                (r_pri, r_tail, r_pri, r_tail, t_vow, args.word.lower()),
            ).fetchall()
        ])

        bench(f"Recursive etymology lineage for '{args.word}'", lambda: cur.execute(
            """WITH RECURSIVE lineage(node_id, parent_id, rel_type, depth, path) AS (
                   SELECT e.child_id, e.parent_id, e.rel_type, 1, ',' || e.child_id || ',' || e.parent_id || ','
                   FROM etymology_edges e
                   JOIN etymology_nodes n ON n.id = e.child_id
                   WHERE n.word_id = ?
                   UNION ALL
                   SELECT e.child_id, e.parent_id, e.rel_type, l.depth + 1, l.path || e.parent_id || ','
                   FROM etymology_edges e
                   JOIN lineage l ON e.child_id = l.parent_id
                   WHERE l.depth < 10 AND instr(l.path, ',' || e.parent_id || ',') = 0
               )
               SELECT l.depth, l.rel_type, p.era_label, p.lemma, p.gloss
               FROM lineage l JOIN etymology_nodes p ON p.id = l.parent_id
               LIMIT 100""",
            (wid,),
        ).fetchall())

    bench("FTS5 reverse search ('smell of rain')", lambda: reverse_search(conn, "smell of rain", limit=10, stoplist=stoplist))
    if args.backlinks:
        wid = matches[0][0]
        counts = backlink_counts(conn, wid)
        print(f"Backlink count for '{args.word}': {counts['total']} "
              f"(ontology={counts['ontology']}, etymology={counts['etymology']}, "
              f"doublet={counts['doublet']})")
        bench(f"Backlinks for '{args.word}'", lambda: backlinks(conn, wid))
        bench(f"Unlinked mentions for '{args.word}'",
              lambda: unlinked_mentions(conn, args.word, wid))
    conn.close()


if __name__ == "__main__":
    main()
