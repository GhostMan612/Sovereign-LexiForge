# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

import gzip
import io
import json
import sqlite3
import subprocess
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

import build_lexicon as builder
import fetch_and_build_full as pipeline
import queries
from build_seed_db import build


def response(data, expected=None):
    stream = io.BytesIO(data)
    stream.headers = {"Content-Length": str(len(data) if expected is None else expected)}
    return stream


def test_download_promotes_only_complete_file(tmp_path, monkeypatch):
    monkeypatch.setattr(pipeline, "RAW", tmp_path)
    payload = gzip.compress(b"valid corpus\n" * 100)
    monkeypatch.setattr(pipeline.urllib.request, "urlopen", lambda *a, **kw: response(payload))
    target = pipeline.download("corpus.gz", "https://example.invalid/corpus.gz")
    assert target.read_bytes() == payload
    assert not target.with_name("corpus.gz.part").exists()
    # Only a file with a matching complete-download receipt may be reused.
    monkeypatch.setattr(pipeline.urllib.request, "urlopen", lambda *a, **kw: pytest.fail("unexpected download"))
    assert pipeline.download("corpus.gz", "https://example.invalid/corpus.gz") == target


def test_legacy_partial_cache_is_not_silently_reused(tmp_path, monkeypatch):
    monkeypatch.setattr(pipeline, "RAW", tmp_path)
    (tmp_path / "corpus.gz").write_bytes(b"partial old download")
    payload = gzip.compress(b"complete")
    monkeypatch.setattr(pipeline.urllib.request, "urlopen", lambda *a, **kw: response(payload))
    assert pipeline.download("corpus.gz", "https://example.invalid/corpus.gz").read_bytes() == payload


@pytest.mark.parametrize("payload,expected", [(b"short", 100), (b"not gzip", 8)])
def test_download_rejects_truncation_and_bad_gzip(tmp_path, monkeypatch, payload, expected):
    monkeypatch.setattr(pipeline, "RAW", tmp_path)
    monkeypatch.setattr(pipeline.urllib.request, "urlopen", lambda *a, **kw: response(payload, expected))
    with pytest.raises((OSError, EOFError)):
        pipeline.download("corpus.gz", "https://example.invalid/corpus.gz")
    assert not (tmp_path / "corpus.gz").exists()
    assert not (tmp_path / "corpus.gz.part").exists()


def prepare_report(tmp_path, monkeypatch, code):
    db = build(pipeline.HERE / "schema.sql", tmp_path / "lexicon.db")
    monkeypatch.setattr(pipeline, "DB", db)
    monkeypatch.setattr(pipeline, "GZ", tmp_path / "missing.gz")
    # MB-P3: the probe runs through run_checked, not subprocess.run —
    # patch the module's seam, same stub shape as before.
    monkeypatch.setattr(pipeline, "run_checked", lambda *a, **kw: SimpleNamespace(
        returncode=code, stdout="probe output", stderr="probe failure" if code else "",
    ))


def test_verify_only_tolerates_missing_archive(tmp_path, monkeypatch, capsys):
    prepare_report(tmp_path, monkeypatch, 0)
    pipeline.report()
    assert "gzipped not present" in capsys.readouterr().out


def test_report_propagates_failed_probes(tmp_path, monkeypatch):
    prepare_report(tmp_path, monkeypatch, 1)
    with pytest.raises(SystemExit) as error:
        pipeline.report()
    assert error.value.code == 1


def test_verify_only_fails_cleanly_when_db_missing(tmp_path, monkeypatch, capsys):
    monkeypatch.setattr(pipeline, "DB", tmp_path / "missing_lexicon.db")
    with pytest.raises(SystemExit) as error:
        pipeline.report()
    assert error.value.code == 1
    assert "not found" in capsys.readouterr().err.lower()


def test_fts_reverse_search_prefers_petrichor_over_earlier_distractor(tmp_path):
    db_path = tmp_path / "rank_test.db"
    conn = sqlite3.connect(db_path)
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (?, ?, ?, 'noun', ?)",
        [
            (1, "onding", "onding", 80000),
            (2, "smell", "smell", 35100),
            (3, "scent", "scent", 41800),
            (4, "petrichor", "petrichor", 64000),
        ],
    )
    conn.executemany(
        "INSERT INTO senses (word_id, sense_order, definition) VALUES (?, ?, ?)",
        [
            (1, 0, "Breathing; smelling."),
            (1, 1, "A heavy continuous fall of rain."),
            (2, 0, "A sensation perceived by the nose."),
            (3, 0, "A distinctive odour or aroma."),
            (4, 0, "The distinctive scent accompanying the first rain after dry weather."),
        ],
    )
    conn.execute("INSERT INTO ontology_edges VALUES (2, 3, 'SYN', 'wikt')")
    builder.finalize_db(conn)

    # Unranked FTS without synonym expansion returns only the earlier-rowid homonym distractor.
    unranked = conn.execute(
        "SELECT word_id, lemma FROM lexicon_fts WHERE lexicon_fts MATCH 'smell rain' LIMIT 5"
    ).fetchall()
    assert unranked[0][1] == "onding"

    # Ranked reverse_search returns petrichor first despite higher word_id.
    ranked = queries.reverse_search(conn, "smell of rain", limit=5)
    assert ranked[0] == (4, "petrichor")
    conn.close()


