# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""SW-P10 (ETL silent-drop batch): SW-l3, SW-l4, SW-l5, SW-l7, SW-l8.

Every test here pins a behaviour that used to fail silently: Kaikki drops
counted by cause with line-numbered JSONL errors, pyphen failures counted
instead of swallowed, CMUdict undecodable lines counted instead of
errors="ignore"-dropped, .ogg post-write validation, and atomic
force-regeneration of the visual assets.
"""

import json
import sqlite3
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

import build_lexicon as builder

HERE = Path(__file__).resolve().parent
SCHEMA = HERE / "schema.sql"


# --- SW-l8 needs PIL, which the prescribed venv does not have ------------
# (SW-L1, owned by SW-P4/PR #57). Stub it before importing the generator so
# these tests exercise the real plan/publish code with a fake image writer.
class _FakeImage:
    def __init__(self, mode, size):
        self.mode = mode
        self.size = size

    def load(self):
        return self

    def __setitem__(self, key, value):
        pass

    def save(self, buf, format=None):
        buf.write(b"\x89PNG\r\n\x1a\nFAKEGRAIN")


sys.modules.setdefault(
    "PIL", SimpleNamespace(Image=SimpleNamespace(new=lambda mode, size: _FakeImage(mode, size)))
)

import generate_audio_assets as audio_gen
import generate_visual_assets as visual_gen


def _seed_conn(tmp_path, name="test.db"):
    conn = sqlite3.connect(tmp_path / name)
    conn.executescript(SCHEMA.read_text(encoding="utf-8"))
    return conn


# ---------------------------------------------------------------- SW-l3


def _kaikki_entry(word, n_senses=1, lang_code="en", pos="noun"):
    return {
        "lang_code": lang_code,
        "word": word,
        "pos": pos,
        "senses": [{"glosses": [f"sense {i} of {word}"]} for i in range(n_senses)],
    }


def test_ingest_kaikki_counts_drops_by_reason(tmp_path, capsys):
    kaikki = tmp_path / "sample.jsonl"
    entries = [
        _kaikki_entry("heart", n_senses=1),
        _kaikki_entry("run", n_senses=10),  # 8 kept, 2 capped
        _kaikki_entry("coeur", lang_code="fr"),  # non-English
        {"lang_code": "en", "word": "x" * 46, "pos": "noun",
         "senses": [{"glosses": ["too long"]}]},  # lemma > 45 chars
        {"lang_code": "en", "word": "empty", "pos": "noun",
         "senses": [{"form_of": [{"word": "empt"}]}]},  # no usable senses
        {"lang_code": "ine-pro", "word": "ker", "pos": "root",
         "senses": [{"glosses": ["heart"]}]},  # PIE root, not a drop
    ]
    kaikki.write_text("\n".join(json.dumps(e) for e in entries) + "\n", encoding="utf-8")
    conn = _seed_conn(tmp_path)

    lemma_to_ids, stats = builder.ingest_kaikki(conn, kaikki, lambda _: 100)

    assert stats["lines"] == 6
    assert stats["words"] == 2
    assert stats["pie_roots"] == 1
    assert stats["dropped_non_english"] == 1
    assert stats["dropped_lemma_too_long"] == 1
    assert stats["dropped_no_usable_senses"] == 1
    assert stats["dropped_senses_capped"] == 2
    # The cap is documented in code, not a magic 8 in the loop.
    assert builder.MAX_SENSES_PER_WORD == 8
    assert conn.execute(
        "SELECT COUNT(*) FROM senses WHERE word_id = ?", (lemma_to_ids["run"][0],)
    ).fetchone()[0] == 8
    assert conn.execute("SELECT COUNT(*) FROM words").fetchone()[0] == 2
    # The summary line reports every drop cause.
    out = capsys.readouterr().out
    assert "kaikki:" in out and "dropped:" in out
    assert "non_english=1" in out and "senses_capped=2" in out
    conn.close()


def test_ingest_kaikki_parse_error_names_line_number(tmp_path):
    kaikki = tmp_path / "bad.jsonl"
    kaikki.write_text(
        json.dumps(_kaikki_entry("heart")) + "\n{not json\n" + json.dumps(_kaikki_entry("run")) + "\n",
        encoding="utf-8",
    )
    conn = _seed_conn(tmp_path)

    with pytest.raises(ValueError) as excinfo:
        builder.ingest_kaikki(conn, kaikki, lambda _: 100)
    # The error names the file and the 1-based JSONL line; the old code
    # aborted with a bare JSONDecodeError and no indication of where.
    assert "line 2" in str(excinfo.value)
    assert str(kaikki) in str(excinfo.value)
    conn.close()


# ---------------------------------------------------------------- SW-l4


class _FailingHyphenator:
    def inserted(self, word, sep):
        raise RuntimeError("pyphen boom")


def _fake_pyphen(monkeypatch):
    monkeypatch.setitem(
        sys.modules, "pyphen", SimpleNamespace(Pyphen=lambda lang: _FailingHyphenator())
    )


def test_best_syllable_text_counts_pyphen_failure():
    stats: dict = {}
    # "melancholy" has no usable pyphen output here, but the orthographic
    # splitter still finds the count-matching split — the point is the
    # failure is counted, not swallowed.
    assert builder._best_syllable_text("melancholy", 4, _FailingHyphenator(), stats) == "mel·an·chol·y"
    assert stats["pyphen_failures"] == 1
    assert stats["pyphen_failed_lemmas"] == ["melancholy"]


def test_backfill_counts_pyphen_failures_in_stats(tmp_path, monkeypatch, capsys):
    _fake_pyphen(monkeypatch)
    conn = _seed_conn(tmp_path)
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, syllable_count) "
        "VALUES (?, ?, ?, 'noun', ?, ?)",
        [
            (1, "melancholy", "melancholy", None, 4),
            (2, "ephemeral", "ephemeral", None, 4),
            (3, "heart", "heart", None, 1),
        ],
    )
    conn.commit()

    stats = builder.backfill_syllable_text(conn)

    # Both multi-syllable words went through the failing pyphen; both
    # still filled via the orthographic fallback.
    assert stats["pyphen_failures"] == 2
    assert stats["filled"] == 3
    assert set(stats["pyphen_failed_lemmas"]) == {"melancholy", "ephemeral"}
    # Dead-letter report: stderr warning + the count in the build report.
    err = capsys.readouterr().err
    assert "pyphen failed for 2 word(s)" in err
    texts = {r[0]: r[1] for r in conn.execute("SELECT lemma, syllable_text FROM words")}
    assert texts["melancholy"] == "mel·an·chol·y"
    assert texts["ephemeral"] == "eph·em·er·al"
    conn.close()


def test_backfill_reports_zero_pyphen_failures_when_pyphen_absent(tmp_path):
    # Prescribed venv has no pyphen: hyphenator is None, nothing fails,
    # and the counter still exists (no KeyError in finalize_db's print).
    conn = _seed_conn(tmp_path)
    conn.execute(
        "INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, syllable_count) "
        "VALUES (1, 'heart', 'heart', 'noun', NULL, 1)"
    )
    conn.commit()

    stats = builder.backfill_syllable_text(conn)

    assert stats["pyphen_failures"] == 0
    assert stats["pyphen_failed_lemmas"] == []
    conn.close()


# ---------------------------------------------------------------- SW-l5


def test_ingest_cmudict_counts_undecodable_lines(tmp_path, capsys):
    cmu = tmp_path / "cmudict.dict"
    cmu.write_bytes(
        b";;; comment line\n"
        b"HELLO  HH AH0 L OW\n"
        b"BROKEN  B R OW \xff\xfe K AH0 N\n"  # undecodable bytes, line 3
        b"WORLD  W ER1 L D\n"
    )
    conn = _seed_conn(tmp_path)
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos) VALUES (?, ?, ?, 'noun')",
        [(1, "hello", "hello"), (2, "world", "world"), (3, "broken", "broken")],
    )
    conn.commit()

    stats = builder.ingest_cmudict(conn, cmu, {"hello": [1], "world": [2], "broken": [3]})

    assert stats["lines"] == 4
    assert stats["undecodable_lines"] == 1
    assert stats["inserted"] == 2
    # The good lines on either side still ingest; the bad line is skipped,
    # not silently byte-stripped into a wrong pronunciation.
    assert conn.execute("SELECT COUNT(*) FROM phonetics").fetchone()[0] == 2
    assert conn.execute(
        "SELECT COUNT(*) FROM phonetics WHERE word_id = 3"
    ).fetchone()[0] == 0
    captured = capsys.readouterr()
    assert "undecodable" in captured.err and "line numbers: [3]" in captured.err
    assert "cmudict:" in captured.out and "1 undecodable lines" in captured.out
    conn.close()


def test_ingest_cmudict_clean_file_reports_zero_undecodable(tmp_path):
    cmu = tmp_path / "cmudict.dict"
    cmu.write_text("HELLO  HH AH0 L OW\n", encoding="utf-8")
    conn = _seed_conn(tmp_path)
    conn.execute("INSERT INTO words (id, lemma, lemma_lower, pos) VALUES (1, 'hello', 'hello', 'noun')")
    conn.commit()

    stats = builder.ingest_cmudict(conn, cmu, {"hello": [1]})

    # OE-m1/OE-m2: ingest_cmudict also reports the counted drops and the
    # disputed-variant count (all zero on a clean file).
    assert stats == {
        "lines": 1,
        "inserted": 1,
        "undecodable_lines": 0,
        "dropped_unmatched": 0,
        "dropped_vowelless": 0,
        "syllable_disputed": 0,
        "disputed_lemmas": [],
    }
    conn.close()


# ---------------------------------------------------------------- SW-l7


def test_validate_ogg_accepts_valid_header(tmp_path):
    ogg = tmp_path / "sfx_word_open.ogg"
    ogg.write_bytes(b"OggS" + b"\x00" * 100)
    assert audio_gen.validate_ogg(ogg) == 104


def test_validate_ogg_rejects_missing_empty_and_bad_magic(tmp_path):
    with pytest.raises(ValueError, match="does not exist"):
        audio_gen.validate_ogg(tmp_path / "nope.ogg")
    empty = tmp_path / "empty.ogg"
    empty.write_bytes(b"")
    with pytest.raises(ValueError, match="is empty"):
        audio_gen.validate_ogg(empty)
    bad = tmp_path / "bad.ogg"
    bad.write_bytes(b"RIFF" + b"\x00" * 100)
    with pytest.raises(ValueError, match="bad magic"):
        audio_gen.validate_ogg(bad)


def test_publish_ogg_validates_before_replacing_target(tmp_path):
    target = tmp_path / "sfx_pin_snap.ogg"
    target.write_bytes(b"OggS" + b"old-good-content")
    bad_tmp = tmp_path / "tmp.ogg"
    bad_tmp.write_bytes(b"RIFF" + b"\x00" * 50)

    with pytest.raises(ValueError, match="bad magic"):
        audio_gen.publish_ogg(bad_tmp, target)
    # The previous good target is untouched; the failed temp is left for
    # the caller to clean up (main() unlinks it in a finally).
    assert target.read_bytes() == b"OggS" + b"old-good-content"


def test_publish_ogg_installs_validated_target_and_removes_temp(tmp_path):
    target = tmp_path / "sfx_pin_snap.ogg"
    target.write_bytes(b"OggS" + b"old")
    good_tmp = tmp_path / "tmp.ogg"
    good_tmp.write_bytes(b"OggS" + b"new-valid-content")

    size = audio_gen.publish_ogg(good_tmp, target)

    assert size == len(b"OggS" + b"new-valid-content")
    assert target.read_bytes() == b"OggS" + b"new-valid-content"
    assert not good_tmp.exists()


# ---------------------------------------------------------------- SW-l8


def _visual_tmp(tmp_path, monkeypatch, assets):
    """Point the visual generator at tmp dirs + a synthetic manifest."""
    root = tmp_path / "root"
    manifest = tmp_path / "manifest.json"
    manifest.write_text(json.dumps({"assets": assets}), encoding="utf-8")
    monkeypatch.setattr(visual_gen, "ROOT", root)
    monkeypatch.setattr(visual_gen, "MANIFEST", manifest)
    monkeypatch.setattr(visual_gen, "DRAWABLE", root / "android/app/src/main/res/drawable")
    monkeypatch.setattr(visual_gen, "MIPMAP", root / "android/app/src/main/res/mipmap-anydpi-v26")
    monkeypatch.setattr(sys, "argv", ["generate_visual_assets.py", "--force-legacy-procedural"])
    return root


def test_force_regeneration_plans_before_writing(tmp_path, monkeypatch):
    # First asset is fine; the second is unhandled. The old code wrote the
    # first asset, then died mid-set. The plan-first code must write nothing.
    root = _visual_tmp(tmp_path, monkeypatch, [
        {"id": "ic_launcher_foreground",
         "dest": "android/app/src/main/res/drawable/ic_launcher_foreground.xml"},
        {"id": "mystery_asset",
         "dest": "android/app/src/main/res/drawable/mystery.xml"},
    ])
    with pytest.raises(SystemExit, match="Unhandled manifest asset: mystery_asset"):
        visual_gen.main()
    assert [p for p in root.rglob("*") if p.is_file()] == []


def test_force_regeneration_logs_files_and_writes_atomically(tmp_path, monkeypatch, capsys):
    root = _visual_tmp(tmp_path, monkeypatch, [
        {"id": "ic_launcher_foreground",
         "dest": "android/app/src/main/res/drawable/ic_launcher_foreground.xml"},
        {"id": "bg_parchment_grain", "size_px": 4,
         "dest": "android/app/src/main/res/drawable/bg_parchment_grain.png"},
    ])
    fg = root / "android/app/src/main/res/drawable/ic_launcher_foreground.xml"
    grain = root / "android/app/src/main/res/drawable/bg_parchment_grain.png"
    fg.parent.mkdir(parents=True, exist_ok=True)
    fg.write_text("OLD SHIPPED ART", encoding="utf-8")
    grain.write_bytes(b"OLD SHIPPED PNG")

    visual_gen.main()

    out = capsys.readouterr().out
    # Clear pre-write line naming every file about to be overwritten.
    assert "about to overwrite 3 shipped asset(s)" in out
    assert "ic_launcher_foreground.xml" in out
    assert "bg_parchment_grain.png" in out
    assert "ic_launcher.xml" in out
    # Destinations replaced with regenerated content, no temp files left.
    assert fg.read_text(encoding="utf-8").startswith("<vector")
    assert grain.read_bytes().startswith(b"\x89PNG")
    assert (root / "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml").exists()
    assert [p for p in root.rglob("*.tmp")] == []
    assert [p for p in root.rglob(".*.tmp")] == []


def test_publish_atomically_replaces_without_temp_leftovers(tmp_path):
    dest = tmp_path / "out.xml"
    dest.write_text("OLD", encoding="utf-8")

    visual_gen.publish_atomically([(dest, b"NEW")])

    assert dest.read_bytes() == b"NEW"
    assert [p for p in tmp_path.iterdir() if p.name.startswith(".out.xml.")] == []
