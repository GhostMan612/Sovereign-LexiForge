#!/usr/bin/env python3
"""OE-P5: rhyme golden-fixture CI gate.

Pins the two-key rhyme semantics that `LexiconRepository.findRhymes` relies
on, so a change to `parse_arpabet`'s tail derivation fails CI instead of
silently re-ranking rhymes on the next lexicon rebuild.

The fixture is self-contained (no network, no shipped DB): it builds a small
in-memory SQLite database from `parse_arpabet` output and runs the
`findRhymes`-equivalent SQL (seed lookup + tier CASE + GROUP BY
lemma_lower) verbatim against it.

Pinned cases (OE-T1 P5):
- LIGHT / NIGHT: perfect tier (shared `rhyme_key_primary`).
- MELANCHOLY primary-vs-tail split: FOLLY shares only the tail key
  (tier 2), BARLEY shares only `tail_vowels` (tier 3, slant).
- HOUR variant behaviour, pinned to variant-0 until OE-P3 lands:
  variant 0 `AW1 ER0` (2 syllables) is the seed; variant 1 `AW1 R`
  (1 syllable) must not change the seed keys.
- The 7 vowelless CMUdict rejects: `parse_arpabet` returns None.
- Duplicate `phonetics` rows for one lemma collapse to one rhyme row
  (the GROUP BY that masks OE-M1's duplicates at query time).

Do NOT touch the rhyme derivation (verified 0 mismatches on the full
129,958-row recompute); this file only guards it.
"""
import sqlite3

import pytest

from build_lexicon import parse_arpabet

# (lemma, freq_rank, [ (pron_variant, arpabet phones) ])
FIXTURE_WORDS = [
    ("light", 1000, [(0, "L AY1 T")]),
    ("night", 1100, [(0, "N AY1 T")]),
    ("melancholy", 5000, [(0, "M EH1 L AH0 N K AA2 L IY0")]),
    ("folly", 6000, [(0, "F AA1 L IY0")]),
    ("barley", 7000, [(0, "B AA1 R L IY0")]),
    ("hour", 2000, [(0, "AW1 ER0"), (1, "AW1 R")]),
    ("vigilant", 3000, [(0, "V IH1 JH AH0 L AH0 N T")]),
]

# Vowelless interjections CMUdict lists but `parse_arpabet` must reject:
# with no vowel there is no syllable count, no stress pattern, and no
# rhyme key to store. The rejection is correct behaviour; this pins it so
# a future CMUdict refresh that silently drops real words is noticed.
# (lemma, phones)
VOWELLESS_REJECTS = [
    ("fs", "F S"),
    ("hm", "HH M"),
    ("hmm", "HH M"),
    ("hmmm", "HH M"),
    ("mm", "M"),
    ("sh", "SH"),
    ("shh", "SH"),
]

# Verbatim from LexiconRepository.findRhymes (seed lookup).
SEED_SQL = """
SELECT p.rhyme_key_primary, p.rhyme_key_tail, p.tail_vowels
  FROM phonetics p JOIN words w ON w.id = p.word_id
 WHERE w.lemma_lower = ?
 ORDER BY CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END ASC,
          w.freq_rank ASC, p.pron_variant ASC
 LIMIT 1
"""

# Verbatim from LexiconRepository.findRhymes (tier query, no syllable filter).
TIER_SQL = """
SELECT id, lemma, syllable_count, stress_pattern, tier,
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
              w.stress_pattern AS stress_pattern,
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
"""

TIER_NAMES = {1: "PERFECT", 2: "TAIL", 3: "SLANT"}


@pytest.fixture
def db():
    conn = sqlite3.connect(":memory:")
    conn.execute(
        "CREATE TABLE words (id INTEGER PRIMARY KEY, lemma TEXT NOT NULL,"
        " lemma_lower TEXT NOT NULL, syllable_count INTEGER,"
        " stress_pattern TEXT, freq_rank INTEGER NOT NULL)"
    )
    conn.execute(
        "CREATE TABLE phonetics (word_id INTEGER NOT NULL, pron_variant INTEGER NOT NULL,"
        " arpabet TEXT NOT NULL, rhyme_key_primary TEXT NOT NULL,"
        " rhyme_key_tail TEXT NOT NULL, vowel_skeleton TEXT NOT NULL,"
        " tail_vowels TEXT NOT NULL, consonant_tail TEXT NOT NULL,"
        " onset TEXT NOT NULL)"
    )
    for word_id, (lemma, freq_rank, variants) in enumerate(FIXTURE_WORDS, start=1):
        parsed_v0 = parse_arpabet(variants[0][1].split())
        assert parsed_v0 is not None
        conn.execute(
            "INSERT INTO words VALUES (?, ?, ?, ?, ?, ?)",
            (word_id, lemma, lemma.lower(), parsed_v0["syllable_count"],
             parsed_v0["stress_pattern"], freq_rank),
        )
        for variant, phones in variants:
            parsed = parse_arpabet(phones.split())
            assert parsed is not None, f"{lemma} variant {variant} must parse"
            conn.execute(
                "INSERT INTO phonetics VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (word_id, variant, parsed["arpabet"], parsed["rhyme_key_primary"],
                 parsed["rhyme_key_tail"], parsed["vowel_skeleton"],
                 parsed["tail_vowels"], parsed["consonant_tail"], parsed["onset"]),
            )
    conn.commit()
    yield conn
    conn.close()