def test_finalize_db_populates_pie_roots_from_ine_pro_etymology_nodes(tmp_path):
    kaikki = tmp_path / "sample.jsonl"
    entry = {
        "lang_code": "en",
        "word": "heart",
        "pos": "noun",
        "senses": [{"glosses": ["A muscular organ that pumps blood."]}],
        "etymology_templates": [
            {"name": "inh", "args": {"1": "en", "2": "ine-pro", "3": "ḱḗr", "4": "heart"}},
            # Unglossed ancestor: must become an etymology node but NOT a pie_roots row.
            {"name": "inh", "args": {"1": "en", "2": "ine-pro", "3": "bʰer-"}},
        ],
    }
    kaikki.write_text(json.dumps(entry) + "\n", encoding="utf-8")
    conn = sqlite3.connect(tmp_path / "pie_test.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    builder.ingest_kaikki(conn, kaikki, lambda _: 100)
    assert conn.execute("SELECT COUNT(*) FROM pie_roots").fetchone()[0] == 0
    builder.finalize_db(conn)
    rows = conn.execute("SELECT root_lemma, core_meaning, etym_node_id FROM pie_roots").fetchall()
    assert len(rows) == 1
    assert rows[0][0] == "*ḱḗr" and rows[0][1] == "heart" and rows[0][2] is not None
    # Backfill covers exactly the glossed ine-pro nodes; the unglossed node stays out.
    glossed = conn.execute(
        "SELECT COUNT(*) FROM etymology_nodes "
        "WHERE lang_code = 'ine-pro' AND gloss IS NOT NULL AND TRIM(gloss) != ''"
    ).fetchone()[0]
    assert conn.execute("SELECT COUNT(*) FROM pie_roots").fetchone()[0] == glossed
    assert conn.execute(
        "SELECT COUNT(*) FROM pie_roots WHERE root_lemma = '*bʰer-'"
    ).fetchone()[0] == 0
    # Every row satisfies the invariants the app validation gate relies on
    # (M10/m26): *-prefixed lemma, non-empty core_meaning, linked node id.
    assert conn.execute(
        "SELECT COUNT(*) FROM pie_roots "
        "WHERE root_lemma NOT LIKE '*%' OR core_meaning IS NULL "
        "OR TRIM(core_meaning) = '' OR etym_node_id IS NULL"
    ).fetchone()[0] == 0
    conn.close()


def test_extract_syllable_text_uses_kaikki_hyphenations():
    # Real shapes from the raw 2026-12-02 Kaikki dump.
    assert builder.extract_syllable_text(
        {"hyphenations": [{"parts": ["cor", "dial"]}]}, "cordial"
    ) == "cor·dial"
    assert builder.extract_syllable_text(
        {"hyphenations": [{"parts": ["dic", "tion", "a", "ry"]}, {"parts": ["dic", "tion", "ary"]}]},
        "dictionary",
    ) == "dic·tion·a·ry"
    assert builder.extract_syllable_text(
        {"hyphenations": [{"parts": ["pe", "tri", "chor"]}]}, "petrichor"
    ) == "pe·tri·chor"
    # "fiber" is the one word the shipped slim DB had text for: its parts
    # already contain the dot.
    assert builder.extract_syllable_text(
        {"hyphenation": ["fi·ber"], "hyphenations": [{"parts": ["fi·ber"]}]}, "fiber"
    ) == "fi·ber"
    # Tier 2: sounds hyphenation string, then legacy top-level key.
    assert builder.extract_syllable_text(
        {"sounds": [{"hyphenation": "mel·an·chol·y"}]}, "melancholy"
    ) == "mel·an·chol·y"
    assert builder.extract_syllable_text({"hyphenation": ["vig", "i", "lant"]}, "vigilant") == "vig·i·lant"
    # No hyphenation anywhere -> None (tier 3 fills it later).
    assert builder.extract_syllable_text({"hyphenations": None, "sounds": [{"ipa": "/ˈmɛlənkəli/"}]}, "melancholy") is None
    # Parts that rejoin to a different spelling are rejected, not trusted.
    assert builder.extract_syllable_text(
        {"hyphenations": [{"parts": ["or", "gan", "ise"]}]}, "organize"
    ) is None


def test_split_syllables_orthographic_aligns_to_syllable_count():
    split = builder.split_syllables_orthographic
    assert split("melancholy", 4) == ["mel", "an", "chol", "y"]
    assert split("ephemeral", 4) == ["eph", "em", "er", "al"]
    assert split("dictionary", 4) == ["dic", "tion", "ar", "y"]
    assert split("fiber", 2) == ["fib", "er"]
    assert split("petrichor", 3) == ["pet", "ri", "chor"]
    assert split("vigilant", 3) == ["vig", "il", "ant"]
    assert split("mother", 2) == ["moth", "er"]
    assert split("teacher", 2) == ["teach", "er"]
    # Count-correct fallback splits; Kaikki tier 1 gives the standard form
    # (psy·chol·o·gy) for words that carry hyphenations.
    assert split("psychology", 4) == ["psy", "chol", "og", "y"]
    assert split("heart", 1) == ["heart"]
    assert split("free", 1) == ["free"]
    # Multi-vowel clusters split when the count demands one more part.
    assert split("melancholia", 5) == ["mel", "an", "chol", "i", "a"]
    assert split("poetry", 3) == ["po", "et", "ry"]
    # Silent-e words merge back to a single part.
    assert split("style", 1) == ["style"]
    assert split("create", 2) == ["creat", "e"]
    # Hyphenated compounds split per segment.
    assert split("mother-in-law", 4) == ["moth", "er", "in", "law"]


def test_best_syllable_text_spells_initialisms_letter_by_letter():
    # Tier 4 (m20): CMU pronounces initialisms one syllable per letter,
    # but Kaikki hyphenation merges letters ("US·A", 2 parts vs count 3).
    # No pyphen needed here: the spelling runs before every other tier.
    best = builder._best_syllable_text
    assert best("USA", 3, None) == "U·S·A"
    assert best("CEO", 3, None) == "C·E·O"
    assert best("TV", 2, None) == "T·V"
    assert best("U.S.A.", 3, None) == "U.·S.·A."
    assert best("A.M.", 2, None) == "A.·M."
    # Guard: the count must equal the letter count. NASA is pronounced as
    # a word (2 syllables, 4 letters), so it is NOT letter-spelled — the
    # orthographic tier still finds its count-matching split.
    assert best("NASA", 2, None) == "NAS·A"
    # Guard: FYI's CMU count (6) comes from the expanded phrase "for your
    # information", not the initialism — no letter-spelling, no repair.
    assert best("FYI", 6, None) == "FY·I"
    # Not all-caps: no spelling; the over-split merge in backfill owns it.
    assert best("McNabb", 2, None) is None


def test_backfill_repairs_syllable_count_mismatches(tmp_path):
    # m20, against the shipped slim's mismatch shapes (queried read-only,
    # 2026-12-04): 935 rows disagree, of which only the initialisms and
    # the lone-consonant over-splits are real defects with a safe repair.
    conn = sqlite3.connect(tmp_path / "mismatch_test.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, syllable_count) VALUES (?, ?, ?, 'noun', ?, ?)",
        [
            (1, "USA", "usa", "US·A", 3),
            (2, "CEO", "ceo", "CE·O", 3),
            (3, "U.S.A.", "u.s.a.", "U.·S.A.", 3),
            (4, "TV", "tv", None, 2),
            (5, "McNabb", "mcnabb", "Mc·N·abb", 2),
            (6, "Srpska", "srpska", "Srp·s·ka", 2),
            (7, "criticism", "criticism", "crit·i·cism", 4),
            (8, "Edinburgh", "edinburgh", "Ed·in·burgh", 4),
            (9, "FYI", "fyi", "FY·I", 6),
            (10, "NASA", "nasa", "NA·SA", 2),
            (11, "rhythm", "rhythm", None, 2),
        ],
    )
    stats = builder.backfill_syllable_text(conn)

    texts = {row[0]: row[1] for row in conn.execute("SELECT lemma, syllable_text FROM words")}
    assert texts["USA"] == "U·S·A"
    assert texts["CEO"] == "C·E·O"
    assert texts["U.S.A."] == "U.·S.·A."
    assert texts["TV"] == "T·V"
    assert texts["McNabb"] == "Mc·Nabb"
    assert texts["Srpska"] == "Srp·ska"
    # Convention differences, NOT defects: hyphenation merges two CMU
    # nuclei into one orthographic part ("cism" = /sɪzəm/, "burgh" =
    # /bɜrəʊ/). No split reaches the count without inventing junk parts,
    # so the text stands and the rows stay counted as inconsistent.
    assert texts["criticism"] == "crit·i·cism"
    assert texts["Edinburgh"] == "Ed·in·burgh"
    # Count-side CMU quirk, not a text defect: FYI's count (6) is the
    # expanded phrase "for your information".
    assert texts["FYI"] == "FY·I"
    assert texts["NASA"] == "NA·SA"
    assert texts["rhythm"] is None
    assert stats["filled"] == 1
    assert stats["repaired"] == 5
    assert stats["still_missing"] == 1
    assert stats["inconsistent_remaining"] == 3
    conn.close()


def test_finalize_db_backfills_syllable_text(tmp_path):
    conn = sqlite3.connect(tmp_path / "syll_test.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, syllable_count) VALUES (?, ?, ?, 'noun', ?, ?)",
        [
            (1, "melancholy", "melancholy", None, 4),
            (2, "ephemeral", "ephemeral", None, 4),
            (3, "heart", "heart", None, 1),
            (4, "rhythm", "rhythm", None, 2),
            (5, "fiber", "fiber", "fi·ber", 2),
            (6, "dictionary", "dictionary", "dic·tion·a·ry", 4),
        ],
    )
    for wid in (1, 2, 3, 4, 5, 6):
        conn.execute(
            "INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, ?)",
            (wid, f"def {wid}"),
        )
    for wid in (1, 2, 3, 4, 5):
        conn.execute(
            """INSERT INTO phonetics
               (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail,
                vowel_skeleton, tail_vowels, consonant_tail, onset)
               VALUES (?, 0, 'X', 'X', 'X', 'X', 'X', 'X', 'X')""",
            (wid,),
        )
    builder.finalize_db(conn)

    texts = {row[0]: row[1] for row in conn.execute("SELECT lemma, syllable_text FROM words")}
    assert texts["melancholy"] == "mel·an·chol·y"
    assert texts["ephemeral"] == "eph·em·er·al"
    assert texts["heart"] == "heart"
    # No vowel letters to split on: stays NULL so the app's lemma fallback
    # (not a wrong split) applies.
    assert texts["rhythm"] is None
    assert texts["fiber"] == "fi·ber"
    assert texts["dictionary"] == "dic·tion·a·ry"
    cov = builder.syllable_coverage(conn)
    assert cov["total_words"] == 6
    assert cov["with_phonetics"] == 5
    assert cov["with_text_and_phonetics"] == 4
    assert cov["pct_of_phonetic"] == pytest.approx(80.0)
    assert cov["inconsistent_part_counts"] == 0
    conn.close()


def test_apply_mobile_slim_retains_top_ranked_cmu_and_extras(tmp_path):
    conn = sqlite3.connect(tmp_path / "slim_test.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (?, ?, ?, 'noun', ?)",
        [
            (1, "common", "common", 10),
            (2, "phonetic", "phonetic", 500000),
            (3, "extra", "extra", 600000),
            (4, "dropped", "dropped", 900000),
        ],
    )
    for wid, lemma in [(1, "common"), (2, "phonetic"), (3, "extra"), (4, "dropped")]:
        conn.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, ?)", (wid, f"def {lemma}"))
    conn.execute(
        """INSERT INTO phonetics
           (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset)
           VALUES (2, 0, 'F AH0 N EH1 T IH0 K', 'EH T IH K', 'EH T IH K', 'AH EH IH', 'EH IH', 'K', 'F')"""
    )
    conn.execute("INSERT INTO ontology_edges VALUES (1, 4, 'SYN', 'wikt')")
    conn.execute("INSERT INTO doublet_pairs VALUES (1, 4, 'shared')")
    conn.execute("INSERT INTO morphemes (id, form, kind) VALUES (1, 'drop-', 'root')")
    conn.execute("INSERT INTO word_morphemes VALUES (4, 1, 0)")
    conn.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (10, 'en', 'Modern English', 'dropped', NULL, 4)")
    conn.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (11, 'ine-pro', 'Proto-Indo-European', '*dhrebh-', 'drop', NULL)")
    conn.execute("INSERT INTO etymology_edges VALUES (10, 11, 'inh')")
    conn.commit()

    builder.apply_mobile_slim(conn, top_ranked=1, extra_words=("extra",))
    builder.finalize_db(conn)

    kept = {row[0] for row in conn.execute("SELECT lemma FROM words")}
    assert kept == {"common", "phonetic", "extra"}
    assert conn.execute("SELECT COUNT(*) FROM ontology_edges").fetchone()[0] == 0
    assert conn.execute("SELECT COUNT(*) FROM doublet_pairs").fetchone()[0] == 0
    assert conn.execute("SELECT COUNT(*) FROM word_morphemes").fetchone()[0] == 0
    assert conn.execute("SELECT word_id FROM etymology_nodes WHERE id = 10").fetchone()[0] is None
    assert conn.execute("SELECT COUNT(*) FROM pie_roots WHERE root_lemma = '*dhrebh-'").fetchone()[0] == 1
    assert conn.execute("SELECT value FROM db_meta WHERE key = 'word_count'").fetchone()[0] == "3"
    conn.close()


