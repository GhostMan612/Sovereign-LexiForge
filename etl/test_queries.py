#!/usr/bin/env python3
"""Print measured lookup, rhyme, FTS5 and recursive etymology timings; no latency bound is assumed."""
import argparse
import sqlite3
import time
from pathlib import Path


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

    bench("FTS5 reverse search ('smell of rain')", lambda: cur.execute(
        "SELECT word_id, lemma FROM lexicon_fts WHERE lexicon_fts MATCH 'smell rain' LIMIT 10"
    ).fetchall())
    conn.close()


if __name__ == "__main__":
    main()
