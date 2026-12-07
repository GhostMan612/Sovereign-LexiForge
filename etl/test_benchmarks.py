# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""PF-7: deterministic ETL microbenchmarks (pytest-benchmark).

These are the CI half of PF-7's "deterministic CI metrics": fixed fixtures,
no network, no wall-clock input, no randomness — the same input every run,
so the only moving part is the machine. Baselines and the ratchet rule live
in docs/benchmarks/ratchet.md; the first green CI run of this file sets the
floor for each benchmark, and the threshold percentage is Glenn's call
(PF-m8 spread: 15% / 20% / 20-25%, unreconciled).

Run locally: python -m pytest etl/test_benchmarks.py --benchmark-only -q
CI runs the whole etl/ suite, so these run there too (a few seconds total).
"""

import sqlite3
import sys
import types

import build_lexicon as builder


# --- Fixed fixtures (deterministic; cycled, never random) -------------------

_ARPABET_SAMPLES = [
    ["HH", "AH0", "L", "OW1"],
    ["S", "IH1", "L", "V", "ER0"],
    ["M", "UW1", "N", "L", "AY2", "T"],
    ["P", "EH1", "T", "R", "IH0", "K", "AO2", "R"],
    ["K", "AO1", "R", "D", "Y", "AH0", "L"],
    ["F", "R", "AE1", "JH", "AH0", "L"],
    ["N", "OW1", "S", "T", "AE1", "L", "JH", "AH0"],
    ["HH", "AA1", "P", "IY0"],
    ["M", "EH1", "L", "AH0", "N", "K", "OW2", "L", "IY0"],
    ["S", "AY1", "L", "AH0", "N", "S"],
    ["B", "R", "IH1", "JH", "AH0", "N", "T"],
    ["W", "AO1", "T", "ER0"],
    ["SH", "AE1", "D", "OW0", "Z"],
    ["R", "IH1", "V", "ER0", "Z"],
    ["F", "L", "OW1"],
    ["K", "AH0", "N", "S", "IH1", "D", "ER0"],
    ["D", "R", "IY1", "M", "IH0", "N", "G"],
    ["AH0", "L", "AO1", "N"],
    ["T", "R", "AE1", "N", "S", "F", "AO2", "R", "M"],
    ["Y", "EH1", "S", "T", "ER0", "D", "EY2"],
]
PHONE_LISTS = [_ARPABET_SAMPLES[i % len(_ARPABET_SAMPLES)] for i in range(200)]

_LEMMA_SAMPLES = [
    ("moonlight", 2),
    ("petrichor", 3),
    ("melancholy", 4),
    ("poetry", 3),
    ("rhythm", 2),
    ("style", 1),
    ("beautiful", 3),
    ("shadow", 2),
    ("river", 2),
    ("waterfall", 3),
    ("understanding", 4),
    ("hello", 2),
    ("world", 1),
    ("lexicon", 3),
    ("syllable", 3),
    ("counter", 2),
    ("midnight", 2),
    ("silver", 2),
    ("hollow", 2),
    ("fragile", 2),
]
LEMMAS = [_LEMMA_SAMPLES[i % len(_LEMMA_SAMPLES)] for i in range(200)]


def test_bench_parse_arpabet(benchmark):
    """CMUdict ARPAbet -> rhyme keys / stress / skeleton for 200 entries."""
    result = benchmark(lambda: [builder.parse_arpabet(p) for p in PHONE_LISTS])
    assert len(result) == 200
    assert all(r is not None and r["syllable_count"] >= 1 for r in result)


def test_bench_split_syllables_orthographic(benchmark):
    """Deterministic vowel-cluster splitter for 200 (lemma, count) pairs."""
    result = benchmark(lambda: [builder.split_syllables_orthographic(w, n) for w, n in LEMMAS])
    assert len(result) == 200
    assert all(len(parts) >= 1 for parts in result)


# --- OEWN executemany benchmark (fake wn module, PF-8 fixture shape) --------

class _Lemma:
    def __init__(self, name: str):
        self._name = name

    def lower(self) -> str:
        return self._name


class _Synset:
    def __init__(self, lemmas):
        self._lemmas = lemmas

    def lemmas(self):
        return [_Lemma(name) for name in self._lemmas]

    def hypernyms(self):
        return []

    def hyponyms(self):
        return []

    def meronyms(self):
        return []

    def senses(self):
        return []


def _fake_wn_module(synsets):
    module = types.ModuleType("wn")
    module.Wordnet = lambda name: types.SimpleNamespace(synsets=lambda: list(synsets))
    return module


_SYNSETS = [_Synset([f"word{s}_{k}" for k in range(4)]) for s in range(200)]
_LEMMA_TO_IDS = {f"word{s}_{k}": [s * 10 + k * 2, s * 10 + k * 2 + 1] for s in range(200) for k in range(4)}


def _reset_edges(conn, mapping):
    conn.execute("DROP TABLE IF EXISTS ontology_edges")
    conn.execute(
        "CREATE TABLE ontology_edges (src_word_id INTEGER, dst_word_id INTEGER, rel_type TEXT, source TEXT)"
    )


def test_bench_ingest_oewn_executemany(benchmark, monkeypatch):
    """PF-8's batched path: 200 synsets x 4 lemmas x 2 ids (~11k SYN edges).

    pedantic with a per-round setup: ingest mutates the DB, so each round
    starts from a freshly created table and the timed work is the ingest
    itself, not the leftover rows of the previous round.
    """
    monkeypatch.setitem(sys.modules, "wn", _fake_wn_module(_SYNSETS))
    conn = sqlite3.connect(":memory:")
    conn.execute(
        "CREATE TABLE ontology_edges (src_word_id INTEGER, dst_word_id INTEGER, rel_type TEXT, source TEXT)"
    )
    builder.ingest_oewn(conn, _LEMMA_TO_IDS)  # warm-up sanity: rows land
    assert conn.execute("SELECT COUNT(*) FROM ontology_edges").fetchone()[0] > 0
    benchmark.pedantic(
        builder.ingest_oewn,
        args=(conn, _LEMMA_TO_IDS),
        # pedantic calls setup() with no arguments, so close over the
        # connection: each round starts from a freshly created table.
        setup=lambda: _reset_edges(conn, _LEMMA_TO_IDS),
        rounds=5,
        iterations=1,
    )
    assert conn.execute("SELECT COUNT(*) FROM ontology_edges").fetchone()[0] > 0