def test_apply_mobile_slim_always_keeps_explore_seeds(tmp_path):
    # Regression: the 2026-12-02 rebuild dropped "petrichor" from the slim DB
    # (freq_rank 64000, no CMU phonetics row) even though the v0.1.0 slim
    # kept it — the rank cut is boundary-sensitive. The explore seeds the app
    # surfaces must survive the slim regardless of rank or phonetics.
    conn = sqlite3.connect(tmp_path / "slim_seeds.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank, syllable_text) VALUES (?, ?, ?, 'noun', ?, ?)",
        [
            (1, "common", "common", 10, None),
            (2, "petrichor", "petrichor", 64000, "pe·tri·chor"),
            (3, "dropped", "dropped", 900000, None),
        ],
    )
    conn.commit()

    builder.apply_mobile_slim(conn, top_ranked=1)

    kept = {row[0] for row in conn.execute("SELECT lemma FROM words")}
    assert kept == {"common", "petrichor"}
    assert conn.execute(
        "SELECT syllable_text FROM words WHERE lemma = 'petrichor'"
    ).fetchone()[0] == "pe·tri·chor"
    conn.close()


def test_lora_generator_uses_runtime_tool_shapes(tmp_path):
    seed_db = build(pipeline.HERE / "schema.sql", tmp_path / "seed.db")
    out = tmp_path / "shapes.jsonl"
    subprocess.run(
        [sys.executable, str(pipeline.HERE / "generate_lora_dataset.py"),
         "--db", str(seed_db), "--out", str(out), "--samples", "20", "--seed", "42"],
        check=True,
    )
    rows = [json.loads(line) for line in out.read_text(encoding="utf-8").splitlines() if line.strip()]
    assert len(rows) == 20
    etym_contents = []
    rhyme_contents = []
    final_replies = []
    tool_names = set()
    for row in rows:
        for msg in row["messages"]:
            for call in msg.get("tool_calls") or []:
                tool_names.add(call["function"]["name"])
            if msg.get("role") == "tool":
                if msg.get("name") == "trace_etymology":
                    etym_contents.append(msg["content"])
                elif msg.get("name") == "find_rhymes":
                    rhyme_contents.append(msg["content"])
        final_replies.append(row["messages"][-1]["content"])
    # Pattern A: the runtime string, not {"word","summary"} JSON.
    assert etym_contents, "expected trace_etymology examples"
    for content in etym_contents:
        assert not content.strip().startswith("{"), content
        assert "summary:" in content, content
    # Rhyme tool contents are plain comma lists (possibly empty), not JSON.
    assert rhyme_contents, "expected find_rhymes examples"
    for content in rhyme_contents:
        assert not content.strip().startswith("{"), content
    # Refusal-avoidance: the assistant calls the tool and reports the
    # result honestly instead of claiming it cannot look up rhymes.
    assert any("I couldn't find rhymes for" in reply for reply in final_replies)
    assert not any("don't have the ability" in reply for reply in final_replies)
    # New tools are used and known to the validator.
    assert tool_names <= {"lookup_word", "find_rhymes", "get_ontology", "trace_etymology",
                          "get_etymology", "find_root_cousins", "reverse_search",
                          "pin_to_mindmap", "speak_word", "open_word"}


def test_lora_generator_defaults_and_deterministic_seed(tmp_path):
    seed_db = build(pipeline.HERE / "schema.sql", tmp_path / "seed.db")
    out1 = tmp_path / "run1.jsonl"
    out2 = tmp_path / "run2.jsonl"
    gen_script = pipeline.HERE / "generate_lora_dataset.py"
    val_script = pipeline.HERE / "validate_lora_dataset.py"

    # Confirm default --samples matches validator default --expect (20000).
    gen_src = gen_script.read_text(encoding="utf-8")
    val_src = val_script.read_text(encoding="utf-8")
    assert "default=20000" in gen_src and "default=20000" in val_src

    for out in (out1, out2):
        subprocess.run(
            [sys.executable, str(gen_script), "--db", str(seed_db), "--out", str(out), "--samples", "20", "--seed", "42"],
            check=True,
        )
    assert out1.read_bytes() == out2.read_bytes()
    subprocess.run([sys.executable, str(val_script), str(out1), "--expect", "20"], check=True)


def test_reverse_search_dedupes_mixed_case_and_multi_pos(tmp_path):
    conn = sqlite3.connect(tmp_path / "dedupe_fts.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (?, ?, ?, ?, ?)",
        [
            (1, "Holly", "holly", "name", 35000),
            (2, "holly", "holly", "noun", 41200),
            (3, "holly", "holly", "verb", 41200),
        ],
    )
    conn.executemany(
        "INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, ?)",
        [
            (1, "Prickly evergreen shrub with red berries."),
            (2, "Prickly evergreen shrub with red berries."),
            (3, "To decorate with prickly evergreen shrub."),
        ],
    )
    builder.finalize_db(conn)

    hits = queries.reverse_search(conn, "prickly evergreen shrub", limit=10)
    assert hits == [(2, "holly")]
    conn.close()


# SW-L3: the wordfreq-missing acceptance gate.
def test_finalize_db_rejects_all_sentinel_ranks(tmp_path):
    conn = sqlite3.connect(tmp_path / "sentinel.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (?, ?, ?, 'noun', ?)",
        [(1, "alpha", "alpha", 999999), (2, "beta", "beta", 999999)],
    )
    for wid in (1, 2):
        conn.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, 'def')", (wid,))
    with pytest.raises(ValueError, match="999999"):
        builder.finalize_db(conn)
    conn.close()


