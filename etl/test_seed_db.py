#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Assertions for the compact seed lexicon produced by build_seed_db.py."""
import sqlite3
from contextlib import closing
from pathlib import Path

import pytest

from build_seed_db import SEED_WORDS, build
from queries import reverse_search

SCHEMA = Path(__file__).with_name("schema.sql")


@pytest.fixture(scope="module")
def db(tmp_path_factory):
    path = tmp_path_factory.mktemp("lexicon") / "lexicon.db"
    build(SCHEMA, path)
    connection = sqlite3.connect(path)
    yield connection
    connection.close()


def test_seed_contains_compact_word_set(db):
    count = db.execute("SELECT COUNT(*) FROM words").fetchone()[0]
    assert count == len(SEED_WORDS) == 68
    assert db.execute("SELECT COUNT(*) FROM senses").fetchone()[0] >= count
    assert db.execute("SELECT COUNT(*) FROM phonetics").fetchone()[0] == count


def test_documented_vigilant_demo_works_on_seed(db):
    row = db.execute("SELECT syllable_count, etymology_summary FROM words WHERE lemma_lower='vigilant'").fetchone()
    assert row and row[0] == 3 and "vigilare" in row[1]


def test_dossier_fields_are_real(db):
    row = db.execute(
        "SELECT lemma, ipa, syllable_text, syllable_count, stress_pattern, etymology_summary "
        "FROM words WHERE lemma_lower = 'melancholy'"
    ).fetchone()
    assert row[0] == "melancholy"
    assert row[1] and row[2] == "mel·an·chol·y"
    assert row[3] == 4
    assert row[4] == "1020"
    assert "black bile" in row[5]
    senses = db.execute(
        "SELECT definition FROM senses WHERE word_id = (SELECT id FROM words WHERE lemma_lower = 'melancholy')"
    ).fetchall()
    assert len(senses) >= 2


def test_tail_rhymes_match_across_words(db):
    rows = db.execute(
        """SELECT w.lemma FROM phonetics p JOIN words w ON w.id = p.word_id
           WHERE p.rhyme_key_tail = (
               SELECT p2.rhyme_key_tail FROM phonetics p2 JOIN words w2 ON w2.id = p2.word_id
               WHERE w2.lemma_lower = 'folly' LIMIT 1
           ) AND w.lemma_lower != 'folly'"""
    ).fetchall()
    assert {r[0] for r in rows} == {"melancholy"}


def test_ontology_edges_are_resolved(db):
    syn = db.execute(
        """SELECT w.lemma FROM ontology_edges o JOIN words w ON w.id = o.dst_word_id
           JOIN words src ON src.id = o.src_word_id
           WHERE src.lemma_lower = 'melancholy' AND o.rel_type = 'SYN'"""
    ).fetchall()
    assert {"sorrow", "sadness"} <= {row[0] for row in syn}
    ant = db.execute(
        """SELECT w.lemma FROM ontology_edges o JOIN words w ON w.id = o.dst_word_id
           JOIN words src ON src.id = o.src_word_id
           WHERE src.lemma_lower = 'joy' AND o.rel_type = 'ANT'"""
    ).fetchall()
    assert "sorrow" in {row[0] for row in ant}


def test_morphemes_and_doublets(db):
    morphs = db.execute(
        """SELECT m.form, m.meaning FROM word_morphemes wm
           JOIN morphemes m ON m.id = wm.morpheme_id
           JOIN words w ON w.id = wm.word_id
           WHERE w.lemma_lower = 'melancholy' ORDER BY wm.position"""
    ).fetchall()
    assert morphs[0][0] == "melan-" and morphs[0][1] == "black"
    doubles = db.execute(
        """SELECT a.lemma, b.lemma FROM doublet_pairs d
           JOIN words a ON a.id = d.word_id_a JOIN words b ON b.id = d.word_id_b"""
    ).fetchall()
    pairs = {frozenset(pair) for pair in doubles}
    assert frozenset({"fragile", "frail"}) in pairs
    assert frozenset({"guard", "ward"}) in pairs


def test_recursive_pie_lineage(db):
    nodes = db.execute(
        """WITH RECURSIVE lineage(id, depth, path) AS (
               SELECT e.parent_id, 1, ',' || e.child_id || ',' || e.parent_id || ',' FROM etymology_edges e
               JOIN etymology_nodes n ON n.id = e.child_id
               WHERE n.word_id = (SELECT id FROM words WHERE lemma_lower = 'heart')
               UNION ALL
               SELECT e.parent_id, lineage.depth + 1, lineage.path || e.parent_id || ',' FROM etymology_edges e
               JOIN lineage ON e.child_id = lineage.id
               WHERE lineage.depth < 10 AND instr(lineage.path, ',' || e.parent_id || ',') = 0
           ) SELECT n.lang_code, n.lemma FROM lineage
           JOIN etymology_nodes n ON n.id = lineage.id ORDER BY lineage.depth"""
    ).fetchall()
    assert [node[0] for node in nodes] == ["ang", "gem-pro", "ine-pro"]
    assert nodes[-1][1] == "*ḱḗr"
    assert db.execute("SELECT COUNT(*) FROM pie_roots").fetchone()[0] >= 10