def find_rhymes(conn, lemma):
    """findRhymes-equivalent: seed lookup, then the tier query."""
    row = conn.execute(SEED_SQL, (lemma.lower(),)).fetchone()
    assert row is not None, f"no seed row for {lemma}"
    pri, tail, vow = row
    rows = conn.execute(
        TIER_SQL, (pri, tail, pri, tail, vow, lemma.lower())
    ).fetchall()
    return {r[1]: TIER_NAMES[r[4]] for r in rows}


def test_melancholy_key_derivation_pinned():
    """Fails if parse_arpabet's tail derivation changes."""
    parsed = parse_arpabet("M EH1 L AH0 N K AA2 L IY0".split())
    assert parsed["syllable_count"] == 4
    assert parsed["stress_pattern"] == "1020"
    # Primary key starts at the primary-stressed vowel (EH1); the tail key
    # starts at the LAST stressed vowel (AA2) — the split this gate guards.
    assert parsed["rhyme_key_primary"] == "EH L AH N K AA L IY"
    assert parsed["rhyme_key_tail"] == "AA L IY"
    assert parsed["vowel_skeleton"] == "EH AH AA IY"
    assert parsed["tail_vowels"] == "AA IY"
    assert parsed["onset"] == "M"
    assert parsed["consonant_tail"] == ""


def test_light_night_perfect_tier(db):
    assert find_rhymes(db, "light") == {"night": "PERFECT"}
    assert find_rhymes(db, "night") == {"light": "PERFECT"}


def test_melancholy_primary_tail_split(db):
    rhymes = find_rhymes(db, "melancholy")
    # FOLLY's primary key ("AA L IY") equals MELANCHOLY's tail key.
    assert rhymes["folly"] == "TAIL"
    # BARLEY shares only the last two vowels ("AA IY") — slant, not a tail.
    assert rhymes["barley"] == "SLANT"
    assert "light" not in rhymes and "night" not in rhymes


def test_hour_variant_zero_is_the_seed(db):
    v0 = parse_arpabet("AW1 ER0".split())
    v1 = parse_arpabet("AW1 R".split())
    assert v0["syllable_count"] == 2
    assert v1["syllable_count"] == 1
    # The seed query orders by pron_variant ASC LIMIT 1: variant 0 wins.
    # Until OE-P3 lands, the stored syllable_count (2) and the seed keys
    # are the variant-0 ones even though variant 1 is 1 syllable.
    seed = db.execute(SEED_SQL, ("hour",)).fetchone()
    assert seed[0] == v0["rhyme_key_primary"]
    assert seed[1] == v0["rhyme_key_tail"]
    assert seed[0] != v1["rhyme_key_primary"]


def test_no_shared_keys_returns_empty(db):
    assert find_rhymes(db, "vigilant") == {}


@pytest.mark.parametrize(("word", "phones"), VOWELLESS_REJECTS)
def test_vowelless_words_are_rejected(word, phones):
    assert parse_arpabet(phones.split()) is None


def test_duplicate_phonetics_rows_collapse_to_one_rhyme(db):
    """GROUP BY lemma_lower masks OE-M1 duplicates at query time.

    NIGHT gets a second phonetics row with identical keys (the duplicate
    shape OE-P1 will dedupe at ingest); the tier query must still return
    exactly one NIGHT row for LIGHT.
    """
    night_id = db.execute(
        "SELECT id FROM words WHERE lemma_lower = 'night'"
    ).fetchone()[0]
    parsed = parse_arpabet("N AY1 T".split())
    db.execute(
        "INSERT INTO phonetics VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
        (night_id, 1, parsed["arpabet"], parsed["rhyme_key_primary"],
         parsed["rhyme_key_tail"], parsed["vowel_skeleton"],
         parsed["tail_vowels"], parsed["consonant_tail"], parsed["onset"]),
    )
    db.commit()
    assert db.execute(
        "SELECT COUNT(*) FROM phonetics WHERE word_id = ?", (night_id,)
    ).fetchone()[0] == 2
    assert find_rhymes(db, "light") == {"night": "PERFECT"}