def test_finalize_db_rejects_empty_lexicon(tmp_path):
    conn = sqlite3.connect(tmp_path / "empty.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    with pytest.raises(ValueError, match="word_count is 0"):
        builder.finalize_db(conn)
    conn.close()


def _wordfreq_missing_argv(tmp_path, extra=()):
    return [
        "build_lexicon.py",
        "--kaikki", str(tmp_path / "missing.jsonl.gz"),
        "--cmudict", str(tmp_path / "missing.dict"),
        "--schema", str(pipeline.HERE / "schema.sql"),
        "--out", str(tmp_path / "out.db"),
        *extra,
    ]


def test_build_lexicon_fails_without_wordfreq(tmp_path, monkeypatch, capsys):
    # Simulate a wordfreq-less environment regardless of what is installed.
    monkeypatch.setitem(sys.modules, "wordfreq", None)
    monkeypatch.setattr(sys, "argv", _wordfreq_missing_argv(tmp_path))
    with pytest.raises(SystemExit) as error:
        builder.main()
    assert error.value.code == 1
    err = capsys.readouterr().err
    assert "wordfreq" in err and "--allow-no-wordfreq" in err


def test_build_lexicon_allow_no_wordfreq_passes_import_check(tmp_path, monkeypatch, capsys):
    # The hatch only defers the failure: ingest still runs, so a missing
    # corpus file — not the wordfreq check — is what fails, and finalize_db
    # would still refuse the all-sentinel database (test above).
    monkeypatch.setitem(sys.modules, "wordfreq", None)
    monkeypatch.setattr(sys, "argv", _wordfreq_missing_argv(tmp_path, ["--allow-no-wordfreq"]))
    with pytest.raises(FileNotFoundError):
        builder.main()
    assert "--allow-no-wordfreq" in capsys.readouterr().err


# SW-l1: atomic .gz writes.
def test_gzip_db_writes_atomically(tmp_path, monkeypatch):
    db = tmp_path / "lexicon.db"
    db.write_bytes(b"fake db bytes")
    gz = tmp_path / "lexicon.db.gz"
    gz.write_bytes(b"previous good release")
    monkeypatch.setattr(pipeline, "DB", db)
    monkeypatch.setattr(pipeline, "GZ", gz)
    pipeline.gzip_db()
    assert gzip.decompress(gz.read_bytes()) == b"fake db bytes"
    assert not tmp_path.joinpath("lexicon.db.gz.tmp").exists()


def test_slim_from_full_writes_gz_atomically(tmp_path, monkeypatch):
    import slim_from_full

    seed = build(pipeline.HERE / "schema.sql", tmp_path / "full.db")
    out = tmp_path / "slim.db"
    monkeypatch.setattr(sys, "argv", ["slim_from_full.py", "--full", str(seed), "--out", str(out)])
    slim_from_full.main()
    gz = Path(str(out) + ".gz")
    assert gz.exists()
    assert not Path(str(gz) + ".tmp").exists()
    assert gzip.decompress(gz.read_bytes()) == out.read_bytes()


# KG-P3: the finalize_db integrity gate.
def _heart_jsonl(tmp_path):
    kaikki = tmp_path / "sample.jsonl"
    entry = {
        "lang_code": "en",
        "word": "heart",
        "pos": "noun",
        "senses": [{"glosses": ["A muscular organ that pumps blood."]}],
        "etymology_templates": [
            {"name": "inh", "args": {"1": "en", "2": "ine-pro", "3": "ḱḗr", "4": "heart"}},
        ],
    }
    kaikki.write_text(json.dumps(entry) + "\n", encoding="utf-8")
    return kaikki


def test_finalize_db_passes_integrity_and_foreign_key_checks(tmp_path):
    conn = sqlite3.connect(tmp_path / "gate_ok.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    builder.ingest_kaikki(conn, _heart_jsonl(tmp_path), lambda _: 100)
    builder.finalize_db(conn)
    assert conn.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
    assert conn.execute("PRAGMA foreign_key_check").fetchall() == []
    conn.close()


def test_ingest_kaikki_duplicate_entries_do_not_duplicate_senses(tmp_path):
    # OE-D5: Kaikki repeats (lemma, pos) entries; the used word row is
    # INSERT OR IGNORE first-wins, but senses were re-inserted under the
    # same sense_order on every repeat (shipped slim carried 18,293 excess
    # sense rows). Duplicates must ingest exactly once.
    entry = {
        "lang_code": "en",
        "word": "heart",
        "pos": "noun",
        "senses": [{"glosses": ["A muscular organ that pumps blood."]}],
    }
    kaikki = tmp_path / "dup.jsonl"
    kaikki.write_text(json.dumps(entry) + "\n" + json.dumps(entry) + "\n", encoding="utf-8")
    conn = sqlite3.connect(tmp_path / "dup.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    lemma_to_ids, _stats = builder.ingest_kaikki(conn, kaikki, lambda _: 100)
    assert conn.execute("SELECT COUNT(*) FROM words").fetchone()[0] == 1
    assert conn.execute("SELECT COUNT(*) FROM senses").fetchone()[0] == 1
    assert lemma_to_ids == {"heart": [1]}
    conn.close()


def test_ingest_cmudict_duplicate_ids_do_not_duplicate_phonetics(tmp_path):
    # OE-D5: a duplicated id in lemma_to_ids fan-out-inserted identical
    # phonetics rows (14,017 excess in the shipped assets). The UNIQUE
    # (word_id, pron_variant) + INSERT OR IGNORE must keep exactly one.
    cmu = tmp_path / "cmudict.dict"
    cmu.write_text("HELLO  HH AH0 L OW1\n", encoding="utf-8")
    conn = _b02_conn(tmp_path, "dup_phon.db")
    conn.execute(
        "INSERT INTO words (id, lemma, lemma_lower, pos) VALUES (1, 'hello', 'hello', 'noun')"
    )
    conn.commit()
    builder.ingest_cmudict(conn, cmu, {"hello": [1, 1]})
    assert conn.execute("SELECT COUNT(*) FROM phonetics").fetchone()[0] == 1
    conn.close()


def test_finalize_db_writes_embedding_lock_and_size(tmp_path):
    # KG-m5: the no-embeddings lock; KG-M8: the artifact size at finalize.
    db_path = tmp_path / "meta.db"
    conn = sqlite3.connect(db_path)
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    builder.ingest_kaikki(conn, _heart_jsonl(tmp_path), lambda _: 100)
    builder.finalize_db(conn)
    meta = dict(conn.execute("SELECT key, value FROM db_meta").fetchall())
    assert meta["embedding_model"] == "none"
    assert meta["embedding_dims"] == "0"
    conn.close()
    assert meta["db_size_bytes"] == str(db_path.stat().st_size)
    assert int(meta["db_size_bytes"]) > 0


def test_ingest_kaikki_normalizes_lemma_to_nfc_and_dead_letters_drops(tmp_path):
    # KG-M7: an NFD lemma ingests as NFC (one row, findable in NFC form);
    # defect drops land in the dead-letter file with their cause; the
    # by-design language filter is counted, not dead-lettered.
    kaikki = tmp_path / "mixed.jsonl"
    nfd_cafe = "café"
    entries = [
        {"lang_code": "en", "word": nfd_cafe, "pos": "noun",
         "senses": [{"glosses": ["A coffee shop."]}]},
        {"lang_code": "en", "word": "x" * 46, "pos": "noun",
         "senses": [{"glosses": ["Too long to store."]}]},
        {"lang_code": "en", "word": "senseless", "pos": "noun", "senses": []},
        {"lang_code": "fr", "word": "coeur", "pos": "noun",
         "senses": [{"glosses": ["Heart."]}]},
    ]
    kaikki.write_text(
        "".join(json.dumps(e, ensure_ascii=False) + "\n" for e in entries),
        encoding="utf-8",
    )
    conn = sqlite3.connect(tmp_path / "nfc.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    dead_letter_path = tmp_path / "drops.jsonl"
    dead_letter = builder.DeadLetter(dead_letter_path)
    _lemma_to_ids, stats = builder.ingest_kaikki(conn, kaikki, lambda _: 100, dead_letter=dead_letter)
    dead_letter.close()
    assert stats["words"] == 1
    assert stats["dropped_lemma_too_long"] == 1
    assert stats["dropped_no_usable_senses"] == 1
    assert stats["dropped_non_english"] == 1
    assert [row[0] for row in conn.execute("SELECT lemma FROM words")] == ["café"]
    assert conn.execute(
        "SELECT lemma_lower FROM words WHERE lemma = 'café'"
    ).fetchone()[0] == "café"
    records = [json.loads(line) for line in dead_letter_path.read_text(encoding="utf-8").splitlines()]
    assert [(r["cause"], r["lineno"]) for r in records] == [
        ("lemma_empty_or_too_long", 2),
        ("no_usable_senses", 3),
    ]
    assert dead_letter.counts == {"lemma_empty_or_too_long": 1, "no_usable_senses": 1}
    conn.close()


def test_finalize_db_rejects_dangling_foreign_key(tmp_path):
    conn = sqlite3.connect(tmp_path / "gate_fk.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    builder.ingest_kaikki(conn, _heart_jsonl(tmp_path), lambda _: 100)
    conn.execute("PRAGMA foreign_keys = OFF")
    conn.execute("INSERT INTO ontology_edges VALUES (99999, 99998, 'SYN', 'test')")
    conn.commit()
    conn.execute("PRAGMA foreign_keys = ON")
    with pytest.raises(ValueError, match="foreign_key_check"):
        builder.finalize_db(conn)
    conn.close()


def test_finalize_db_rejects_corrupt_page(tmp_path):
    db_path = tmp_path / "gate_corrupt.db"
    conn = sqlite3.connect(db_path)
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    builder.ingest_kaikki(conn, _heart_jsonl(tmp_path), lambda _: 100)
    builder.finalize_db(conn)
    conn.close()
    # Corrupt the page-1 b-tree header (offset 100): flip the page type
    # (leaf 0x0D <-> interior 0x05). Any loud failure counts — the gate
    # must fail here, before gzip/push, never downstream.
    raw = bytearray(db_path.read_bytes())
    raw[100] = 0x0D if raw[100] != 0x0D else 0x05
    db_path.write_bytes(bytes(raw))
    conn = sqlite3.connect(db_path)
    with pytest.raises((ValueError, sqlite3.DatabaseError)):
        builder.finalize_db(conn)
    conn.close()


# KG-P2: the two covering indexes exist and the planner uses them.
def test_finalize_db_creates_covering_edge_indexes(tmp_path):
    conn = sqlite3.connect(tmp_path / "idx.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (?, ?, ?, 'noun', ?)",
        [(i, f"w{i}", f"w{i}", i) for i in range(1, 501)],
    )
    conn.executemany(
        "INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, 'def')",
        [(i,) for i in range(1, 501)],
    )
    conn.executemany(
        "INSERT INTO ontology_edges VALUES (?, ?, 'SYN', 'wikt')",
        [(s, d) for s in range(1, 501) for d in range(1, 5) if s != d],
    )
    conn.executemany(
        "INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (?, 'en', 'Era', ?, NULL, ?)",
        [(i, f"n{i}", i) for i in range(1, 501)],
    )
    conn.executemany(
        "INSERT INTO etymology_edges VALUES (?, ?, 'der')",
        [(s, d) for s in range(1, 501) for d in range(5, 9) if s != d],
    )
    builder.finalize_db(conn)
    names = {row[0] for row in conn.execute("SELECT name FROM sqlite_master WHERE type = 'index'")}
    assert "idx_onto_rev" in names
    assert "idx_etym_parent_cov" in names

    def plan(sql, params=()):
        return "\n".join(row[3] for row in conn.execute(f"EXPLAIN QUERY PLAN {sql}", params))

    # Parent-led CTE join (findRootCousins / traceEtymology recursive step).
    assert "USING COVERING INDEX idx_etym_parent_cov" in plan(
        "SELECT e.child_id FROM etymology_edges e WHERE e.parent_id = ?", (6,)
    )
    # Reverse edge lookup (1-hop reverse expansion, slim dst delete).
    assert "USING COVERING INDEX idx_onto_rev" in plan(
        "SELECT src_word_id FROM ontology_edges WHERE dst_word_id = ?", (2,)
    )
    # A dst-led lookup is served by the reverse index. (The slim delete's
    # IN-subquery form still plans a SCAN at fixture scale — SQLite prices
    # one scan over driving index probes from a 100-row subquery — so the
    # DELETE shape is not pinned here; the index existing and serving
    # dst-led lookups is what this gate asserts.)
    assert "USING COVERING INDEX idx_onto_rev" in plan(
        "DELETE FROM ontology_edges WHERE dst_word_id IN (401, 402, 403)"
    )
    conn.close()


# PF-m12: finalize_db() runs PRAGMA optimize after ANALYZE, so the built
# DB carries query-planner stats the app's planner can use.
def test_finalize_db_populates_query_planner_stats(tmp_path):
    conn = sqlite3.connect(tmp_path / "stats.db")
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (?, ?, ?, 'noun', ?)",
        [(i, f"w{i}", f"w{i}", i) for i in range(1, 101)],
    )
    conn.executemany(
        "INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, 'def')",
        [(i,) for i in range(1, 101)],
    )
    builder.finalize_db(conn)
    # ANALYZE + PRAGMA optimize leave planner stats behind; a build that
    # skipped them would ship an empty sqlite_stat1 and force the planner
    # to guess at index-vs-scan costs.
    assert conn.execute("SELECT COUNT(*) FROM sqlite_stat1").fetchone()[0] > 0
    assert conn.execute(
        "SELECT COUNT(*) FROM sqlite_stat1 WHERE tbl = 'words'"
    ).fetchone()[0] >= 1
    conn.close()


# DP-P1: atomic build output — a failed build leaves the previous DB alone.
def test_build_main_leaves_previous_db_untouched_on_mid_build_failure(tmp_path, monkeypatch):
    out = tmp_path / "lexicon.db"
    build(pipeline.HERE / "schema.sql", out)
    before = out.read_bytes()
    cmu = tmp_path / "cmudict.dict"
    cmu.write_text("", encoding="utf-8")

    def fail_mid_build(*args, **kwargs):
        raise RuntimeError("simulated mid-build kill")

    monkeypatch.setattr(builder, "ingest_oewn", fail_mid_build)
    # The venv has no wordfreq; stand one in so ingest assigns real ranks
    # instead of the sentinel finalize_db would refuse.
    monkeypatch.setitem(
        sys.modules, "wordfreq",
        SimpleNamespace(zipf_frequency=lambda word, lang: 5.0),
    )
    monkeypatch.setattr(sys, "argv", [
        "build_lexicon.py",
        "--kaikki", str(_heart_jsonl(tmp_path)),
        "--cmudict", str(cmu),
        "--schema", str(pipeline.HERE / "schema.sql"),
        "--out", str(out),
        "--allow-no-wordfreq",
    ])
    with pytest.raises(RuntimeError, match="simulated mid-build kill"):
        builder.main()
    assert out.read_bytes() == before
    assert not (tmp_path / "lexicon.db.tmp").exists()


def test_build_main_promotes_tmp_only_after_finalize(tmp_path, monkeypatch):
    out = tmp_path / "lexicon.db"
    cmu = tmp_path / "cmudict.dict"
    cmu.write_text("", encoding="utf-8")
    monkeypatch.setitem(
        sys.modules, "wordfreq",
        SimpleNamespace(zipf_frequency=lambda word, lang: 5.0),
    )
    monkeypatch.setattr(sys, "argv", [
        "build_lexicon.py",
        "--kaikki", str(_heart_jsonl(tmp_path)),
        "--cmudict", str(cmu),
        "--schema", str(pipeline.HERE / "schema.sql"),
        "--out", str(out),
        "--skip-oewn",
        "--allow-no-wordfreq",
    ])
    builder.main()
    assert out.exists()
    assert not (tmp_path / "lexicon.db.tmp").exists()
    conn = sqlite3.connect(out)
    assert conn.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
    assert conn.execute("SELECT COUNT(*) FROM words").fetchone()[0] == 1
    conn.close()


# DP-P1: verify-before-gzip in fetch_and_build_full.main().
def test_fetch_and_build_full_verifies_before_gzipping(monkeypatch):
    calls = []
    monkeypatch.setattr(pipeline, "report", lambda: calls.append("report"))
    monkeypatch.setattr(pipeline, "gzip_db", lambda: calls.append("gzip"))
    monkeypatch.setattr(pipeline, "run_checked", lambda *a, **k: SimpleNamespace(returncode=0))
    monkeypatch.setattr(sys, "argv", ["fetch_and_build_full.py", "--skip-download", "--skip-oewn"])
    pipeline.main()
    assert calls == ["report", "gzip"]


def test_fetch_and_build_full_failed_verification_writes_no_gz(monkeypatch):
    def failing_report():
        raise SystemExit(1)

    gzip_called = []
    monkeypatch.setattr(pipeline, "report", failing_report)
    monkeypatch.setattr(pipeline, "gzip_db", lambda: gzip_called.append(True))
    monkeypatch.setattr(pipeline, "run_checked", lambda *a, **k: SimpleNamespace(returncode=0))
    monkeypatch.setattr(sys, "argv", ["fetch_and_build_full.py", "--skip-download", "--skip-oewn"])
    with pytest.raises(SystemExit):
        pipeline.main()
    assert gzip_called == []


# DP-P1: atomic slim derivation — a failed finalize leaves the previous slim alone.
def test_slim_from_full_leaves_previous_slim_untouched_on_failure(tmp_path, monkeypatch):
    import slim_from_full

    seed = build(pipeline.HERE / "schema.sql", tmp_path / "full.db")
    out = tmp_path / "slim.db"
    out.write_bytes(b"previous good slim")

    def failing_finalize(conn):
        raise RuntimeError("simulated finalize failure")

    monkeypatch.setattr(slim_from_full, "finalize_db", failing_finalize)
    monkeypatch.setattr(sys, "argv", ["slim_from_full.py", "--full", str(seed), "--out", str(out)])
    with pytest.raises(RuntimeError, match="simulated finalize failure"):
        slim_from_full.main()
    assert out.read_bytes() == b"previous good slim"
    assert not (tmp_path / "slim.db.tmp").exists()



# ---------------------------------------------------------------- C2-B02
# ETL build hardening (build_lexicon.py): m28, PF-M16, PF-m13, OE-M4,
# DP-m1, DP-m2, DP-m3, DP-m4, OE-m1, OE-m2, LC-M5. DP-M3 is DP-D1-gated
# and OE-m7 lives in LexiconRepository.kt (B03) — neither is built here.

import hashlib
import re


def _b02_conn(tmp_path, name="b02.db"):
    conn = sqlite3.connect(tmp_path / name)
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.commit()
    return conn


def test_b02_no_fstring_sql_in_build_lexicon():
    # m28: the last f-string SQL site (the slim prune DELETE) is gone;
    # the prune statements are literals in SLIM_PRUNE_DELETES.
    src = (Path(builder.__file__).parent / "build_lexicon.py").read_text(encoding="utf-8")
    for line in src.splitlines():
        assert not re.search(r'f["\'](DELETE|INSERT|SELECT|UPDATE)\b', line), line
    assert len(builder.SLIM_PRUNE_DELETES) == 4
    assert all(s.startswith("DELETE FROM ") for s in builder.SLIM_PRUNE_DELETES)
    assert "word_morphemes" in builder.SLIM_PRUNE_DELETES[2]


def _b02_edges_jsonl(tmp_path):
    kaikki = tmp_path / "edges.jsonl"
    entries = [
        {
            "lang_code": "en", "word": "heart", "pos": "noun",
            "senses": [{"glosses": ["A muscular organ that pumps blood."]}],
            "synonyms": [{"word": "core"}],
        },
        {
            "lang_code": "en", "word": "core", "pos": "noun",
            "senses": [{"glosses": ["The central part."]}],
        },
        {
            "lang_code": "en", "word": "cordial", "pos": "adjective",
            "senses": [{"glosses": ["Friendly and warm."]}],
            "etymology_templates": [
                {"name": "doublet", "args": {"1": "en", "2": "heart"}},
            ],
        },
    ]
    kaikki.write_text("\n".join(json.dumps(e) for e in entries) + "\n", encoding="utf-8")
    return kaikki


def test_b02_ingest_kaikki_batches_senses_and_resolves_deferred_edges(tmp_path):
    # PF-M16 (senses via executemany) + DP-m4 (deferred edges staged in
    # TEMP tables, resolved with one INSERT ... SELECT each).
    conn = _b02_conn(tmp_path)
    lemma_to_ids, stats = builder.ingest_kaikki(conn, _b02_edges_jsonl(tmp_path), lambda _: 100)
    assert conn.execute("SELECT COUNT(*) FROM senses").fetchone()[0] == 3
    edges = conn.execute(
        "SELECT src_word_id, dst_word_id, rel_type, source FROM ontology_edges"
    ).fetchall()
    heart, core = lemma_to_ids["heart"][0], lemma_to_ids["core"][0]
    assert (heart, core, "SYN", "wikt") in edges
    assert stats["wikt_edges"] == 1
    pairs = conn.execute("SELECT word_id_a, word_id_b FROM doublet_pairs").fetchall()
    cordial = lemma_to_ids["cordial"][0]
    assert (min(cordial, heart), max(cordial, heart)) in pairs
    assert stats["doublets"] == 1
    # The temp staging tables are dropped before return.
    assert conn.execute(
        "SELECT COUNT(*) FROM sqlite_temp_master WHERE name LIKE '_deferred%'"
    ).fetchone()[0] == 0
    conn.close()


def test_b02_ingest_cmudict_counts_unmatched_and_vowelless(tmp_path):
    # OE-m1: unmatched and vowelless CMU lines are counted, not silent.
    cmu = tmp_path / "cmudict.dict"
    cmu.write_text(
        "HELLO  HH AH0 L OW1\n"
        "UNKNOWNWORD  AH0 N OW1 N\n"
        "BRB  B R B\n",
        encoding="utf-8",
    )
    conn = _b02_conn(tmp_path)
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos) VALUES (?, ?, ?, 'noun')",
        [(1, "hello", "hello"), (2, "brb", "brb")],
    )
    conn.commit()
    stats = builder.ingest_cmudict(conn, cmu, {"hello": [1], "brb": [2]})
    assert stats["inserted"] == 1
    assert stats["dropped_unmatched"] == 1
    assert stats["dropped_vowelless"] == 1
    conn.close()


def test_b02_ingest_cmudict_skips_syllable_update_when_variants_disagree(tmp_path):
    # OE-m2: variant 0 alone no longer sets syllable_count/stress when a
    # later variant disagrees; agreeing variants still update.
    cmu = tmp_path / "cmudict.dict"
    cmu.write_text(
        "AB  AE1 B\n"
        "AB(2)  AE1 B IY0\n"
        "DATA  D EY1 T AH0\n"
        "DATA(2)  D EY1 T AH0\n",
        encoding="utf-8",
    )
    conn = _b02_conn(tmp_path)
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos) VALUES (?, ?, ?, 'noun')",
        [(1, "ab", "ab"), (2, "data", "data")],
    )
    conn.commit()
    stats = builder.ingest_cmudict(conn, cmu, {"ab": [1], "data": [2]})
    assert stats["syllable_disputed"] == 1
    assert stats["disputed_lemmas"] == ["ab"]
    row_ab = conn.execute(
        "SELECT syllable_count, stress_pattern FROM words WHERE id = 1"
    ).fetchone()
    assert row_ab == (None, None)
    row_data = conn.execute(
        "SELECT syllable_count, stress_pattern FROM words WHERE id = 2"
    ).fetchone()
    assert row_data == (2, "10")
    conn.close()


