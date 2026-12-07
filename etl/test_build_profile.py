# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""PF-8: ETL --profile (cProfile/tracemalloc), per-stage timing, OEWN executemany."""

import sqlite3
import sys
import types

import build_lexicon as builder


def test_timed_stage_records_elapsed_and_returns_the_value(capsys):
    timings: dict[str, float] = {}
    result = builder.timed_stage(timings, "probe", lambda: 42)
    assert result == 42
    assert "probe" in timings
    assert timings["probe"] >= 0
    assert "stage probe:" in capsys.readouterr().out


def test_run_with_profile_returns_result_and_report():
    result, report = builder.run_with_profile(lambda: sum(range(100)))
    assert result == 4950
    assert "cProfile" in report
    assert "tracemalloc" in report


class _Lemma:
    def __init__(self, name: str):
        self._name = name

    def lower(self) -> str:
        return self._name


class _Word:
    def __init__(self, lemma: str):
        self._lemma = lemma

    def lemma(self):
        return _Lemma(self._lemma)


class _Sense:
    def __init__(self, lemma: str, antonyms=()):
        self._lemma = lemma
        self._antonyms = antonyms

    def word(self):
        return _Word(self._lemma)

    def get_related(self, relation: str):
        assert relation == "antonym"
        return list(self._antonyms)


class _Synset:
    def __init__(self, lemmas, senses):
        self._lemmas = lemmas
        self._senses = senses

    def lemmas(self):
        return [_Lemma(name) for name in self._lemmas]

    def hypernyms(self):
        return []

    def hyponyms(self):
        return []

    def meronyms(self):
        return []

    def senses(self):
        return self._senses


class _CountingCursor:
    def __init__(self, real):
        self._real = real
        self.execute_calls = 0
        self.executemany_calls = 0

    def execute(self, sql, params=None):
        self.execute_calls += 1
        return self._real.execute(sql, params or ())

    def executemany(self, sql, seq):
        self.executemany_calls += 1
        return self._real.executemany(sql, seq)


class _CountingConn:
    """Wraps a real sqlite3 connection; counts execute vs executemany."""

    def __init__(self, real):
        self._real = real
        self.cursor_obj = _CountingCursor(real.cursor())

    def cursor(self):
        return self.cursor_obj

    def commit(self):
        self._real.commit()


def _fake_wn_module():
    module = types.ModuleType("wn")
    synset = _Synset(
        ["happy", "joyful"],
        [_Sense("happy", antonyms=[_Sense("sad")])],
    )
    module.Wordnet = lambda name: types.SimpleNamespace(synsets=lambda: [synset])
    return module


def _fake_wn_module_two_synsets():
    module = types.ModuleType("wn")
    first = _Synset(
        ["happy", "joyful"],
        [_Sense("happy", antonyms=[_Sense("sad")])],
    )
    second = _Synset(["calm", "serene"], [])
    module.Wordnet = lambda name: types.SimpleNamespace(synsets=lambda: [first, second])
    return module


def test_ingest_oewn_uses_executemany_not_per_pair_execute(monkeypatch):
    monkeypatch.setitem(sys.modules, "wn", _fake_wn_module())
    conn = sqlite3.connect(":memory:")
    conn.execute(
        "CREATE TABLE ontology_edges (src_word_id INTEGER, dst_word_id INTEGER, rel_type TEXT, source TEXT)"
    )
    counting = _CountingConn(conn)
    builder.ingest_oewn(counting, {"happy": [1], "joyful": [2], "sad": [3]})
    rows = set(conn.execute("SELECT src_word_id, dst_word_id, rel_type, source FROM ontology_edges").fetchall())
    # Ordered SYN pairs both ways + the ANT pair from the happy sense.
    assert rows == {
        (1, 2, "SYN", "oewn"),
        (2, 1, "SYN", "oewn"),
        (1, 3, "ANT", "oewn"),
    }
    assert counting.cursor_obj.executemany_calls >= 1
    assert counting.cursor_obj.execute_calls == 0


def test_ingest_oewn_flushes_mid_loop_when_the_batch_fills(monkeypatch):
    monkeypatch.setitem(sys.modules, "wn", _fake_wn_module_two_synsets())
    monkeypatch.setattr(builder, "OEWN_FLUSH_SIZE", 2)
    conn = sqlite3.connect(":memory:")
    conn.execute(
        "CREATE TABLE ontology_edges (src_word_id INTEGER, dst_word_id INTEGER, rel_type TEXT, source TEXT)"
    )
    counting = _CountingConn(conn)
    builder.ingest_oewn(
        counting, {"happy": [1], "joyful": [2], "sad": [3], "calm": [4], "serene": [5]}
    )
    rows = set(conn.execute("SELECT src_word_id, dst_word_id, rel_type FROM ontology_edges").fetchall())
    assert rows == {
        (1, 2, "SYN"), (2, 1, "SYN"), (1, 3, "ANT"),
        (4, 5, "SYN"), (5, 4, "SYN"),
    }
    # One flush per synset once the batch fills (plus no empty final flush).
    assert counting.cursor_obj.executemany_calls == 2
