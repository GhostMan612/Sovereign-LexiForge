# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Golden-file regression tests for the Q1 staged Wiktionary ETL.

Covers build_lexicon.py's staged pipeline (splitter, pluggable input
parsers, per-language stoplists, per-source provenance, top-50 token
sanity print) and queries.py's pluggable stoplist — the Python
adaptation of QuickDic/DictionaryPC's staged ETL (REA pass 2 §3.2 Q1).

Fixtures live in ``testdata/``; expected outputs in
``testdata/goldens/``. A golden mismatch fails the test with a diff.
To regenerate goldens after a deliberate behaviour change:

    UPDATE_GOLDENS=1 python -m pytest etl/test_quickdic_etl.py -q

then re-run without the variable and review the golden diff before
committing it. Never regenerate blindly to make a red test green.
"""

import bz2
import json
import os
import sqlite3
import subprocess
import sys
from pathlib import Path

import pytest

import build_lexicon as builder
import queries

HERE = Path(__file__).resolve().parent
TESTDATA = HERE / "testdata"
GOLDENS = TESTDATA / "goldens"

#: Split languages for the sample dump. Spanish needs a pattern matching
#: the {{lengua|es}} heading the splitter rewrites {{ES}} markers into
#: (WiktionarySplitter's Spanish special case).
SPLIT_LANGS = {"en": "English", "es": r"lengua\|es|Spanish", "de": "German"}


def assert_matches_golden(name: str, actual: str) -> None:
    golden = GOLDENS / name
    if os.environ.get("UPDATE_GOLDENS") == "1":
        golden.write_text(actual, encoding="utf-8")
        pytest.skip(f"regenerated golden {name}; re-run without UPDATE_GOLDENS=1")
    assert golden.read_text(encoding="utf-8") == actual, (
        f"golden {name} differs — if the change is deliberate, regenerate "
        "with UPDATE_GOLDENS=1 and review the diff"
    )


def dump_snapshot(conn: sqlite3.Connection) -> str:
    """Deterministic text dump of a staged build: meta + words + senses.

    built_at is excluded (wall-clock, never stable); everything else —
    provenance rows, word rows, sense rows — is pinned exactly.
    """
    lines = []
    for key, value in conn.execute(
        "SELECT key, value FROM db_meta WHERE key != 'built_at' ORDER BY key"
    ):
        lines.append(f"meta|{key}|{value}")
    for lemma, pos, rank in conn.execute(
        "SELECT lemma, pos, freq_rank FROM words ORDER BY lemma, pos"
    ):
        lines.append(f"word|{lemma}|{pos}|{rank}")
    for lemma, pos, order, definition in conn.execute(
        """SELECT w.lemma, w.pos, s.sense_order, s.definition
           FROM senses s JOIN words w ON w.id = s.word_id
           ORDER BY w.lemma, w.pos, s.sense_order"""
    ):
        lines.append(f"sense|{lemma}|{pos}|{order}|{definition}")
    return "\n".join(lines) + "\n"


def staged_inputs(split_dir: Path) -> list[builder.StagedInput]:
    """The four-format input set the golden snapshot is built from."""
    return [
        builder.StagedInput(TESTDATA / "kaikki-sample.jsonl", "kaikki", "kaikki_jsonl"),
        builder.StagedInput(TESTDATA / "tab-sample.tsv", "tab", "tab_separated"),
        builder.StagedInput(TESTDATA / "chemnitz-sample.txt", "chemnitz", "chemnitz"),
        builder.StagedInput(split_dir / "en.data", "enwiktionary", "wiktionary_split"),
    ]


def run_golden_build(tmp_path: Path, split_dir: Path) -> Path:
    out = tmp_path / "lexicon.db"
    builder.run_staged_build(
        schema=HERE / "schema.sql",
        out=out,
        inputs=staged_inputs(split_dir),
        stoplists={"en": builder.load_stoplist(TESTDATA / "stoplists" / "en.txt")},
        freq_fn=lambda _: 100,
    )
    return out


# --- stoplists ---------------------------------------------------------------

def test_load_stoplist_ignores_comments_blanks_and_case_dupes():
    tokens = builder.load_stoplist(TESTDATA / "stoplists" / "en.txt")
    assert tokens == frozenset({"the", "of", "a", "and"})


def test_load_stoplist_missing_file_raises(tmp_path):
    with pytest.raises(FileNotFoundError):
        builder.load_stoplist(tmp_path / "no-such-stoplist.txt")


# --- stage 1: splitter -------------------------------------------------------

def test_split_wiktionary_dump_matches_goldens(tmp_path):
    split_dir = tmp_path / "split"
    stats = builder.split_wiktionary_dump(
        TESTDATA / "wiktionary-sample.xml", split_dir, SPLIT_LANGS
    )
    assert stats["pages"] == 5
    assert stats["sections_written"] == {"en": 2, "es": 1, "de": 2}
    # Appendix:English is a namespace title and is skipped; Talk:heart
    # is an unknown "Prefix:" title — kept, and counted, not dropped.
    assert stats["skipped_titles"] == 1
    assert stats["colon_titles"] == 1
    assert stats["colon_title_samples"] == ["Talk:heart"]
    for lang in ("en", "es", "de"):
        assert_matches_golden(
            f"wiktionary-split-{lang}.data",
            (split_dir / f"{lang}.data").read_text(encoding="utf-8"),
        )


def test_split_wiktionary_dump_reads_bz2(tmp_path):
    compressed = tmp_path / "sample.xml.bz2"
    compressed.write_bytes(bz2.compress(
        (TESTDATA / "wiktionary-sample.xml").read_bytes()
    ))
    split_dir = tmp_path / "split"
    builder.split_wiktionary_dump(compressed, split_dir, SPLIT_LANGS)
    assert_matches_golden(
        "wiktionary-split-en.data",
        (split_dir / "en.data").read_text(encoding="utf-8"),
    )


def test_split_carries_translingual_into_language_sections(tmp_path):
    split_dir = tmp_path / "split"
    builder.split_wiktionary_dump(
        TESTDATA / "wiktionary-sample.xml", split_dir, SPLIT_LANGS
    )
    records = [
        json.loads(line)
        for line in (split_dir / "en.data").read_text(encoding="utf-8").splitlines()
    ]
    heart = next(r for r in records if r["title"] == "heart")
    assert heart["heading"] == "==English=="
    # The Translingual section ("A symbol of love.") is appended to the
    # English section, as WiktionarySplitter does.
    assert "A symbol of love." in heart["text"]
    assert "A muscular organ that pumps blood." in heart["text"]


# --- stage 2: input parsers --------------------------------------------------

def _fresh_conn(tmp_path):
    conn = sqlite3.connect(tmp_path / "parse.db")
    conn.executescript((HERE / "schema.sql").read_text(encoding="utf-8"))
    return conn


def _ctx():
    return {"lemma_to_ids": {}, "freq_fn": lambda _: 100}


def test_tab_separated_parser(tmp_path):
    conn = _fresh_conn(tmp_path)
    source = builder.EntrySource("tab", "tab_separated")
    stats = builder.parse_tab_separated(
        conn, TESTDATA / "tab-sample.tsv", source, _ctx()
    )
    assert stats == {"lines": 4, "entries": 2, "dropped_malformed": 1, "dropped_lemma": 0}
    assert source.entries == 2
    rows = conn.execute(
        "SELECT lemma, pos FROM words ORDER BY lemma"
    ).fetchall()
    assert rows == [("cordial", "adjective"), ("petrichor", "other")]
    assert conn.execute(
        "SELECT definition FROM senses s JOIN words w ON w.id = s.word_id "
        "WHERE w.lemma = 'petrichor'"
    ).fetchone()[0].startswith("The distinctive scent")
    conn.close()


def test_tab_separated_parser_flip_columns(tmp_path):
    conn = _fresh_conn(tmp_path)
    source = builder.EntrySource("tab", "tab_separated")
    stats = builder.parse_tab_separated(
        conn, TESTDATA / "tab-sample.tsv", source, _ctx(), flip_columns=True
    )
    # Flipped: the definition becomes the lemma. The long petrichor
    # definition (70 chars) trips the 45-char lemma guard and is dropped;
    # the cordial line flips cleanly.
    assert stats["entries"] == 1
    assert stats["dropped_lemma"] == 1
    lemmas = {row[0] for row in conn.execute("SELECT lemma FROM words")}
    assert lemmas == {"Friendly and warm."}
    conn.close()


def test_chemnitz_parser(tmp_path):
    conn = _fresh_conn(tmp_path)
    source = builder.EntrySource("chemnitz", "chemnitz")
    stats = builder.parse_chemnitz(
        conn, TESTDATA / "chemnitz-sample.txt", source, _ctx()
    )
    assert stats == {"lines": 4, "entries": 2, "dropped_malformed": 1, "dropped_lemma": 0}
    definitions = [
        row[0] for row in conn.execute(
            "SELECT s.definition FROM senses s JOIN words w ON w.id = s.word_id "
            "WHERE w.lemma = 'hollow' ORDER BY s.sense_order"
        )
    ]
    assert definitions == ["empty", "not solid"]
    conn.close()


def test_wiktionary_split_parser_skips_headings_and_namespaces(tmp_path):
    split_dir = tmp_path / "split"
    builder.split_wiktionary_dump(
        TESTDATA / "wiktionary-sample.xml", split_dir, SPLIT_LANGS
    )
    conn = _fresh_conn(tmp_path)
    source = builder.EntrySource("enwiktionary", "wiktionary_split")
    stats = builder.parse_wiktionary_split(
        conn, split_dir / "en.data", source, _ctx()
    )
    assert stats["entries"] == 1
    assert stats["dropped_namespace"] == 1  # Talk:heart is not a lemma
    # The definition is the gloss, not the "===Etymology 1===" heading
    # that opens the section.
    definition = conn.execute(
        "SELECT s.definition FROM senses s JOIN words w ON w.id = s.word_id "
        "WHERE w.lemma = 'heart'"
    ).fetchone()[0]
    assert definition == "A muscular organ that pumps blood."
    conn.close()


def test_kaikki_input_page_limit(tmp_path):
    conn = _fresh_conn(tmp_path)
    source = builder.EntrySource("kaikki", "kaikki_jsonl")
    stats = builder.parse_kaikki_input(
        conn, TESTDATA / "kaikki-sample.jsonl", source, _ctx(), page_limit=2
    )
    assert stats["lines"] == 2
    assert stats["words"] == 2
    assert stats["dropped_non_english"] == 0  # the fr line was never read
    assert source.entries == 2
    conn.close()


def test_same_word_from_two_inputs_continues_sense_order(tmp_path):
    conn = _fresh_conn(tmp_path)
    ctx = _ctx()
    builder.parse_tab_separated(
        conn, TESTDATA / "tab-sample.tsv",
        builder.EntrySource("tab", "tab_separated"), ctx,
    )
    # petrichor again, from a second source: its sense must be order 1,
    # not a second order-0 row.
    second = tmp_path / "again.tsv"
    second.write_text("petrichor\tA second gloss for the same word.\n", encoding="utf-8")
    builder.parse_tab_separated(
        conn, second, builder.EntrySource("again", "tab_separated"), ctx
    )
    orders = [
        row[0] for row in conn.execute(
            "SELECT s.sense_order FROM senses s JOIN words w ON w.id = s.word_id "
            "WHERE w.lemma = 'petrichor' ORDER BY s.sense_order"
        )
    ]
    assert orders == [0, 1]
    conn.close()


# --- stage 2+3: full staged build --------------------------------------------

def test_staged_build_matches_golden_snapshot(tmp_path):
    split_dir = tmp_path / "split"
    builder.split_wiktionary_dump(
        TESTDATA / "wiktionary-sample.xml", split_dir, SPLIT_LANGS
    )
    out = run_golden_build(tmp_path, split_dir)
    conn = sqlite3.connect(out)
    try:
        assert_matches_golden("staged-build-snapshot.txt", dump_snapshot(conn))
    finally:
        conn.close()


def test_staged_build_records_provenance_and_top_tokens(tmp_path, capsys):
    split_dir = tmp_path / "split"
    builder.split_wiktionary_dump(
        TESTDATA / "wiktionary-sample.xml", split_dir, SPLIT_LANGS
    )
    out = run_golden_build(tmp_path, split_dir)
    report = builder.run_staged_build(
        schema=HERE / "schema.sql",
        out=tmp_path / "second.db",
        inputs=staged_inputs(split_dir),
        stoplists={"en": builder.load_stoplist(TESTDATA / "stoplists" / "en.txt")},
        freq_fn=lambda _: 100,
    )
    assert report["word_count"] == 7
    assert report["sources"] == [
        {"name": "kaikki", "format": "kaikki_jsonl", "entries": 2},
        {"name": "tab", "format": "tab_separated", "entries": 2},
        {"name": "chemnitz", "format": "chemnitz", "entries": 2},
        {"name": "enwiktionary", "format": "wiktionary_split", "entries": 1},
    ]
    conn = sqlite3.connect(out)
    try:
        meta = dict(conn.execute("SELECT key, value FROM db_meta"))
        assert json.loads(meta["etl_sources"]) == ["kaikki", "tab", "chemnitz", "enwiktionary"]
        assert json.loads(meta["etl_source:kaikki"]) == {
            "format": "kaikki_jsonl", "entries": 2, "file": "kaikki-sample.jsonl",
        }
        assert json.loads(meta["etl_stoplist:en"]) == {"tokens": 4}
        assert meta["word_count"] == "7"
    finally:
        conn.close()
    # The top-50 sanity signal: stoplisted tokens never appear, and the
    # twice-shared gloss ("A muscular organ that pumps blood.") puts its
    # tokens at count 2, ahead of the singletons.
    top = dict(report["top_tokens"])
    assert "the" not in top and "of" not in top and "and" not in top
    assert top["blood"] == 2 and top["muscular"] == 2
    assert report["top_tokens"][0][0] == "blood"  # count desc, token asc
    printed = capsys.readouterr().out
    assert "Most common tokens:" in printed
    assert "provenance: kaikki=2 (kaikki_jsonl)" in printed


def test_most_common_tokens_respects_stoplist_and_is_deterministic(tmp_path):
    conn = _fresh_conn(tmp_path)
    ctx = _ctx()
    builder.parse_tab_separated(
        conn, TESTDATA / "tab-sample.tsv",
        builder.EntrySource("tab", "tab_separated"), ctx,
    )
    plain = builder.most_common_tokens(conn)
    assert dict(plain)["the"] == 2  # "The ... the first rain ..." unfiltered
    filtered = builder.most_common_tokens(conn, frozenset({"the"}))
    assert "the" not in dict(filtered)
    # Same input twice -> identical order (ties break by token).
    assert builder.most_common_tokens(conn) == plain
    conn.close()


def test_staged_build_rejects_unknown_format(tmp_path):
    with pytest.raises(ValueError, match="unknown input format"):
        builder.run_staged_build(
            schema=HERE / "schema.sql",
            out=tmp_path / "out.db",
            inputs=[builder.StagedInput(
                TESTDATA / "tab-sample.tsv", "tab", "no_such_format"
            )],
            freq_fn=lambda _: 100,
        )
    assert not (tmp_path / "out.db").exists()
    assert not (tmp_path / "out.db.tmp").exists()


def test_staged_build_requires_an_input(tmp_path):
    with pytest.raises(ValueError, match="at least one --inputN"):
        builder.run_staged_build(
            schema=HERE / "schema.sql",
            out=tmp_path / "out.db",
            inputs=[],
            freq_fn=lambda _: 100,
        )


def test_staged_main_cli_builds_db(tmp_path, monkeypatch):
    out = tmp_path / "cli.db"
    argv = [
        "--schema", str(HERE / "schema.sql"),
        "--out", str(out),
        "--input0", str(TESTDATA / "tab-sample.tsv"),
        "--input0Name", "tab",
        "--input0Format", "tab_separated",
    ]
    monkeypatch.setattr(sys, "argv", ["build_lexicon.py", "staged", *argv])
    builder.staged_main(argv)
    assert out.exists()
    assert not (tmp_path / "cli.db.tmp").exists()
    conn = sqlite3.connect(out)
    try:
        assert conn.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
        assert conn.execute("SELECT COUNT(*) FROM words").fetchone()[0] == 2
    finally:
        conn.close()


def test_staged_main_cli_with_dump_split(tmp_path, monkeypatch):
    out = tmp_path / "cli-split.db"
    argv = [
        "--schema", str(HERE / "schema.sql"),
        "--out", str(out),
        "--dump", str(TESTDATA / "wiktionary-sample.xml"),
        "--split-out-dir", str(tmp_path / "split"),
        "--split-langs", "en",
        "--input0", str(tmp_path / "split" / "en.data"),
        "--input0Name", "enwiktionary",
        "--input0Format", "wiktionary_split",
    ]
    monkeypatch.setattr(sys, "argv", ["build_lexicon.py", "staged", *argv])
    builder.staged_main(argv)
    conn = sqlite3.connect(out)
    try:
        assert conn.execute("SELECT COUNT(*) FROM words").fetchone()[0] == 1
        assert conn.execute(
            "SELECT lemma FROM words"
        ).fetchone()[0] == "heart"
    finally:
        conn.close()


# --- queries.py: pluggable stoplist -------------------------------------------

def test_reverse_search_with_file_stoplist(tmp_path):
    db_path = tmp_path / "stoplist.db"
    conn = sqlite3.connect(db_path)
    conn.executescript((HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (?, ?, ?, 'noun', ?)",
        [(1, "rain", "rain", 100), (2, "petrichor", "petrichor", 100)],
    )
    conn.executemany(
        "INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, ?)",
        [(1, "Water falling from clouds."), (2, "The smell of rain.")],
    )
    builder.finalize_db(conn)
    # Default stoplist drops "the": "the rain" searches for rain only,
    # so both words match.
    assert {lemma for _id, lemma in queries.reverse_search(conn, "the rain", limit=5)} == {
        "rain", "petrichor",
    }
    # Empty stoplist keeps "the" as a query token: only the definition
    # containing both "the" and "rain" matches.
    assert queries.reverse_search(conn, "the rain", limit=5, stoplist=frozenset()) == [
        (2, "petrichor"),
    ]
    # A file-loaded stoplist behaves the same as the equivalent set.
    stoplist = builder.load_stoplist(TESTDATA / "stoplists" / "en.txt")
    assert queries.reverse_search(conn, "the rain", limit=5, stoplist=stoplist) == (
        queries.reverse_search(conn, "the rain", limit=5)
    )
    conn.close()


def test_queries_main_accepts_stoplist_flag(tmp_path):
    # A DB where the hardcoded "smell of rain" reverse search hits:
    # petrichor's definition contains both tokens.
    db_path = tmp_path / "probe.db"
    conn = sqlite3.connect(db_path)
    conn.executescript((HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (?, ?, ?, 'noun', ?)",
        [(1, "rain", "rain", 100), (2, "petrichor", "petrichor", 100)],
    )
    conn.executemany(
        "INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, ?)",
        [(1, "Water falling from clouds."), (2, "The smell of rain.")],
    )
    builder.finalize_db(conn)
    conn.close()
    result = subprocess.run(
        [sys.executable, str(HERE / "queries.py"),
         "--db", str(db_path), "--word", "petrichor",
         "--stoplist", str(TESTDATA / "stoplists" / "en.txt")],
        capture_output=True, text=True, cwd=HERE,
    )
    assert result.returncode == 0, result.stderr
    assert "FTS5 reverse search ('smell of rain')" in result.stdout
    assert "petrichor" in result.stdout