def _b02_rhythm_conn(tmp_path, name="b02-rhythm.db"):
    conn = _b02_conn(tmp_path, name)
    conn.execute(
        "INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, syllable_count, freq_rank) "
        "VALUES (1, 'rhythm', 'rhythm', 'noun', NULL, 2, 100)"
    )
    conn.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (1, 0, 'def')")
    conn.execute(
        "INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary, "
        "rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset) "
        "VALUES (1, 0, 'R IH1 DH AH0 M', 'IH DH AH M', 'IH DH AH M', 'IH AH', 'IH AH', 'M', 'R')"
    )
    conn.commit()
    return conn


def test_b02_finalize_db_syllable_coverage_gate(tmp_path):
    # DP-m3: the printed >=85% target is now a gate (0% coverage here:
    # "rhythm" keeps no syllable_text through the backfill).
    conn = _b02_rhythm_conn(tmp_path, "b02-gate-raise.db")
    with pytest.raises(ValueError, match="syllable_text covers 0.0%"):
        builder.finalize_db(conn, 85.0)
    conn.close()
    # The gate is off by default (None) and by an explicit 0 threshold.
    conn = _b02_rhythm_conn(tmp_path, "b02-gate-pass.db")
    builder.finalize_db(conn, 0.0)
    assert conn.execute("SELECT value FROM db_meta WHERE key = 'word_count'").fetchone()[0] == "1"
    conn.close()


