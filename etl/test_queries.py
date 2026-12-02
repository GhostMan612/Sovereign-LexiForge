#!/usr/bin/env python3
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


def reverse_search(conn: sqlite3.Connection, query: str, limit: int = 10) -> list[tuple[int, str]]:
    """BM25 + Zipf-ranked FTS5 reverse search with Wiktionary/seed synonym expansion."""
    raw_tokens = [
        tok.strip("'-")
        for tok in re.split(r'[\s,.;:!?()\[\]{}"]+', query.strip().lower())
        if tok.strip("'-")
    ]
    if not raw_tokens:
        return []
    tokens = [tok for tok in raw_tokens if tok not in STOPWORDS] or raw_tokens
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
    # bm25(lexicon_fts) is FTS5's ORDER BY rank function (explicitly invoked when joining words),
    # weighted with freq_rank to demote unattested homonym collisions.
    return conn.execute(
        """SELECT f.word_id, f.lemma
           FROM lexicon_fts f
           JOIN words w ON w.id = f.word_id
           WHERE lexicon_fts MATCH ?
           ORDER BY (bm25(lexicon_fts) + (w.freq_rank / 10000.0)) ASC, w.freq_rank ASC
           LIMIT ?""",
        (fts_expr, limit),
    ).fetchall()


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
    args = parser.parse_args()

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
           WHERE w.lemma_lower = ? LIMIT 1""",
        (args.word.lower(),),
    ).fetchone()

    if row:
        wid, r_pri, r_tail, t_vow = row
        bench(f"Perfect + Slant rhymes for '{args.word}'", lambda: cur.execute(
            """SELECT DISTINCT w.lemma, w.syllable_count,
                      CASE WHEN p.rhyme_key_primary = ? THEN 'PERFECT'
                           WHEN p.rhyme_key_tail = ? THEN 'TAIL'
                           ELSE 'SLANT' END AS tier
               FROM phonetics p JOIN words w ON w.id = p.word_id
               WHERE (p.rhyme_key_primary = ? OR p.rhyme_key_tail = ? OR p.tail_vowels = ?)
                 AND w.lemma_lower != ?
               ORDER BY tier, w.freq_rank LIMIT 20""",
            (r_pri, r_tail, r_pri, r_tail, t_vow, args.word.lower()),
        ).fetchall())

        bench(f"Recursive etymology lineage for '{args.word}'", lambda: cur.execute(
            """WITH RECURSIVE lineage(node_id, parent_id, rel_type, depth) AS (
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
               SELECT l.depth, l.rel_type, p.era_label, p.lemma, p.gloss
               FROM lineage l JOIN etymology_nodes p ON p.id = l.parent_id""",
            (wid,),
        ).fetchall())

    bench("FTS5 reverse search ('smell of rain')", lambda: reverse_search(conn, "smell of rain", limit=10))
    conn.close()


if __name__ == "__main__":
    main()