def test_downward_root_cousins(db):
    """PIE *ḱḗr -> Proto-Germanic/Old French -> modern 'heart' and 'cordial'."""
    node_id = db.execute(
        "SELECT id FROM etymology_nodes WHERE lemma = '*ḱḗr'"
    ).fetchone()[0]
    cousins = db.execute(
        """WITH RECURSIVE descendants(node_id, depth, path) AS (
               SELECT ?, 0, ',' || ? || ',' UNION ALL
               SELECT e.child_id, d.depth + 1, d.path || e.child_id || ',' FROM etymology_edges e
               JOIN descendants d ON e.parent_id = d.node_id
               WHERE d.depth < 10 AND instr(d.path, ',' || e.child_id || ',') = 0
           ) SELECT n.lemma FROM descendants d JOIN etymology_nodes n ON n.id = d.node_id
           WHERE d.depth > 0 AND n.word_id IS NOT NULL ORDER BY n.lemma LIMIT 100""",
        (node_id, node_id),
    ).fetchall()
    assert {row[0] for row in cousins} == {"cordial", "heart"}


def test_seed_syllable_text_matches_syllable_count(db):
    rows = db.execute("SELECT lemma, syllable_text, syllable_count FROM words").fetchall()
    for lemma, syl_text, syl_count in rows:
        assert syl_text, f"{lemma} missing syllable_text"
        assert syl_count == syl_text.count("·") + 1, f"{lemma}: {syl_text!r} vs syllable_count={syl_count}"


def test_fts_reverse_search(db):
    hits = db.execute(
        "SELECT lemma FROM lexicon_fts WHERE lexicon_fts MATCH 'earth' ORDER BY rank LIMIT 5"
    ).fetchall()
    assert any(row[0] == "earth" for row in hits)

    ranked_raw = db.execute(
        "SELECT lemma FROM lexicon_fts WHERE lexicon_fts MATCH 'smell rain' ORDER BY rank LIMIT 5"
    ).fetchall()
    assert ranked_raw and ranked_raw[0][0] == "petrichor"

    assert reverse_search(db, "smell rain")[0][1] == "petrichor"
    assert reverse_search(db, "smell of rain")[0][1] == "petrichor"


# ---------------------------------------------------------------- C2-B17
# SQ-m6 (explicit BEGIN IMMEDIATE + isolation_level=None) and SQ-m7
# (atomic .tmp + replace) for the seed build. SQ-m5 is the StudioDao
# OR-delete (Kotlin, StudioDaoJvmTest). The build_lexicon.py MEMORY/OFF
# lines are SQ-m7-adjacent only as a documented safe-by-construction note
# (see build_lexicon.py) — the .tmp + replace + integrity gate already
# contain a crash there.


def test_b17_seed_build_leaves_previous_artifact_untouched_on_failure(tmp_path, monkeypatch):
    import build_seed_db

    out = tmp_path / "lexicon.db"
    build(SCHEMA, out)
    before = out.read_bytes()

    def failing_finalize(conn):
        raise RuntimeError("simulated finalize failure")

    monkeypatch.setattr(build_seed_db, "finalize_db", failing_finalize)
    with pytest.raises(RuntimeError, match="simulated finalize failure"):
        build(SCHEMA, out)
    assert out.read_bytes() == before
    # closing(): the connection must be released before tmp_path cleanup on
    # Windows, where an open DB blocks deletion (WinError 32).
    with closing(sqlite3.connect(out)) as conn:
        assert conn.execute("SELECT COUNT(*) FROM words").fetchone()[0] == len(SEED_WORDS)
    assert not tmp_path.joinpath("lexicon.db.tmp").exists()


def test_b17_seed_build_uses_explicit_transaction(tmp_path, monkeypatch):
    seen: list[str] = []
    opened: dict[str, object] = {}
    real_connect = sqlite3.connect

    def traced(path, *args, **kwargs):
        conn = real_connect(path, *args, **kwargs)
        opened[str(path)] = conn.isolation_level
        conn.set_trace_callback(seen.append)
        return conn

    monkeypatch.setattr(sqlite3, "connect", traced)
    out = tmp_path / "lexicon.db"
    build(SCHEMA, out)
    assert opened == {str(out.with_name(out.name + ".tmp")): None}
    assert "BEGIN IMMEDIATE" in seen