def test_b02_finalize_db_writes_db_meta_last_with_schema_constant(tmp_path):
    # DP-m1/DP-m2: db_meta carries the single SCHEMA_VERSION constant.
    conn = _b02_conn(tmp_path)
    conn.execute(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'alpha', 'alpha', 'noun', 100)"
    )
    conn.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (1, 0, 'def')")
    conn.commit()
    builder.finalize_db(conn)
    meta = dict(conn.execute("SELECT key, value FROM db_meta"))
    assert builder.SCHEMA_VERSION == "2"
    assert meta["schema_version"] == "2"
    assert meta["word_count"] == "1"
    assert meta["built_at"]
    conn.close()


def test_b02_finalize_db_fills_syllable_count_for_phonetics_less_words(tmp_path):
    # OE-m4 (syllable half): a word with derived syllable_text but no CMU
    # row gets its syllable_count from the text's part count.
    conn = _b02_conn(tmp_path)
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, syllable_text, syllable_count, freq_rank) "
        "VALUES (?, ?, ?, 'noun', ?, ?, 100)",
        [
            (1, "melancholy", "melancholy", "mel·an·chol·y", None),
            (2, "rhythm", "rhythm", None, None),
        ],
    )
    conn.executemany(
        "INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, 'def')",
        [(1,), (2,)],
    )
    conn.commit()
    builder.finalize_db(conn)
    assert conn.execute(
        "SELECT syllable_count FROM words WHERE id = 1"
    ).fetchone()[0] == 4
    assert conn.execute(
        "SELECT syllable_count FROM words WHERE id = 2"
    ).fetchone()[0] is None
    conn.close()


def test_b02_verify_input_manifest(tmp_path):
    # LC-M5: a pinned hash must match the file on disk.
    target = tmp_path / "cmudict.dict"
    target.write_bytes(b"CMU test bytes\n")
    sha = hashlib.sha256(b"CMU test bytes\n").hexdigest()
    manifest = tmp_path / "manifest.json"
    manifest.write_text(json.dumps({"cmudict": {"sha256": sha}}), encoding="utf-8")
    assert builder.verify_input_manifest(manifest, {"cmudict": target}) == {"cmudict": sha}
    manifest.write_text(json.dumps({"cmudict": {"sha256": "0" * 64}}), encoding="utf-8")
    with pytest.raises(ValueError, match="manifest mismatch"):
        builder.verify_input_manifest(manifest, {"cmudict": target})
    # An unpinned input verifies vacuously and is recorded unpinned.
    manifest.write_text(json.dumps({}), encoding="utf-8")
    assert builder.verify_input_manifest(manifest, {"cmudict": target}) == {}


def test_b02_record_input_provenance(tmp_path):
    # OE-M4/LC-M5: the legacy build's inputs land in db_meta.
    kaikki = tmp_path / "kaikki-sample.jsonl"
    kaikki.write_bytes(b"kaikki bytes")
    cmu = tmp_path / "cmudict.dict"
    cmu.write_bytes(b"cmu bytes")
    conn = _b02_conn(tmp_path)
    builder.record_input_provenance(
        conn,
        [("kaikki", kaikki), ("cmudict", cmu)],
        pinned={"kaikki": hashlib.sha256(b"kaikki bytes").hexdigest()},
        extra={"oewn": "oewn:2024"},
    )
    meta = dict(conn.execute("SELECT key, value FROM db_meta"))
    assert json.loads(meta["etl_sources"]) == ["kaikki", "cmudict", "oewn"]
    kaikki_rec = json.loads(meta["etl_source:kaikki"])
    assert kaikki_rec["file"] == "kaikki-sample.jsonl"
    assert kaikki_rec["bytes"] == len(b"kaikki bytes")
    assert kaikki_rec["sha256"] == hashlib.sha256(b"kaikki bytes").hexdigest()
    assert json.loads(meta["etl_source:cmudict"])["bytes"] == len(b"cmu bytes")
    assert "sha256" not in json.loads(meta["etl_source:cmudict"])
    assert json.loads(meta["etl_source:oewn"]) == {"version": "oewn:2024"}
    conn.close()


