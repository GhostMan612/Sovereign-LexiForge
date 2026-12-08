#!/usr/bin/env python3
"""Recall@K eval for queries.reverse_search (TQ-M12).

Golden set: etl/testdata/recall-golden.jsonl — one {"query", "expected",
"k"} object per line. The fixture is a small hand-built lexicon (10 words
with distinctive definitions, no SYN edges) so each golden query's tokens
appear in exactly one definition by AND semantics; the expected lemma must
land in the top-K. A miss is a recall failure, not a tie — there are no
ties to hide behind in this fixture.

What this gate does NOT prove: ranking quality on the 933k-word full
asset. It pins that reverse_search returns the obviously-right word for
an obviously-right query; a regression that breaks tokenization, the
stopword fallback, or the FTS MATCH shape goes red here first.
"""

import json
import sqlite3
from pathlib import Path

import queries

GOLDEN_PATH = Path(__file__).with_name("testdata") / "recall-golden.jsonl"

# word, definition — the fixture lexicon. Keep definitions distinctive (see
# the module docstring): each golden query's tokens appear in exactly one.
FIXTURE = [
    ("heart", "A muscular organ that pumps blood through the body."),
    ("petrichor", "The smell of rain on dry earth after a long dry spell."),
    ("melancholy", "A feeling of pensive sadness and quiet sorrow."),
    ("umbrella", "A device that keeps rain off a person walking outside."),
    ("sun", "The bright star that gives light and warmth to the earth."),
    ("joy", "A feeling of great happiness and delight."),
    ("sorrow", "A feeling of deep sadness and grief."),
    ("rain", "Water that falls from clouds in drops."),
    ("mountain", "A large natural elevation of rock and earth."),
    ("book", "A set of printed pages bound together for reading."),
]


def build_recall_db() -> sqlite3.Connection:
    """In-memory lexicon with the FTS5 shape reverse_search expects."""
    conn = sqlite3.connect(":memory:")
    conn.execute(
        "CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL,"
        " lemma_lower TEXT NOT NULL, pos TEXT NOT NULL,"
        " freq_rank INTEGER NOT NULL DEFAULT 80000)"
    )
    conn.execute(
        "CREATE TABLE senses (id INTEGER PRIMARY KEY, word_id INTEGER NOT NULL,"
        " sense_order INTEGER NOT NULL, definition TEXT NOT NULL)"
    )
    conn.execute(
        "CREATE TABLE ontology_edges (src_word_id INTEGER NOT NULL,"
        " dst_word_id INTEGER NOT NULL, rel_type TEXT NOT NULL,"
        " source TEXT NOT NULL)"
    )
    conn.execute(
        "CREATE VIRTUAL TABLE lexicon_fts USING fts5(word_id UNINDEXED,"
        " lemma, definitions, tokenize = 'porter unicode61')"
    )
    for i, (lemma, definition) in enumerate(FIXTURE, start=1):
        conn.execute(
            "INSERT INTO words VALUES (?,?,?,?,?)",
            (i, lemma, lemma.lower(), "noun", 1000 + i),
        )
        conn.execute(
            "INSERT INTO senses VALUES (?,?,?,?)", (i, i, 0, definition)
        )
    conn.execute(
        "INSERT INTO lexicon_fts (word_id, lemma, definitions)"
        " SELECT w.id, w.lemma, GROUP_CONCAT(s.definition, ' | ')"
        " FROM words w JOIN senses s ON s.word_id = w.id GROUP BY w.id"
    )
    conn.commit()
    return conn


def recall_at_k(results: list[tuple[int, str]], expected: list[str], k: int) -> float:
    """Fraction of `expected` present in the top-`k` result lemmas."""
    top = [lemma for _, lemma in results[:k]]
    hits = sum(1 for lemma in expected if lemma in top)
    return hits / len(expected)


def load_golden_cases() -> list[dict]:
    cases = [
        json.loads(line)
        for line in GOLDEN_PATH.read_text(encoding="utf-8").splitlines()
        if line.strip()
    ]
    for case in cases:
        assert case.get("query"), f"golden case without a query: {case}"
        assert case.get("expected"), f"golden case without expected: {case}"
        assert case.get("k", 5) >= 1, f"golden case with k < 1: {case}"
    return cases


def test_golden_recall_at_k():
    conn = build_recall_db()
    try:
        cases = load_golden_cases()
        assert cases, "golden set is empty"
        failures = []
        recalls = []
        for case in cases:
            k = case.get("k", 5)
            results = queries.reverse_search(conn, case["query"], limit=10)
            score = recall_at_k(results, case["expected"], k)
            recalls.append(score)
            if score < 1.0:
                failures.append(
                    (
                        case["query"],
                        case["expected"],
                        [lemma for _, lemma in results[:k]],
                    )
                )
        assert not failures, f"recall@K misses (query, expected, top-K): {failures}"
        assert sum(recalls) / len(recalls) == 1.0
    finally:
        conn.close()
