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
    conn.close()


if __name__ == "__main__":
    main()