def test_b02_record_input_provenance_writes_license_rows(tmp_path):
    # LC-M4 / LC-P4: per-source license terms reach the artifact as
    # `etl_license:<name>` db_meta rows (plain strings).
    kaikki = tmp_path / "kaikki-sample.jsonl"
    kaikki.write_bytes(b"kaikki bytes")
    cmu = tmp_path / "cmudict.dict"
    cmu.write_bytes(b"cmu bytes")
    conn = _b02_conn(tmp_path)
    builder.record_input_provenance(
        conn,
        [("kaikki", kaikki), ("cmudict", cmu)],
        pinned={},
        extra={"oewn": "oewn:2024"},
    )
    meta = dict(conn.execute("SELECT key, value FROM db_meta"))
    assert meta["etl_license:kaikki"] == "CC BY-SA 4.0 + GFDL 1.3"
    assert meta["etl_license:cmudict"] == "BSD-2-Clause"
    assert meta["etl_license:oewn"] == "CC-BY 4.0"
    conn.close()


def test_b02_record_source_licenses_warns_on_unknown_name(tmp_path, capsys):
    # An unmapped source name gets no row and a loud warning — never a
    # silent omission, never a failed build (staged names are
    # operator-supplied).
    conn = _b02_conn(tmp_path)
    builder.record_source_licenses(conn, ["kaikki", "mystery-corpus"])
    meta = dict(conn.execute("SELECT key, value FROM db_meta"))
    assert meta["etl_license:kaikki"] == "CC BY-SA 4.0 + GFDL 1.3"
    assert "etl_license:mystery-corpus" not in meta
    assert "mystery-corpus" in capsys.readouterr().out
    conn.close()


def test_b02_build_main_records_provenance(tmp_path, monkeypatch):
    # OE-M4 end to end: builder.main() records the legacy inputs.
    out = tmp_path / "lexicon.db"
    cmu = tmp_path / "cmudict.dict"
    cmu.write_text("", encoding="utf-8")
    monkeypatch.setitem(
        sys.modules, "wordfreq",
        SimpleNamespace(zipf_frequency=lambda word, lang: 5.0),
    )
    monkeypatch.setattr(sys, "argv", [
        "build_lexicon.py",
        "--kaikki", str(_heart_jsonl(tmp_path)),
        "--cmudict", str(cmu),
        "--schema", str(pipeline.HERE / "schema.sql"),
        "--out", str(out),
        "--skip-oewn",
        "--allow-no-wordfreq",
        "--min-syllable-coverage", "0",
    ])
    builder.main()
    conn = sqlite3.connect(out)
    meta = dict(conn.execute("SELECT key, value FROM db_meta"))
    assert json.loads(meta["etl_sources"]) == ["kaikki", "cmudict"]
    assert json.loads(meta["etl_source:kaikki"])["file"] == "sample.jsonl"
    assert meta["schema_version"] == "2"
    conn.close()


# ---------------------------------------------------------------- C2-B04
# Schema shape (schema.sql notes, SQ-m2 index drop, KG-M6 manifest).
# SQ-m8/SQ-m9 skipped-gated (SQ-P7/D1); m23 recorded as decided (Spec 8,
# no retrofit); KG-M3 decision-grade; PF-m16 D3-gated; TQ-m11 mis-scoped
# (needs the TQ-P5 golden harness); KG-M4 blocked + evidence-truncated;
# TQ-m4 already closed on live main (spike PASS, PR #86 + #108).


def test_b04_build_main_writes_sha256_manifest(tmp_path, monkeypatch):
    # KG-M6 / KG-P7: the built artifact gets a <out>.sha256 manifest in
    # sha256sum format, verifiable with `sha256sum -c`.
    out = tmp_path / "lexicon.db"
    cmu = tmp_path / "cmudict.dict"
    cmu.write_text("", encoding="utf-8")
    monkeypatch.setitem(
        sys.modules, "wordfreq",
        SimpleNamespace(zipf_frequency=lambda word, lang: 5.0),
    )
    monkeypatch.setattr(sys, "argv", [
        "build_lexicon.py",
        "--kaikki", str(_heart_jsonl(tmp_path)),
        "--cmudict", str(cmu),
        "--schema", str(pipeline.HERE / "schema.sql"),
        "--out", str(out),
        "--skip-oewn",
        "--allow-no-wordfreq",
        "--min-syllable-coverage", "0",
    ])
    builder.main()
    manifest = tmp_path / "lexicon.db.sha256"
    assert manifest.exists()
    digest = hashlib.sha256(out.read_bytes()).hexdigest()
    assert manifest.read_text(encoding="utf-8") == f"{digest}  lexicon.db\n"
    # A failed build writes no manifest: the .tmp is unlinked, the
    # previous artifact (and its manifest) stay untouched — covered by
    # test_build_main_leaves_previous_db_untouched_on_mid_build_failure.
    assert not (tmp_path / "lexicon.db.tmp").exists()


def test_b04_finalize_db_leaves_user_version_zero(tmp_path):
    # KG-M6 (user_version half — decided, not set): PRAGMA user_version is
    # intentionally unused and stays 0 in shipped assets; db_meta is the
    # version source (LexiconRepository.kt). Pin it so a future "fix"
    # does not start setting it.
    conn = _b02_conn(tmp_path, "b04-user-version.db")
    conn.execute(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank) VALUES (1, 'alpha', 'alpha', 'noun', 100)"
    )
    conn.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (1, 0, 'def')")
    conn.commit()
    builder.finalize_db(conn)
    assert conn.execute("PRAGMA user_version").fetchone()[0] == 0
    assert conn.execute(
        "SELECT value FROM db_meta WHERE key = 'schema_version'"
    ).fetchone()[0] == builder.SCHEMA_VERSION
    conn.close()


def test_b04_lexicon_indexes_drop_redundant_etym_child():
    # SQ-m2: no idx_etym_child — the etymology_edges PK autoindex covers
    # child_id lookups (verified by EXPLAIN QUERY PLAN). The inventory
    # count is pinned by test_shipped_index_inventory_is_fourteen.
    assert len(builder.LEXICON_INDEXES) == 14
    assert not any("idx_etym_child" in ddl for ddl in builder.LEXICON_INDEXES)


# ---------------------------------------------------------------- C2-B17
# SQ-m6 for slim_from_full: the derivation connection opens with
# isolation_level=None (autocommit) so every write rides an explicit
# transaction (apply_mobile_slim opens BEGIN IMMEDIATE up front;
# finalize_db commits its own phases). SQ-m7 for slim was already safe
# (.tmp + replace, DP-P1) — no change; the seed half is in test_seed_db.py.


def test_b17_slim_from_full_uses_explicit_transaction(tmp_path, monkeypatch):
    import slim_from_full

    seen: list[str] = []
    opened: dict[str, object] = {}
    real_connect = sqlite3.connect

    def traced(path, *args, **kwargs):
        conn = real_connect(path, *args, **kwargs)
        opened[str(path)] = conn.isolation_level
        conn.set_trace_callback(seen.append)
        return conn

    monkeypatch.setattr(sqlite3, "connect", traced)
    seed = build(pipeline.HERE / "schema.sql", tmp_path / "full.db")
    out = tmp_path / "slim.db"
    monkeypatch.setattr(sys, "argv", ["slim_from_full.py", "--full", str(seed), "--out", str(out)])
    slim_from_full.main()
    assert opened[str(tmp_path / "slim.db.tmp")] is None
    assert "BEGIN IMMEDIATE" in seen


# ---------------------------------------------------------------- C2-B21
# DP-M4 (manifest pass-through), DP-m5 (slim equivalence), DP-m9
# (sqlite_version probe), OE-m8 (fetcher User-Agent).


def test_b21_download_sends_product_user_agent(tmp_path, monkeypatch):
    # OE-m8: the fetcher used to send bare urlopen() requests with no
    # User-Agent (default "Python-urllib/3.x"). The header must name the
    # product, matching HttpClients.USER_AGENT on the Android side.
    monkeypatch.setattr(pipeline, "RAW", tmp_path)
    seen: dict[str, str] = {}
    payload = gzip.compress(b"valid corpus\n" * 100)

    def fake_urlopen(request, *args, **kwargs):
        seen["user-agent"] = request.get_header("User-agent")
        return response(payload)

    monkeypatch.setattr(pipeline.urllib.request, "urlopen", fake_urlopen)
    pipeline.download("corpus.gz", "https://example.invalid/corpus.gz")
    assert seen["user-agent"] == pipeline.FETCH_USER_AGENT == "Sovereign-LexiForge-ETL/0.2.0-alpha"


def test_b21_report_prints_sqlite_versions(tmp_path, monkeypatch, capsys):
    # DP-m9: the report names the SQLite actually executing the probe
    # queries — runtime library version and the python module's linked
    # version. They agree in CPython; a mismatch would mean the probe
    # ran against a different SQLite than the module reports.
    prepare_report(tmp_path, monkeypatch, 0)
    pipeline.report()
    out = capsys.readouterr().out
    assert f"sqlite: runtime {sqlite3.sqlite_version} (python sqlite3 {sqlite3.sqlite_version})" in out
    conn = sqlite3.connect(tmp_path / "probe.db")
    runtime, module = pipeline.sqlite_versions(conn)
    assert runtime == module == sqlite3.sqlite_version
    assert runtime
    conn.close()


def test_b21_fetch_passes_input_manifest_to_build(tmp_path, monkeypatch):
    # DP-M4: --input-manifest must reach the build_lexicon.py command
    # (which verifies it before ingesting, B02) — previously the
    # fetcher never passed one through, so a fetched build ingested
    # whatever the mirrors served, pinned by nothing.
    monkeypatch.setattr(pipeline, "RAW", tmp_path)
    manifest = tmp_path / "inputs.json"
    manifest.write_text("{}", encoding="utf-8")
    commands: list[list[str]] = []
    monkeypatch.setattr(pipeline, "download", lambda name, url: tmp_path / name)
    monkeypatch.setattr(pipeline, "run_checked", lambda cmd, *a, **kw: commands.append(list(cmd)))
    monkeypatch.setattr(pipeline, "report", lambda: None)
    monkeypatch.setattr(pipeline, "gzip_db", lambda: None)
    monkeypatch.setattr(sys, "argv", [
        "fetch_and_build_full.py", "--input-manifest", str(manifest),
    ])
    pipeline.main()
    build_cmds = [cmd for cmd in commands if any("build_lexicon.py" in part for part in cmd)]
    assert len(build_cmds) == 1
    assert "--input-manifest" in build_cmds[0]
    assert build_cmds[0][build_cmds[0].index("--input-manifest") + 1] == str(manifest)
    # And without the flag the build command carries no manifest arg.
    commands.clear()
    monkeypatch.setattr(sys, "argv", ["fetch_and_build_full.py"])
    pipeline.main()
    build_cmds = [cmd for cmd in commands if any("build_lexicon.py" in part for part in cmd)]
    assert len(build_cmds) == 1
    assert "--input-manifest" not in build_cmds[0]


def test_b21_mobile_slim_build_stamps_profile(tmp_path, monkeypatch):
    # DP-m5 (fix pin): the staged --mobile-slim build must stamp
    # db_meta profile='mobile-slim', the same row slim_from_full.py
    # writes — otherwise the two slim paths ship DBs that differ in
    # db_meta.
    cmu = tmp_path / "cmu.dict"
    cmu.write_text("", encoding="utf-8")
    out = tmp_path / "lexicon.db"
    monkeypatch.setitem(
        sys.modules, "wordfreq",
        SimpleNamespace(zipf_frequency=lambda word, lang: 5.0),
    )
    monkeypatch.setattr(sys, "argv", [
        "build_lexicon.py",
        "--kaikki", str(_heart_jsonl(tmp_path)),
        "--cmudict", str(cmu),
        "--schema", str(pipeline.HERE / "schema.sql"),
        "--out", str(out),
        "--skip-oewn",
        "--allow-no-wordfreq",
        "--min-syllable-coverage", "0",
        "--mobile-slim",
    ])
    builder.main()
    conn = sqlite3.connect(out)
    assert conn.execute("SELECT value FROM db_meta WHERE key = 'profile'").fetchone()[0] == "mobile-slim"
    conn.close()


def _b21_slim_fixture_conn(tmp_path, name):
    # Four words: one top-ranked, one kept by phonetics, one kept as an
    # explicit extra, one dropped — with edges/morphemes/etymology rows
    # touching the dropped word so pruning is observable. Every word
    # with a phonetics row carries syllable_text, so the staged path's
    # 85% syllable-coverage gate passes (2/2 = 100%).
    conn = sqlite3.connect(tmp_path / name)
    conn.executescript((pipeline.HERE / "schema.sql").read_text(encoding="utf-8"))
    conn.executemany(
        "INSERT INTO words (id, lemma, lemma_lower, pos, freq_rank, syllable_text) VALUES (?, ?, ?, 'noun', ?, ?)",
        [
            (1, "common", "common", 10, "com·mon"),
            (2, "phonetic", "phonetic", 500000, "pho·net·ic"),
            (3, "extra", "extra", 600000, "ex·tra"),
            (4, "dropped", "dropped", 900000, "dropped"),
        ],
    )
    for wid, lemma in [(1, "common"), (2, "phonetic"), (3, "extra"), (4, "dropped")]:
        conn.execute("INSERT INTO senses (word_id, sense_order, definition) VALUES (?, 0, ?)", (wid, f"def {lemma}"))
    for wid, arpabet in [
        (1, "K AA1 M AH0 N"),
        (2, "F AH0 N EH1 T IH0 K"),
    ]:
        conn.execute(
            """INSERT INTO phonetics
               (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset)
               VALUES (?, 0, ?, 'EH T IH K', 'EH T IH K', 'AH EH IH', 'EH IH', 'K', 'F')""",
            (wid, arpabet),
        )
    conn.execute("INSERT INTO ontology_edges VALUES (1, 4, 'SYN', 'wikt')")
    conn.execute("INSERT INTO doublet_pairs VALUES (1, 4, 'shared')")
    conn.execute("INSERT INTO morphemes (id, form, kind) VALUES (1, 'drop-', 'root')")
    conn.execute("INSERT INTO word_morphemes VALUES (4, 1, 0)")
    conn.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (10, 'en', 'Modern English', 'dropped', NULL, 4)")
    conn.execute("INSERT INTO etymology_nodes (id, lang_code, era_label, lemma, gloss, word_id) VALUES (11, 'ine-pro', 'Proto-Indo-European', '*dhrebh-', 'drop', NULL)")
    conn.execute("INSERT INTO etymology_edges VALUES (10, 11, 'inh')")
    conn.commit()
    return conn


def _b21_slim_snapshot(conn):
    snap = {
        "words": sorted(row[0] for row in conn.execute("SELECT lemma FROM words")),
        "etym_node_10_word": conn.execute("SELECT word_id FROM etymology_nodes WHERE id = 10").fetchone()[0],
        # built_at (timestamp) and db_size_bytes (page layout) are
        # run-dependent, not content — excluded; everything else in
        # db_meta must match exactly.
        "db_meta": dict(conn.execute(
            "SELECT key, value FROM db_meta WHERE key NOT IN ('built_at', 'db_size_bytes')"
        )),
    }
    for table in ("senses", "phonetics", "ontology_edges", "doublet_pairs",
                  "word_morphemes", "etymology_nodes", "etymology_edges", "pie_roots"):
        snap[table] = conn.execute(f"SELECT COUNT(*) FROM {table}").fetchone()[0]
    return snap


def test_b21_slim_paths_produce_identical_artifacts(tmp_path):
    # DP-m5 (equivalence): the staged --mobile-slim build and the
    # slim_from_full.py derivation run the same filter over the same
    # full DB — the shipped artifacts must be identical. The staged
    # sequence mirrors run_staged_build (apply_mobile_slim with the
    # default top_ranked, finalize_db with the staged 85.0 coverage
    # gate, then the profile stamp); the derivation sequence mirrors
    # slim_from_full.main (copy is incidental — the source is preserved
    # — then apply_mobile_slim, finalize_db with the gate unset, then
    # the profile stamp).
    conn_a = _b21_slim_fixture_conn(tmp_path, "a.db")
    builder.apply_mobile_slim(conn_a, top_ranked=1, extra_words=("extra",))
    builder.finalize_db(conn_a, 85.0)
    conn_a.execute("INSERT OR REPLACE INTO db_meta VALUES ('profile', 'mobile-slim')")
    conn_a.commit()
    snap_a = _b21_slim_snapshot(conn_a)
    conn_a.close()

    conn_b = _b21_slim_fixture_conn(tmp_path, "b.db")
    builder.apply_mobile_slim(conn_b, top_ranked=1, extra_words=("extra",))
    builder.finalize_db(conn_b)
    conn_b.execute("INSERT OR REPLACE INTO db_meta VALUES ('profile', 'mobile-slim')")
    conn_b.commit()
    snap_b = _b21_slim_snapshot(conn_b)
    conn_b.close()

    assert snap_a["words"] == ["common", "extra", "phonetic"]
    assert snap_a == snap_b
    assert snap_a["db_meta"]["profile"] == "mobile-slim"
    assert snap_a["db_meta"]["word_count"] == "3"
    assert snap_a["ontology_edges"] == 0
    assert snap_a["doublet_pairs"] == 0
    assert snap_a["word_morphemes"] == 0
    assert snap_a["etym_node_10_word"] is None
    assert snap_a["pie_roots"] == 1
