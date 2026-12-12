#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""
Sovereign LexiForge Offline ETL Compiler
Compiles Kaikki (English Wiktionary JSONL), CMUdict, and Open English WordNet
into a single read-only SQLite database (lexicon.db) with deep etymology layers.

Usage:
    python build_lexicon.py \
        --kaikki raw/kaikki.org-dictionary-English.jsonl.gz \
        --cmudict raw/cmudict.dict \
        --schema schema.sql \
        --out lexicon.db

Staged pipeline (Q1, QuickDic/DictionaryPC design adaptation):
    python build_lexicon.py staged \
        --schema schema.sql --out lexicon.db \
        --dump raw/enwiktionary-pages-articles.xml.bz2 \
        --split-out-dir work/split --split-langs en,de \
        --stoplist en:stoplists/en.txt \
        --input0 work/split/en.data --input0Name enwiktionary \
        --input0Format wiktionary_split \
        --input1 raw/kaikki-English.jsonl.gz --input1Name kaikki \
        --input1Format kaikki_jsonl

    The staged pipeline is an original Python implementation of the *design*
    of rdoeffinger/DictionaryPC (WiktionarySplitter / DictionaryBuilder /
    IndexBuilder / generate_dictionaries.sh, Apache-2.0, pinned HEAD
    6f07b6deaa67c78a6c73d7083c3f7473f956fe58) — dump -> split by language
    section -> per-pair builder with pluggable input formats -> golden-file
    regression tests — adapted to LexiForge's SQLite/FTS5 ETL. No Java code
    was lifted: the languages differ, and every line here is new Python
    written against LexiForge's existing ingest/finalize stages. See
    REA pass 2 §3.2 Q1 for the pattern record.
"""
import argparse
import bz2
import gzip
import json
import lzma
import os
import re
import sqlite3
import sys
import time
import unicodedata
import xml.etree.ElementTree as ET
from collections import Counter
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

VOWELS = {"AA", "AE", "AH", "AO", "AW", "AY", "EH", "ER", "EY", "IH", "IY", "OW", "OY", "UH", "UW"}
ETYM_TEMPLATES = {"inh", "inherited", "bor", "borrowed", "der", "derived", "cog", "cognate", "calque"}
MORPHEME_TEMPLATES = {"affix", "af", "prefix", "pre", "suffix", "suf", "confix", "compound", "com"}
REL_MAP = {"synonyms": "SYN", "antonyms": "ANT", "hypernyms": "HYPER", "hyponyms": "HYPO", "derived": "DERIVED"}

# SW-L3: the freq_rank value main() assigns when wordfreq is unavailable
# (--allow-no-wordfreq). A genuine wordfreq build never produces it:
# zipf_frequency() returns 0.0 for unknown words, i.e. rank 80000 at most
# (verified against the shipped lexicon.db: 933,629 words, max rank 80000,
# zero rows at this value) — and the schema default is 80000 too, so no row
# can acquire it by omission either. Any row carrying it means the build ran
# degraded, so check_rank_distribution() refuses to finalize such a DB.
SENTINEL_FREQ_RANK = 999999

# DP-m2: the lexicon schema version, written to db_meta by finalize_db()
# and read by LexiconRepository.EXPECTED_SCHEMA_VERSION ("2"). One literal
# in this file; a bump must move the Kotlin constant and the Kotlin test
# fixtures in the same change — there is no shared codegen between the
# ETL and the app, so the pairing is by this comment, not by construction.
SCHEMA_VERSION = "2"

# PF-M16 / DP-m4: executemany flush size for the batched ingest stages
# (senses, phonetics, deferred edges). One constant so a flush-size tune
# moves every stage together.
STAGE_FLUSH_SIZE = 10_000


def _begin_immediate(conn: sqlite3.Connection) -> None:
    """m28: start one explicit write transaction for an ETL stage.

    sqlite3's default isolation opens an implicit transaction before the
    first DML statement, so a stage's atomicity used to depend on that
    invisible behaviour. Each stage function that ends with conn.commit()
    now opens its own transaction up front (BEGIN IMMEDIATE, so the write
    lock is taken before any row is read). When the caller already holds
    a transaction the call is a no-op — the stage then commits as part
    of the caller's transaction. finalize_db() is excluded on purpose:
    its phases are separated by commits (backfill, VACUUM) and are
    documented there instead. ingest_oewn() is excluded too: its
    test_build_profile counting wrapper pins zero execute() calls on its
    cursor, and its single commit at the end is already one transaction.
    """
    if not getattr(conn, "in_transaction", False):
        conn.cursor().execute("BEGIN IMMEDIATE")


def _nfc(value: str) -> str:
    """Normalize to NFC (KG-M7).

    Kaikki/Wiktionary inputs mix NFC and NFD spellings of the same lemma
    (e.g. "café" as e + combining acute vs precomposed é). Without this,
    the same word lands as two rows (UNIQUE(lemma_lower, pos) does not
    equate the forms) and a lookup in one form misses the other. Applied
    at the ingest choke points — word lemmas, etymology-node lemmas,
    morpheme forms — so lemma_lower and every lookup key derive from the
    normalized form. Glosses/definitions are NOT normalized: they are
    display text, and normalizing them would rewrite source wording.
    """
    return unicodedata.normalize("NFC", value)


class DeadLetter:
    """Build-side dead-letter file (KG-M7).

    Dropped ingest rows are counted in stats (SW-l3) but the rows
    themselves vanished — a corpus change that halves the lexicon showed
    up only as a smaller word_count. A DeadLetter preserves the dropped
    row (source file, 1-based line, cause, payload) as one JSON object
    per line in ``<out>.dead-letter.jsonl`` next to the built artifact,
    so drops can be inspected and replayed. Malformed JSON lines still
    raise (fail-closed) and are NOT dead-lettered: a corrupt input file
    must abort the build, not silently shed lines.

    None-safe: every ingest call site passes ``dead_letter=None`` by
    default, so unit tests that ingest without a file behave exactly as
    before (stats still count the drops).
    """

    def __init__(self, path: Path) -> None:
        self.path = path
        self.counts: dict[str, int] = {}
        self._fh = open(path, "w", encoding="utf-8")

    def record(self, *, source: str, lineno: int, cause: str, payload: str) -> None:
        self.counts[cause] = self.counts.get(cause, 0) + 1
        self._fh.write(
            json.dumps(
                {"source": source, "lineno": lineno, "cause": cause, "payload": payload},
                ensure_ascii=False,
            )
            + "\n"
        )

    def close(self) -> None:
        self._fh.close()


ERA_BY_LANG = {
    "en": "Modern English",
    "enm": "Middle English",
    "ang": "Old English",
    "fro": "Old French",
    "frm": "Middle French",
    "xno": "Anglo-Norman",
    "non": "Old Norse",
    "la": "Latin",
    "LL.": "Late Latin",
    "ML.": "Medieval Latin",
    "grc": "Ancient Greek",
    "gem-pro": "Proto-Germanic",
    "itc-pro": "Proto-Italic",
    "ine-pro": "Proto-Indo-European",
}


def parse_arpabet(phones: list[str]) -> dict | None:
    stripped = [re.sub(r"[012]$", "", p) for p in phones]
    vowel_indices = [i for i, p in enumerate(stripped) if p in VOWELS]
    if not vowel_indices:
        return None

    stress = "".join(
        re.findall(r"[012]", phones[i])[0] if phones[i][-1] in "012" else "0"
        for i in vowel_indices
    )
    primary_idx = next((i for i in reversed(vowel_indices) if phones[i].endswith("1")), vowel_indices[-1])
    tail_idx = next((i for i in reversed(vowel_indices) if phones[i][-1] in ("1", "2")), vowel_indices[-1])

    vowels_only = [stripped[i] for i in vowel_indices]
    onset = " ".join(stripped[: vowel_indices[0]])
    consonant_tail = " ".join(stripped[vowel_indices[-1] + 1 :])

    return {
        "arpabet": " ".join(phones),
        "syllable_count": len(vowel_indices),
        "stress_pattern": stress,
        "rhyme_key_primary": " ".join(stripped[primary_idx:]),
        "rhyme_key_tail": " ".join(stripped[tail_idx:]),
        "vowel_skeleton": " ".join(vowels_only),
        "tail_vowels": " ".join(vowels_only[-2:]),
        "consonant_tail": consonant_tail,
        "onset": onset,
    }


def get_or_create_etym_node(
    cur: sqlite3.Cursor,
    cache: dict,
    lang: str,
    lemma: str,
    gloss: str | None = None,
    word_id: int | None = None,
) -> int:
    lemma = _nfc(lemma)
    key = (lang, lemma)
    if key in cache:
        return cache[key]
    era = ERA_BY_LANG.get(lang, lang.upper())
    cur.execute(
        "INSERT OR IGNORE INTO etymology_nodes (lang_code, era_label, lemma, gloss, word_id) VALUES (?, ?, ?, ?, ?)",
        (lang, era, lemma, gloss, word_id),
    )
    cur.execute("SELECT id FROM etymology_nodes WHERE lang_code = ? AND lemma = ?", (lang, lemma))
    node_id = cur.fetchone()[0]
    cache[key] = node_id
    return node_id


def get_or_create_morpheme(
    cur: sqlite3.Cursor,
    cache: dict,
    form: str,
    kind: str,
    origin_lang: str | None = None,
    meaning: str | None = None,
) -> int:
    form = _nfc(form)
    key = (form, kind)
    if key in cache:
        return cache[key]
    cur.execute(
        "INSERT OR IGNORE INTO morphemes (form, kind, origin_lang, meaning) VALUES (?, ?, ?, ?)",
        (form, kind, origin_lang, meaning),
    )
    cur.execute("SELECT id FROM morphemes WHERE form = ? AND kind = ?", (form, kind))
    mid = cur.fetchone()[0]
    cache[key] = mid
    return mid


SYLLABLE_SEP = "·"

# Dotted initialisms: "U.S.A.", "A.M." — each letter carries its dot.
_INITIALISM_DOTTED_RE = re.compile(r"([A-Z]\.)+[A-Z]\.?")

# The shipped slim lexicon had syllable_text NULL for 175,678 of 175,679 words
# (only "fiber" had it), which made Sound It Out silently no-op. The old code
# read only the top-level Kaikki "hyphenation" key, which exists for almost no
# entry. Verified against the raw 2026-12-02 dump: the real key is
# "hyphenations"[].parts (cordial -> ["cor", "dial"], petrichor ->
# ["pe", "tri", "chor"], vigilant -> ["vi", "gi", "lant"]); "melancholy",
# "ephemeral", "nostalgia", "free" and "heart" have hyphenations: null and
# need the pyphen / orthographic tiers. No entry inspected carried a
# "hyphenation" key inside sounds[]; that tier is kept for older dumps.


def _normalize_hyphenation_parts(value) -> list[str]:
    """Split one Kaikki hyphenation value into clean syllable parts.

    Accepts a list of parts (["mel", "an", "chol", "y"] or ["fi·ber"]) or a
    joined string ("mel·an·chol·y"). Splits on · - . and drops empties.
    """
    if value is None:
        return []
    items = value if isinstance(value, list) else [value]
    parts: list[str] = []
    for item in items:
        if not isinstance(item, str):
            continue
        for piece in re.split(r"[·\-.]", item):
            piece = piece.strip()
            if piece:
                parts.append(piece)
    return parts


def _same_letters(left: str, right: str) -> bool:
    """Compare two spellings ignoring hyphens and apostrophes (incl. curly)."""
    strip = re.compile(r"[-'’]")
    return strip.sub("", left).lower() == strip.sub("", right).lower()


def extract_syllable_text(entry: dict, lemma: str) -> str | None:
    """Tiers 1-2 of the syllable waterfall: Kaikki hyphenation data only.

    Tier 1: entry["hyphenations"] -> first item's "parts".
    Tier 2: entry["sounds"] hyphenation, then legacy top-level "hyphenation".
    A candidate is accepted only if its parts rejoin to the lemma, guarding
    against variant spellings and wrong-entry data. Returns the dot-joined
    text or None when Kaikki carries no usable hyphenation for the lemma.
    """
    if not entry or not lemma:
        return None

    def accept(parts: list[str]) -> str | None:
        if not parts:
            return None
        if not _same_letters("".join(parts), lemma):
            return None
        return SYLLABLE_SEP.join(parts)

    for item in entry.get("hyphenations") or []:
        if isinstance(item, dict):
            accepted = accept(_normalize_hyphenation_parts(item.get("parts")))
            if accepted:
                return accepted
    for sound in entry.get("sounds") or []:
        if isinstance(sound, dict) and sound.get("hyphenation") is not None:
            accepted = accept(_normalize_hyphenation_parts(sound.get("hyphenation")))
            if accepted:
                return accepted
    return accept(_normalize_hyphenation_parts(entry.get("hyphenation")))


def _is_vowel_letter(ch: str, index: int) -> bool:
    """'y' counts as a vowel unless word-initial (youth, yellow)."""
    if ch in "aeiou":
        return True
    return ch == "y" and index > 0


# Two-letter spellings of a single phoneme: never split across a boundary.
# Exception: "ch" followed by "or"/"ol" is the Greek /k/ onset (petrichor,
# ichor, psychology), so it splits as ri·chor, not rich·or.
_SINGLE_PHONEME_PAIRS = {"th", "sh", "ch", "ph", "ng", "ck", "wh", "gh"}


def _cluster_parts(segment: str) -> list[str]:
    """Split one hyphen-free segment at vowel clusters.

    Each part gets one vowel nucleus. A single consonant between two nuclei
    closes the previous part (mel·an); with two or more consonants the first
    closes the previous part and the rest open the next (an·chol, pet·ri),
    except a single-phoneme digraph (th, sh, ch, ph, ng, ck), which is never
    split (moth·er, eph·em, teach·er).
    """
    n = len(segment)
    if n == 0:
        return []
    clusters: list[tuple[int, int]] = []
    i = 0
    while i < n:
        if _is_vowel_letter(segment[i].lower(), i):
            j = i
            while j + 1 < n and _is_vowel_letter(segment[j + 1].lower(), j + 1):
                j += 1
            clusters.append((i, j))
            i = j + 1
        else:
            i += 1
    if not clusters:
        return [segment]
    parts: list[str] = []
    start = 0
    for ci, (cs, ce) in enumerate(clusters):
        if ci == len(clusters) - 1:
            parts.append(segment[start:])
            continue
        ns = clusters[ci + 1][0]
        consonants = ns - ce - 1
        if consonants == 0:
            cut = ce + 1
        elif consonants == 1:
            cut = ce + 2
        elif consonants == 2:
            pair = segment[ce + 1 : ce + 3].lower()
            after = segment[ce + 3 : ce + 5].lower()
            if pair == "ch" and after in ("or", "ol"):
                cut = ce + 1  # Greek /k/ onset: pet·ri·chor, psy·chol·o·gy
            elif pair in _SINGLE_PHONEME_PAIRS:
                cut = ce + 3
            else:
                cut = ce + 2
        else:
            cut = ce + 2
        parts.append(segment[start:cut])
        start = cut
    return parts


def _split_multi_vowel_cluster(parts: list[str]) -> list[str] | None:
    """Split the first part holding a multi-vowel run at a vowel boundary.

    Turns "poet" into "po" + "et" and "ia" into "i" + "a", one extra part.
    Returns None when no part has a splittable run.
    """
    for idx, part in enumerate(parts):
        run_start = None
        for pos, ch in enumerate(part):
            if _is_vowel_letter(ch.lower(), pos):
                if run_start is None:
                    run_start = pos
                elif pos > run_start:
                    return parts[:idx] + [part[:pos], part[pos:]] + parts[idx + 1:]
            else:
                run_start = None
    return None


def split_syllables_orthographic(lemma: str, syllable_count: int | None) -> list[str]:
    """Deterministic vowel-cluster splitter aligned to syllable_count.

    Hyphenated compounds split per segment; apostrophes stay attached.
    When the part count disagrees with syllable_count, multi-vowel clusters
    are split (too few parts: poetry -> po·et·ry) or the shortest adjacent
    pair is merged (too many parts: style -> style, one -> one). Returns the
    best-effort parts even when exact alignment is impossible (rhythm).
    """
    if not lemma:
        return []
    segments = [seg for seg in lemma.split("-") if seg]
    parts: list[str] = []
    for segment in segments:
        parts.extend(_cluster_parts(segment))
    if syllable_count is None or len(parts) == syllable_count:
        return parts
    while len(parts) < syllable_count:
        split = _split_multi_vowel_cluster(parts)
        if split is None:
            break
        parts = split
    while len(parts) > syllable_count:
        pair = min(range(len(parts) - 1), key=lambda i: len(parts[i]) + len(parts[i + 1]))
        parts = parts[:pair] + [parts[pair] + parts[pair + 1]] + parts[pair + 2:]
    return parts


def _spell_initialism(lemma: str, syllable_count: int | None) -> str | None:
    """Tier 4: spell an initialism letter by letter.

    CMU pronounces initialisms one syllable per letter (USA -> Y UW EH S
    EY, 3 nuclei), but Kaikki hyphenation merges letters ("US·A", 2 parts),
    so the stored text undercounts. The guard is the count itself: only
    fire when the CMU count equals the letter count, which excludes
    word-acronyms pronounced as words (NASA, 2 != 4) and lemmas CMU
    transcribes as an expanded phrase (FYI, 6 != 3). Dotted forms keep
    their dots ("U.S.A." -> "U.·S.·A."). Returns None when the lemma is
    not an initialism of this shape.
    """
    if syllable_count is None or len(lemma) < 2:
        return None
    if lemma.isalpha() and lemma.isupper() and syllable_count == len(lemma):
        return SYLLABLE_SEP.join(lemma)
    if _INITIALISM_DOTTED_RE.fullmatch(lemma):
        letters = [ch for ch in lemma if ch.isalpha()]
        if syllable_count == len(letters):
            return SYLLABLE_SEP.join(f"{ch}." for ch in letters)
    return None


def _best_syllable_text(lemma: str, syllable_count: int | None, hyphenator, stats: dict | None = None) -> str | None:
    """Tier 4 initialism spelling first, then Tier 3: pyphen when its part
    count matches syllable_count, else the orthographic splitter aligned
    to syllable_count, else pyphen best effort.

    pyphen hyphenates at orthographic boundaries, not per syllable
    (melancholy -> melan·choly, 2 parts vs 4 syllables), so its output is
    only trusted when the count matches. Single-syllable words get the lemma
    itself; multi-syllable words neither method can split stay None so the
    app's lemma fallback (not a wrong split) applies.

    `stats`, when given, is a dict the caller owns: pyphen failures are
    counted in stats["pyphen_failures"] (SW-l4) instead of swallowed.
    """
    if not lemma:
        return None
    spelled = _spell_initialism(lemma, syllable_count)
    if spelled is not None:
        return spelled
    if syllable_count == 1:
        return lemma
    pyphen_parts: list[str] = []
    if hyphenator is not None:
        try:
            pyphen_parts = [p for p in hyphenator.inserted(lemma, SYLLABLE_SEP).split(SYLLABLE_SEP) if p]
        except Exception:
            # SW-l4: a broken pyphen used to degrade every word to the
            # orthographic splitter with no signal at all. Count the
            # failure (and record the lemma) so the build report shows it
            # instead of silently shipping degraded splits.
            if stats is not None:
                stats["pyphen_failures"] = stats.get("pyphen_failures", 0) + 1
                failed = stats.setdefault("pyphen_failed_lemmas", [])
                if len(failed) < 10:
                    failed.append(lemma)
            pyphen_parts = []
    if len(pyphen_parts) >= 2 and (syllable_count is None or len(pyphen_parts) == syllable_count):
        return SYLLABLE_SEP.join(pyphen_parts)
    split_parts = split_syllables_orthographic(lemma, syllable_count)
    if len(split_parts) >= 2:
        return SYLLABLE_SEP.join(split_parts)
    if len(pyphen_parts) >= 2:
        return SYLLABLE_SEP.join(pyphen_parts)
    if syllable_count is None:
        return lemma
    return None


def _merge_vowelless_parts(text: str, syllable_count: int | None, lemma: str) -> str | None:
    """Repair an over-split text by folding lone-consonant parts into a neighbour.

    Kaikki hyphenation sometimes splits a lone consonant letter off as its
    own part ("Mc·N·abb", "Srp·s·ka") — a single consonant letter can never
    be a spoken syllable. Merge each such part into the following part (the
    detached onset: the N of "Nabb") — or the preceding part when it is
    last — until the part count agrees with syllable_count. Only
    single-letter parts fold: a multi-letter vowel-less part such as "Mc"
    is a real beat ("mick", vowel unwritten) and must be left alone.
    Returns None unless the merged text has exactly syllable_count parts
    and still rejoins to the lemma.
    """
    if syllable_count is None or not text:
        return None
    parts = text.split(SYLLABLE_SEP)
    if len(parts) <= syllable_count:
        return None

    def is_lone_consonant(part: str) -> bool:
        return len(part) == 1 and part not in "aeiouyAEIOUY"

    while len(parts) > syllable_count:
        idx = next((i for i, p in enumerate(parts) if is_lone_consonant(p)), None)
        if idx is None:
            return None
        if idx < len(parts) - 1:
            parts[idx + 1] = parts[idx] + parts[idx + 1]
        else:
            parts[idx - 1] = parts[idx - 1] + parts[idx]
        del parts[idx]
    if len(parts) != syllable_count:
        return None
    merged = SYLLABLE_SEP.join(parts)
    if merged == text or not _same_letters("".join(parts), lemma):
        return None
    return merged


def backfill_syllable_text(conn: sqlite3.Connection) -> dict:
    """Fill missing syllable_text and repair texts whose part count disagrees
    with syllable_count (when a replacement with the exact count exists).

    Repairs run two ways: the Tier 4 letter-spelling in
    `_best_syllable_text` fixes initialisms ("US·A" -> "U·S·A"), and
    `_merge_vowelless_parts` folds lone-consonant parts back into a
    neighbour ("Mc·N·abb" -> "Mc·Nabb"). Anything else whose count cannot
    be reached without inventing a split — hyphenation merging two CMU
    nuclei into one orthographic part ("crit·i·cism", 3 vs 4) — is left
    alone and counted in inconsistent_remaining: a wrong split would be
    worse than a short one.

    Returns stats: filled, repaired, still_missing, inconsistent_remaining,
    pyphen_failures (SW-l4: words where pyphen raised and the orthographic
    splitter ran instead), pyphen_failed_lemmas (first 10 such lemmas).
    pyphen is optional: without it only the orthographic splitter runs.
    """
    try:
        from pyphen import Pyphen

        hyphenator = Pyphen(lang="en_US")
    except ImportError:
        hyphenator = None
    # Two cursors: the SELECT streams rows while the second applies updates.
    # (Reusing one cursor would reset the iteration on the first executemany.)
    sel = conn.cursor()
    cur = conn.cursor()
    _begin_immediate(conn)
    stats = {
        "filled": 0,
        "repaired": 0,
        "still_missing": 0,
        "inconsistent_remaining": 0,
        "pyphen_failures": 0,
        "pyphen_failed_lemmas": [],
    }
    updates: list[tuple[str, int]] = []

    def flush() -> None:
        if updates:
            cur.executemany("UPDATE words SET syllable_text = ? WHERE id = ?", updates)
            updates.clear()

    for wid, lemma, text, count in sel.execute(
        "SELECT id, lemma, syllable_text, syllable_count FROM words"
    ):
        if text is not None and str(text).strip() != "":
            if count is None or text.count(SYLLABLE_SEP) + 1 == count:
                continue
            candidate = _best_syllable_text(lemma, count, hyphenator, stats)
            if candidate is not None and candidate != text and candidate.count(SYLLABLE_SEP) + 1 == count:
                updates.append((candidate, wid))
                stats["repaired"] += 1
                continue
            merged = _merge_vowelless_parts(text, count, lemma)
            if merged is not None:
                updates.append((merged, wid))
                stats["repaired"] += 1
            else:
                stats["inconsistent_remaining"] += 1
            continue
        candidate = _best_syllable_text(lemma, count, hyphenator, stats)
        if candidate is not None:
            updates.append((candidate, wid))
            stats["filled"] += 1
        else:
            stats["still_missing"] += 1
        if len(updates) >= 5000:
            flush()
    flush()
    conn.commit()
    if stats["pyphen_failures"]:
        # SW-l4 dead-letter count: pyphen failed for these words, so the
        # orthographic splitter ran instead. Surfaced here and in the
        # syllable line finalize_db prints; the first 10 lemmas are kept
        # in stats["pyphen_failed_lemmas"] for triage.
        print(
            f"warning: pyphen failed for {stats['pyphen_failures']} word(s) "
            f"(orthographic fallback used); first: {stats['pyphen_failed_lemmas']}",
            file=sys.stderr,
        )
    return stats


def syllable_coverage(conn: sqlite3.Connection) -> dict:
    """Measure syllable_text coverage. Target: >=85% of words with phonetics."""
    cur = conn.cursor()
    total = cur.execute("SELECT COUNT(*) FROM words").fetchone()[0]
    with_text = cur.execute(
        "SELECT COUNT(*) FROM words WHERE syllable_text IS NOT NULL AND TRIM(syllable_text) != ''"
    ).fetchone()[0]
    with_phonetics = cur.execute("SELECT COUNT(DISTINCT word_id) FROM phonetics").fetchone()[0]
    with_text_and_phonetics = cur.execute(
        "SELECT COUNT(*) FROM words w WHERE w.syllable_text IS NOT NULL AND TRIM(w.syllable_text) != '' "
        "AND EXISTS (SELECT 1 FROM phonetics p WHERE p.word_id = w.id)"
    ).fetchone()[0]
    inconsistent = cur.execute(
        "SELECT COUNT(*) FROM words WHERE syllable_text IS NOT NULL AND syllable_count IS NOT NULL "
        "AND (LENGTH(syllable_text) - LENGTH(REPLACE(syllable_text, '·', '')) + 1) != syllable_count"
    ).fetchone()[0]
    return {
        "total_words": total,
        "with_syllable_text": with_text,
        "with_phonetics": with_phonetics,
        "with_text_and_phonetics": with_text_and_phonetics,
        "pct_of_phonetic": (100.0 * with_text_and_phonetics / with_phonetics) if with_phonetics else 0.0,
        "inconsistent_part_counts": inconsistent,
    }


# SW-l3: maximum senses stored per word. Kaikki entries for common words
# carry far more; only the first MAX_SENSES_PER_WORD are kept and the tail
# is counted in the ingest stats (see ingest_kaikki), not dropped silently.
MAX_SENSES_PER_WORD = 8


def ingest_kaikki(conn: sqlite3.Connection, kaikki_path: Path, freq_fn, page_limit: int = -1, dead_letter: DeadLetter | None = None):
    """Ingest a Kaikki English JSONL dump into words/senses and related tables.
    Returns (lemma_to_ids, stats). Stats counts every drop by cause (SW-l3)
    so a corpus change that halves the lexicon shows up in the build log
    instead of only in a word_count nobody gates on:
    lines, words, pie_roots, dropped_non_english, dropped_lemma_too_long,
    dropped_no_usable_senses, dropped_senses_capped. A malformed JSONL
    line raises ValueError naming the file and 1-based line number instead
    of aborting with a bare JSONDecodeError and no indication of where.

    page_limit (Q1 staged pipeline, DictionaryBuilder PageLimit analog):
    stop after reading that many lines (>= 0); -1 reads the whole file.
    The legacy build passes nothing and is unaffected.
    """
    cur = conn.cursor()
    _begin_immediate(conn)
    lemma_to_ids: dict[str, list[int]] = {}
    # DP-m4: deferred edges used to accumulate in unbounded Python lists
    # (millions of tuples on a full build) and flush with one execute()
    # per pair. They now stage in TEMP tables, flushed with executemany
    # in STAGE_FLUSH_SIZE chunks, and resolve with one INSERT ... SELECT
    # each after the whole file is read. The temp tables are dropped
    # before return; a mid-ingest failure leaves them to die with the
    # connection (the .tmp build file is unlinked by the caller).
    cur.execute("DROP TABLE IF EXISTS _deferred_wikt_edges")
    cur.execute("DROP TABLE IF EXISTS _deferred_doublets")
    cur.execute(
        "CREATE TEMP TABLE _deferred_wikt_edges "
        "(src_word_id INTEGER, target_lemma TEXT, rel_type TEXT)"
    )
    cur.execute(
        "CREATE TEMP TABLE _deferred_doublets "
        "(src_word_id INTEGER, target_lemma TEXT)"
    )
    pending_wikt_edges: list[tuple[int, str, str]] = []
    pending_doublets: list[tuple[int, str]] = []
    pending_senses: list[tuple[int, int, str, str | None, str | None]] = []
    # OE-D5: word ids already fully ingested from an earlier entry for the
    # same (lemma, pos) — Kaikki repeats such entries, and re-processing
    # them duplicated senses (and, via lemma_to_ids, phonetics).
    seen_word_ids: set[int] = set()

    def flush_pending() -> None:
        # PF-M16: senses also go out in executemany batches now, not one
        # execute() per sense (up to 8 per word on a full build).
        if pending_senses:
            cur.executemany(
                "INSERT OR IGNORE INTO senses (word_id, sense_order, definition, tags, example) "
                "VALUES (?, ?, ?, ?, ?)",
                pending_senses,
            )
            pending_senses.clear()
        if pending_wikt_edges:
            cur.executemany(
                "INSERT INTO _deferred_wikt_edges (src_word_id, target_lemma, rel_type) "
                "VALUES (?, ?, ?)",
                pending_wikt_edges,
            )
            pending_wikt_edges.clear()
        if pending_doublets:
            cur.executemany(
                "INSERT INTO _deferred_doublets (src_word_id, target_lemma) VALUES (?, ?)",
                pending_doublets,
            )
            pending_doublets.clear()

    etym_cache: dict[tuple[str, str], int] = {}
    morpheme_cache: dict[tuple[str, str], int] = {}
    stats = {
        "lines": 0,
        "words": 0,
        "pie_roots": 0,
        "dropped_non_english": 0,
        "dropped_lemma_too_long": 0,
        "dropped_no_usable_senses": 0,
        "dropped_senses_capped": 0,
        "wikt_edges": 0,
        "doublets": 0,
    }

    opener = gzip.open if kaikki_path.suffix == ".gz" else open
    with opener(kaikki_path, "rt", encoding="utf-8") as fh:
        for lineno, line in enumerate(fh, start=1):
            if 0 <= page_limit < lineno:
                # PageLimit counts lines read (including dropped ones),
                # matching DictionaryBuilder's "parse at most N pages".
                break
            stats["lines"] += 1
            try:
                entry = json.loads(line)
            except json.JSONDecodeError as exc:
                raise ValueError(
                    f"ingest_kaikki: {kaikki_path}: invalid JSON on line {lineno}: {exc}"
                ) from exc
            lang_code = entry.get("lang_code")

            # Capture PIE reconstruction entries for the PIE Root Atlas
            if lang_code == "ine-pro":
                # NFC like every other stored lemma form: pie_roots.root_lemma
                # must match the (NFC) etymology node lemma it points at.
                root_lemma = _nfc((entry.get("word") or "").strip())
                senses = entry.get("senses") or []
                gloss = senses[0]["glosses"][0] if senses and senses[0].get("glosses") else None
                if root_lemma and gloss:
                    if not root_lemma.startswith("*"):
                        root_lemma = f"*{root_lemma}"
                    enode = get_or_create_etym_node(cur, etym_cache, "ine-pro", root_lemma, gloss=gloss)
                    cur.execute(
                        "INSERT OR IGNORE INTO pie_roots (root_lemma, core_meaning, notes, etym_node_id) VALUES (?, ?, ?, ?)",
                        (root_lemma, gloss, entry.get("etymology_text"), enode),
                    )
                    stats["pie_roots"] += 1
                continue

            if lang_code != "en":
                stats["dropped_non_english"] += 1
                continue

            # KG-M7: NFC before any length check, insert, or lookup — an
            # NFD lemma must not become a second row for an NFC word, and
            # the 45-char guard must measure the stored form.
            lemma = _nfc((entry.get("word") or "").strip())
            pos = (entry.get("pos") or "other").strip().lower()
            if not lemma or len(lemma) > 45:
                stats["dropped_lemma_too_long"] += 1
                if dead_letter is not None:
                    dead_letter.record(
                        source=kaikki_path.name, lineno=lineno,
                        cause="lemma_empty_or_too_long", payload=lemma,
                    )
                continue

            senses = entry.get("senses") or []
            real_senses = [s for s in senses if not s.get("form_of") and s.get("glosses")]
            if not real_senses:
                stats["dropped_no_usable_senses"] += 1
                if dead_letter is not None:
                    dead_letter.record(
                        source=kaikki_path.name, lineno=lineno,
                        cause="no_usable_senses", payload=lemma,
                    )
                continue

            ipa = next((s.get("ipa") for s in (entry.get("sounds") or []) if s.get("ipa")), None)
            syllable_text = extract_syllable_text(entry, lemma)
            etym_text = entry.get("etymology_text")
            freq_rank = freq_fn(lemma.lower())

            cur.execute(
                """INSERT OR IGNORE INTO words
                   (lemma, lemma_lower, pos, ipa, syllable_text, freq_rank, etymology_summary)
                   VALUES (?, ?, ?, ?, ?, ?, ?)""",
                (lemma, lemma.lower(), pos, ipa, syllable_text, freq_rank, etym_text),
            )
            cur.execute("SELECT id FROM words WHERE lemma_lower = ? AND pos = ?", (lemma.lower(), pos))
            word_id = cur.fetchone()[0]
            word_ids = lemma_to_ids.setdefault(lemma.lower(), [])
            if word_id not in word_ids:
                word_ids.append(word_id)
            stats["words"] += 1
            if word_id in seen_word_ids:
                # OE-D5: duplicate Kaikki entry for an already-ingested
                # (lemma, pos) — first occurrence wins (the words row itself
                # is INSERT OR IGNORE first-wins), so skip its senses/edges/
                # templates instead of duplicating them under the same
                # sense_order values.
                continue
            seen_word_ids.add(word_id)

            # SW-l3: senses are capped at MAX_SENSES_PER_WORD per word.
            # Kaikki entries for common words carry far more senses than
            # the lexicon stores; the tail senses are dropped deliberately
            # (storage / slim-cut bounds), and the count is reported in the
            # ingest stats so the cut is visible, not silent.
            if len(real_senses) > MAX_SENSES_PER_WORD:
                stats["dropped_senses_capped"] += len(real_senses) - MAX_SENSES_PER_WORD
            for idx, s in enumerate(real_senses[:MAX_SENSES_PER_WORD]):
                definition = s["glosses"][0]
                tags = "|".join(s.get("tags") or []) or None
                example = (s.get("examples") or [{}])[0].get("text")
                pending_senses.append((word_id, idx, definition, tags, example))
            if len(pending_senses) >= STAGE_FLUSH_SIZE:
                flush_pending()

            for field, rel_type in REL_MAP.items():
                for item in entry.get(field) or []:
                    # NFC before lower(): targets join against lemma_to_ids
                    # keys, which are built from NFC lemmas — an NFD target
                    # would silently miss its word.
                    target = _nfc((item.get("word") or "").strip()).lower()
                    if target:
                        pending_wikt_edges.append((word_id, target, rel_type))

            templates = entry.get("etymology_templates") or []
            if templates:
                child_node = get_or_create_etym_node(cur, etym_cache, "en", lemma.lower(), word_id=word_id)
                prev_node = child_node
                first_era = None

                for tmpl in templates:
                    name = (tmpl.get("name") or "").lower()
                    args = tmpl.get("args") or {}

                    if name == "doublet":
                        for k, v in args.items():
                            if k.isdigit() and int(k) >= 2 and v:
                                pending_doublets.append((word_id, _nfc(v.strip()).lower()))
                        continue

                    if name in MORPHEME_TEMPLATES:
                        pos_idx = 0
                        for k in ("2", "3", "4"):
                            part = (args.get(k) or "").strip()
                            if not part:
                                continue
                            kind = "prefix" if part.endswith("-") else ("suffix" if part.startswith("-") else "root")
                            mid = get_or_create_morpheme(cur, morpheme_cache, part, kind, origin_lang=args.get("1"))
                            cur.execute(
                                "INSERT OR IGNORE INTO word_morphemes (word_id, morpheme_id, position) VALUES (?, ?, ?)",
                                (word_id, mid, pos_idx),
                            )
                            pos_idx += 1
                        continue

                    if name in ETYM_TEMPLATES:
                        src_lang = args.get("2")
                        src_lemma = args.get("3") or args.get("alt")
                        gloss = args.get("4") or args.get("t")
                        if not src_lang or not src_lemma or src_lemma == "-":
                            continue
                        if not first_era and src_lang in ERA_BY_LANG:
                            first_era = ERA_BY_LANG[src_lang]
                        parent_node = get_or_create_etym_node(cur, etym_cache, src_lang, src_lemma, gloss=gloss)
                        rel_code = "calque" if name == "calque" else name[:3]
                        anchor = child_node if rel_code == "cog" else prev_node
                        if anchor != parent_node:
                            cur.execute(
                                "INSERT OR IGNORE INTO etymology_edges (child_id, parent_id, rel_type) VALUES (?, ?, ?)",
                                (anchor, parent_node, rel_code),
                            )
                            if rel_code != "cog":
                                prev_node = parent_node

                if first_era:
                    cur.execute("UPDATE words SET first_era = ? WHERE id = ?", (first_era, word_id))

            if (
                len(pending_wikt_edges) >= STAGE_FLUSH_SIZE
                or len(pending_doublets) >= STAGE_FLUSH_SIZE
            ):
                flush_pending()

    flush_pending()
    # DP-m4: resolve the staged edges in SQL. The join needs the
    # lemma_lower index, which finalize_db() creates anyway — creating
    # it here (IF NOT EXISTS) makes finalize's copy a no-op. Targets
    # resolve against every word in the table, not just this input's
    # lemmas: a staged build whose kaikki input runs before a tab input
    # now also links kaikki edges pointing at tab words (the old
    # lemma_to_ids loop only saw this file's own words).
    cur.execute(next(d for d in LEXICON_INDEXES if "idx_words_lemma" in d))
    cur.execute(
        "INSERT OR IGNORE INTO ontology_edges (src_word_id, dst_word_id, rel_type, source) "
        "SELECT t.src_word_id, w.id, t.rel_type, 'wikt' FROM _deferred_wikt_edges t "
        "JOIN words w ON w.lemma_lower = t.target_lemma WHERE t.src_word_id <> w.id"
    )
    stats["wikt_edges"] = cur.rowcount
    cur.execute(
        "INSERT OR IGNORE INTO doublet_pairs (word_id_a, word_id_b) "
        "SELECT MIN(t.src_word_id, w.id), MAX(t.src_word_id, w.id) FROM _deferred_doublets t "
        "JOIN words w ON w.lemma_lower = t.target_lemma WHERE t.src_word_id <> w.id"
    )
    stats["doublets"] = cur.rowcount
    cur.execute("DROP TABLE IF EXISTS _deferred_wikt_edges")
    cur.execute("DROP TABLE IF EXISTS _deferred_doublets")

    conn.commit()
    print(
        f"kaikki: {stats['words']:,} words from {stats['lines']:,} lines "
        f"({stats['pie_roots']} pie_roots); dropped: "
        f"non_english={stats['dropped_non_english']} "
        f"lemma_too_long={stats['dropped_lemma_too_long']} "
        f"no_usable_senses={stats['dropped_no_usable_senses']} "
        f"senses_capped={stats['dropped_senses_capped']}; "
        f"edges: wikt={stats['wikt_edges']} doublets={stats['doublets']}"
    )
    return lemma_to_ids, stats


def ingest_cmudict(conn: sqlite3.Connection, cmu_path: Path, lemma_to_ids: dict[str, list[int]]):
    """Ingest CMUdict pronunciations into phonetics.

    Returns stats: lines, inserted (phonetics rows), undecodable_lines,
    dropped_unmatched (word has no lexicon row — CMU covers words the
    corpus never saw), dropped_vowelless (no vowel phoneme, so no
    syllable count or rhyme key exists to store), syllable_disputed
    (variants disagree on syllable_count/stress — see OE-m2 below).
    SW-l5: the file is read as bytes and each line decoded strict UTF-8.
    A line that does not decode is counted and skipped — never silently
    dropped by errors="ignore" — and the first offending line numbers are
    reported on stderr (a corrupt download degrades phonetics coverage
    with a signal now; cmudict still has no checksum — DP-M4 — so this
    count is the only tripwire).
    """
    cur = conn.cursor()
    _begin_immediate(conn)
    variant_counts: dict[str, int] = {}
    # OE-m2: syllable_count/stress used to come from variant 0 alone,
    # even when a later variant disagreed (e.g. a 1-syllable variant 0
    # against a 2-syllable variant 1). The update is now deferred to the
    # end of ingest and applied only when every variant of the lemma
    # agrees; a disputed lemma keeps syllable_count NULL (the backfill
    # then derives it from syllable_text) and is counted here.
    variant_parses: dict[str, dict] = {}
    stats = {
        "lines": 0,
        "inserted": 0,
        "undecodable_lines": 0,
        "dropped_unmatched": 0,
        "dropped_vowelless": 0,
        "syllable_disputed": 0,
        "disputed_lemmas": [],
    }
    undecodable_linenos: list[int] = []
    pending_phonetics: list[tuple] = []

    def flush_phonetics() -> None:
        if pending_phonetics:
            cur.executemany(
                """INSERT OR IGNORE INTO phonetics
                   (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail,
                    vowel_skeleton, tail_vowels, consonant_tail, onset)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                pending_phonetics,
            )
            pending_phonetics.clear()

    with open(cmu_path, "rb") as fh:
        for lineno, raw in enumerate(fh, start=1):
            stats["lines"] += 1
            try:
                line = raw.decode("utf-8")
            except UnicodeDecodeError:
                stats["undecodable_lines"] += 1
                if len(undecodable_linenos) < 10:
                    undecodable_linenos.append(lineno)
                continue
            line = line.strip()
            if not line or line.startswith(";;;"):
                continue
            line = line.split("#", 1)[0].strip()
            parts = line.split()
            if len(parts) < 2:
                continue
            raw_word, phones = parts[0], parts[1:]
            clean_word = re.sub(r"\(\d+\)$", "", raw_word).lower()

            word_ids = lemma_to_ids.get(clean_word)
            if not word_ids:
                # OE-m1: a CMU line for a word the corpus never produced
                # used to vanish without a trace.
                stats["dropped_unmatched"] += 1
                continue

            parsed = parse_arpabet(phones)
            if not parsed:
                # OE-m1: a vowelless line (no vowel phoneme, e.g. "SHH")
                # has no syllable count or rhyme key; counted, not silent.
                stats["dropped_vowelless"] += 1
                continue

            variant = variant_counts.get(clean_word, 0)
            variant_counts[clean_word] = variant + 1
            seen = variant_parses.get(clean_word)
            if seen is None:
                variant_parses[clean_word] = {
                    "syllable_count": parsed["syllable_count"],
                    "stress_pattern": parsed["stress_pattern"],
                    "disputed": False,
                }
            elif (
                seen["syllable_count"] != parsed["syllable_count"]
                or seen["stress_pattern"] != parsed["stress_pattern"]
            ):
                seen["disputed"] = True

            for wid in word_ids:
                pending_phonetics.append(
                    (
                        wid, variant, parsed["arpabet"], parsed["rhyme_key_primary"],
                        parsed["rhyme_key_tail"], parsed["vowel_skeleton"],
                        parsed["tail_vowels"], parsed["consonant_tail"], parsed["onset"],
                    ),
                )
                stats["inserted"] += 1
            if len(pending_phonetics) >= STAGE_FLUSH_SIZE:
                flush_phonetics()
    flush_phonetics()
    # OE-m2: apply the deferred syllable/stress update — one executemany
    # for every lemma whose variants all agree; disputed lemmas are
    # counted and left NULL (see variant_parses above).
    undisputed_updates: list[tuple[int, str, int]] = []
    for lemma, parse in variant_parses.items():
        if parse["disputed"]:
            stats["syllable_disputed"] += 1
            if len(stats["disputed_lemmas"]) < 10:
                stats["disputed_lemmas"].append(lemma)
            continue
        for wid in lemma_to_ids.get(lemma, []):
            undisputed_updates.append(
                (parse["syllable_count"], parse["stress_pattern"], wid)
            )
    if undisputed_updates:
        cur.executemany(
            "UPDATE words SET syllable_count = ?, stress_pattern = ? WHERE id = ?",
            undisputed_updates,
        )
    conn.commit()
    if stats["undecodable_lines"]:
        print(
            f"warning: cmudict: skipped {stats['undecodable_lines']} undecodable "
            f"line(s) (first line numbers: {undecodable_linenos}); the file may "
            f"be corrupt — cmudict has no checksum (DP-M4)",
            file=sys.stderr,
        )
    if stats["syllable_disputed"]:
        print(
            f"warning: cmudict: {stats['syllable_disputed']} lemma(s) have "
            f"variants that disagree on syllable_count/stress; their words "
            f"keep syllable_count NULL (first: {stats['disputed_lemmas']})",
            file=sys.stderr,
        )
    print(
        f"cmudict: {stats['lines']} lines, {stats['inserted']} phonetics rows, "
        f"{stats['undecodable_lines']} undecodable lines, "
        f"dropped_unmatched={stats['dropped_unmatched']} "
        f"dropped_vowelless={stats['dropped_vowelless']} "
        f"syllable_disputed={stats['syllable_disputed']}"
    )
    return stats


OEWN_FLUSH_SIZE = 10000


def timed_stage(timings: dict[str, float], name: str, fn):
    """PF-8: run one build stage, record its wall time and log it.

    Timings print as `stage <name>: <s>s` lines so a slow rebuild shows
    which leg cost the time without a profiler; with --profile the same
    stages are also visible in the cProfile report. Records into
    [timings] so main() can print the total alongside the parts.
    """
    start = time.perf_counter()
    try:
        return fn()
    finally:
        elapsed = time.perf_counter() - start
        timings[name] = elapsed
        print(f"stage {name}: {elapsed:.2f}s")


def run_with_profile(fn):
    """PF-8: run [fn] under cProfile + tracemalloc and return (result, report).

    The report is text only (top-25 cumulative callers + top-10
    tracemalloc allocations); nothing is written to disk and the build
    artifact is identical to an unprofiled run. Kept separate from main()
    so the ETL tests can exercise it on a trivial function.
    """
    import cProfile
    import io
    import pstats
    import tracemalloc

    tracemalloc.start()
    profiler = cProfile.Profile()
    try:
        result = profiler.runcall(fn)
    finally:
        profiler.disable()
        current, peak = tracemalloc.get_traced_memory()
        snapshot = tracemalloc.take_snapshot()
        tracemalloc.stop()
    out = io.StringIO()
    stats = pstats.Stats(profiler, stream=out).sort_stats("cumulative")
    stats.print_stats(25)
    report = (
        f"profile: cProfile top-25 by cumulative time\n{out.getvalue()}"
        f"profile: tracemalloc current={current / (1024 * 1024):.1f} MB "
        f"peak={peak / (1024 * 1024):.1f} MB\n"
        "profile: tracemalloc top-10 allocations\n"
    )
    for stat in snapshot.statistics("lineno")[:10]:
        report += f"  {stat}\n"
    return result, report


def ingest_oewn(conn: sqlite3.Connection, lemma_to_ids: dict[str, list[int]]):
    """PF-8: OEWN edges via batched executemany, not per-pair execute().

    The old shape issued one INSERT per ordered word pair (millions of
    round-trips for a full WordNet). Edges now accumulate in a set —
    which also dedupes the repeats the old INSERT OR IGNORE used to
    absorb — and flush in executemany() batches of OEWN_FLUSH_SIZE.
    Same rows as before: ordered pairs (a, b, rel, 'oewn') with a != b.
    """
    import wn

    cur = conn.cursor()
    pending: set[tuple[int, int, str]] = set()

    def flush() -> None:
        if pending:
            cur.executemany(
                "INSERT OR IGNORE INTO ontology_edges VALUES (?, ?, ?, 'oewn')",
                [(a, b, rel) for (a, b, rel) in pending],
            )
            pending.clear()

    en = wn.Wordnet("oewn:2024")
    for synset in en.synsets():
        ids = [wid for lem in synset.lemmas() for wid in lemma_to_ids.get(lem.lower(), [])]
        for a in ids:
            for b in ids:
                if a != b:
                    pending.add((a, b, "SYN"))

        for rel_name, rel_code in [("hypernyms", "HYPER"), ("hyponyms", "HYPO"), ("meronyms", "MERO")]:
            for target_syn in getattr(synset, rel_name)():
                target_ids = [wid for lem in target_syn.lemmas() for wid in lemma_to_ids.get(lem.lower(), [])]
                for a in ids:
                    for b in target_ids:
                        if a != b:
                            pending.add((a, b, rel_code))

        for sense in synset.senses():
            src_ids = lemma_to_ids.get(sense.word().lemma().lower(), [])
            for ant_sense in sense.get_related("antonym"):
                dst_ids = lemma_to_ids.get(ant_sense.word().lemma().lower(), [])
                for a in src_ids:
                    for b in dst_ids:
                        if a != b:
                            pending.add((a, b, "ANT"))
        if len(pending) >= OEWN_FLUSH_SIZE:
            flush()
    flush()
    conn.commit()


# Words the app itself surfaces (WordDossierScreen EXPLORE_SEEDS). Always kept
# by the mobile slim, on top of the rank/phonetics cut: the rank cut is
# boundary-sensitive (freq_rank is a dense Zipf-mapped 0..80,000 scale, so a
# word with no CMU phonetics row can fall outside the top-N cut on a fresh
# corpus) and on the 2026-12-02 rebuild it dropped "petrichor" — the flagship
# demo word — even though the v0.1.0 slim kept it.
MOBILE_SLIM_KEEP_WORDS = (
    "melancholy",
    "petrichor",
    "cordial",
    "fragile",
    "hollow",
    "nostalgia",
)


# m28: the slim prune's DELETEs are literal SQL, one per table — the
# table names are not interpolated into an f-string, so no caller input
# can ever reach SQL text here. Keep this list in sync with the tables
# apply_mobile_slim() prunes.
SLIM_PRUNE_DELETES: tuple[str, ...] = (
    "DELETE FROM senses WHERE word_id IN (SELECT id FROM slim_remove)",
    "DELETE FROM phonetics WHERE word_id IN (SELECT id FROM slim_remove)",
    "DELETE FROM word_morphemes WHERE word_id IN (SELECT id FROM slim_remove)",
    "DELETE FROM lexicon_fts WHERE word_id IN (SELECT id FROM slim_remove)",
)


def apply_mobile_slim(
    conn: sqlite3.Connection,
    top_ranked: int = 80_000,
    extra_words: tuple[str, ...] = (),
) -> None:
    """Keep the top `top_ranked` words, every CMU phonetic word and explicit extras.
    No neighbour expansion is performed; edges touching removed words are dropped.
    PIE roots, morphemes and etymology nodes survive.
    Rank-based rather than a fixed cutoff because wordfreq's Zipf scale maps
    to 0..80,000 in this build."""
    cur = conn.cursor()
    _begin_immediate(conn)
    cur.execute("DROP TABLE IF EXISTS slim_keep")
    cur.execute("CREATE TEMP TABLE slim_keep (id INTEGER PRIMARY KEY)")
    cur.execute(
        "INSERT OR IGNORE INTO slim_keep (id) SELECT id FROM (SELECT id FROM words ORDER BY freq_rank ASC LIMIT ?)",
        (top_ranked,),
    )
    cur.execute("INSERT OR IGNORE INTO slim_keep (id) SELECT DISTINCT word_id FROM phonetics")
    # The explore seeds are always kept, whatever the caller passes.
    for word in tuple(MOBILE_SLIM_KEEP_WORDS) + tuple(extra_words):
        cur.execute(
            "INSERT OR IGNORE INTO slim_keep (id) SELECT id FROM words WHERE lemma_lower = ?",
            (word.lower(),),
        )

    all_ids = {row[0] for row in cur.execute("SELECT id FROM words")}
    keep = {row[0] for row in cur.execute("SELECT id FROM slim_keep")}
    remove = all_ids - keep
    if not remove:
        return

    cur.execute("CREATE TEMP TABLE slim_remove (id INTEGER PRIMARY KEY)")
    cur.executemany("INSERT INTO slim_remove (id) VALUES (?)", [(wid,) for wid in remove])
    for sql in SLIM_PRUNE_DELETES:
        cur.execute(sql)
    cur.execute("DELETE FROM doublet_pairs WHERE word_id_a IN (SELECT id FROM slim_remove) OR word_id_b IN (SELECT id FROM slim_remove)")
    cur.execute("DELETE FROM ontology_edges WHERE src_word_id IN (SELECT id FROM slim_remove) OR dst_word_id IN (SELECT id FROM slim_remove)")
    # Keep ancient nodes for lineage, but detach them from dropped modern words.
    cur.execute("UPDATE etymology_nodes SET word_id = NULL WHERE word_id IN (SELECT id FROM slim_remove)")
    cur.execute("DELETE FROM words WHERE id IN (SELECT id FROM slim_remove)")
    cur.execute("DROP TABLE slim_remove")
    conn.commit()
    print(f"mobile-slim: kept {len(keep):,} of {len(all_ids):,} words (dropped {len(remove):,})")


def check_rank_distribution(conn: sqlite3.Connection) -> None:
    """Acceptance gate (SW-L3): refuse to finalize a degraded lexicon.

    Fails when the DB is empty, or when any word carries the
    SENTINEL_FREQ_RANK fallback value — i.e. the build ran without wordfreq
    and every rank is tied, which would make apply_mobile_slim()'s top-N
    cut arbitrary (rowid order) instead of a frequency cut. There is no
    flag that ships such a database: --allow-no-wordfreq only lets the
    ingest stages run for debugging; finalize_db() still refuses it.
    """
    cur = conn.cursor()
    word_count = cur.execute("SELECT COUNT(*) FROM words").fetchone()[0]
    if word_count == 0:
        raise ValueError(
            "refusing to finalize an empty lexicon: word_count is 0 — "
            "the ingest stages produced no words, so this database must not ship"
        )
    sentinel = cur.execute(
        "SELECT COUNT(*) FROM words WHERE freq_rank = ?", (SENTINEL_FREQ_RANK,)
    ).fetchone()[0]
    if sentinel:
        raise ValueError(
            f"refusing to finalize: {sentinel:,}/{word_count:,} words carry "
            f"freq_rank={SENTINEL_FREQ_RANK}, the wordfreq-missing fallback "
            "sentinel — rebuild with wordfreq installed (see "
            "etl/requirements.txt); an all-sentinel rank distribution makes "
            "the mobile-slim cut arbitrary"
        )


# PF-2 (PF-M12 / SQ-P3): the shipped-asset index inventory lives here, not in
# `etl/schema.sql` (which has zero CREATE INDEX). The plan-gate harness
# (`etl/test_query_plans.py`) imports this list so the gate asserts the
# indexes the build actually ships, and SQ-P6's gate content is written
# against it. Any index added/removed here must move the gate with it.
LEXICON_INDEXES: list[str] = [
    "CREATE INDEX IF NOT EXISTS idx_words_lemma ON words(lemma_lower, freq_rank)",
    "CREATE INDEX IF NOT EXISTS idx_senses_word ON senses(word_id, sense_order)",
    "CREATE INDEX IF NOT EXISTS idx_phon_word ON phonetics(word_id)",
    "CREATE INDEX IF NOT EXISTS idx_phon_rhyme_pri ON phonetics(rhyme_key_primary)",
    "CREATE INDEX IF NOT EXISTS idx_phon_rhyme_tail ON phonetics(rhyme_key_tail)",
    "CREATE INDEX IF NOT EXISTS idx_phon_slant ON phonetics(tail_vowels)",
    "CREATE INDEX IF NOT EXISTS idx_phon_onset ON phonetics(onset)",
    "CREATE INDEX IF NOT EXISTS idx_onto_src ON ontology_edges(src_word_id, rel_type)",
    # KG-P2: covering reverse edge index — inbound lookups (1-hop reverse
    # expansion, the slim-build dst delete) full-scanned without it.
    "CREATE INDEX IF NOT EXISTS idx_onto_rev ON ontology_edges(dst_word_id, rel_type, src_word_id, source)",
    # SQ-m2: NO idx_etym_child(child_id) here — the etymology_edges PK
    # (child_id, parent_id, rel_type) already carries a SQLite autoindex
    # whose leftmost column is child_id, so a dedicated child index was
    # redundant; child-led lookups SEARCH the PK autoindex as a covering
    # index (verified by EXPLAIN QUERY PLAN, see etl/test_query_plans.py).
    # The inventory count in test_shipped_index_inventory_is_fourteen
    # moves with this list.
    "CREATE INDEX IF NOT EXISTS idx_etym_parent ON etymology_edges(parent_id)",
    # KG-P2: covering parent-led index for the recursive CTE join
    # (e.parent_id = d.node_id) and the lineage walk.
    "CREATE INDEX IF NOT EXISTS idx_etym_parent_cov ON etymology_edges(parent_id, rel_type, child_id)",
    "CREATE INDEX IF NOT EXISTS idx_etym_word ON etymology_nodes(word_id)",
    "CREATE INDEX IF NOT EXISTS idx_word_morph ON word_morphemes(word_id, position)",
    # SQ-m3: reverse doublet index. doublet_pairs' PK is
    # (word_id_a, word_id_b), so the a-arm SEARCHes its autoindex but the
    # b-arm could only SCAN that covering index (the documented plan until
    # this index landed). Both arms SEARCH now; see etl/test_query_plans.py.
    "CREATE INDEX IF NOT EXISTS idx_doublet_b ON doublet_pairs(word_id_b, word_id_a)",
]


def _db_bytes(cur: sqlite3.Cursor) -> int:
    """Current database size in bytes (page_count * page_size)."""
    pages = cur.execute("PRAGMA page_count").fetchone()[0]
    size = cur.execute("PRAGMA page_size").fetchone()[0]
    return pages * size


def finalize_db(conn: sqlite3.Connection, min_syllable_coverage_pct: float | None = None):
    """Finalize a built lexicon: FTS5 rebuild, indexes, gates, db_meta.

    Phase order matters (DP-m1): db_meta is written LAST, after the
    syllable backfill, the FTS5 rebuild, VACUUM and the integrity /
    foreign-key gates — a build that dies mid-backfill must not leave a
    db_meta row claiming it finished. The phases are separated by
    commits (backfill commits internally; VACUUM needs no open
    transaction), so this function deliberately does NOT open one
    explicit transaction for the whole finalize; see _begin_immediate.

    min_syllable_coverage_pct (DP-m3): when set, the build fails if
    syllable_text covers less than this percent of words with phonetics
    (the >=85% target syllable_coverage() documents). None disables the
    gate — the unit-test fixtures call finalize_db() directly with tiny
    corpora whose coverage is below any real target. The CLI build paths
    pass 85.0 by default (--min-syllable-coverage overrides it, 0
    disables); a real build that trips the gate fails closed here,
    before gzip/push, instead of shipping a lexicon whose Sound-It-Out
    coverage silently regressed.
    """
    cur = conn.cursor()
    # Backfill PIE Root Atlas from glossed Proto-Indo-European ancestor nodes extracted
    # from English Wiktionary etymology templates (English Kaikki has no top-level ine-pro entries).
    cur.execute("""
        INSERT OR IGNORE INTO pie_roots (root_lemma, core_meaning, etym_node_id)
        SELECT
            CASE WHEN lemma LIKE '*%' THEN lemma ELSE '*' || lemma END,
            TRIM(gloss),
            id
        FROM etymology_nodes
        WHERE lang_code = 'ine-pro' AND gloss IS NOT NULL AND TRIM(gloss) != ''
    """)
    # PF-m13: the FTS5 duplication cost is now measured, not assumed.
    # lexicon_fts duplicates every lemma + its definitions out of the
    # words/senses tables, so the rebuild time and the byte delta are
    # printed on every build.
    fts_bytes_before = _db_bytes(cur)
    fts_start = time.perf_counter()
    cur.execute("DELETE FROM lexicon_fts")
    cur.execute("""
        INSERT INTO lexicon_fts (word_id, lemma, definitions)
        SELECT w.id, w.lemma, GROUP_CONCAT(s.definition, ' | ')
        FROM words w
        JOIN senses s ON s.word_id = w.id
        GROUP BY w.id
    """)
    fts_rows = cur.execute("SELECT COUNT(*) FROM lexicon_fts").fetchone()[0]
    fts_elapsed = time.perf_counter() - fts_start
    fts_bytes_after = _db_bytes(cur)
    print(
        f"fts5: rebuilt {fts_rows:,} rows in {fts_elapsed:.2f}s; "
        f"DB {fts_bytes_before / (1024 * 1024):.1f} -> "
        f"{fts_bytes_after / (1024 * 1024):.1f} MB "
        f"(+{(fts_bytes_after - fts_bytes_before) / (1024 * 1024):+.1f} MB)"
    )

    for ddl in LEXICON_INDEXES:
        cur.execute(ddl)

    # SW-L3 acceptance gate: refuse an empty lexicon or one whose ranks are
    # the wordfreq-missing fallback sentinel, before any db_meta is written.
    check_rank_distribution(conn)

    # Tier 3 syllables: fill every word still missing syllable_text (Kaikki
    # carries hyphenation for only a minority of entries) and repair texts
    # whose part count disagrees with the CMU syllable_count.
    # OE-m4 (OOV fallback, syllable half): snapshot the words that already
    # carry Kaikki hyphenation text but no CMU syllable_count BEFORE the
    # backfill runs. Only those get a count derived from the text's part
    # count below: a text the backfill itself derived with an unknown
    # count (e.g. "rhythm" -> one orthographic part) must NOT bake its
    # part count in as a syllable_count — the part count is not the true
    # count when no count was known. Kaikki hyphenation is the only
    # authoritative split available for a CMU-less word.
    oov_count_candidates = [
        row[0]
        for row in cur.execute(
            "SELECT id FROM words WHERE syllable_count IS NULL "
            "AND syllable_text IS NOT NULL AND TRIM(syllable_text) != ''"
        )
    ]
    syl = backfill_syllable_text(conn)
    syl_fallback = 0
    if oov_count_candidates:
        cur.execute("CREATE TEMP TABLE _syllable_count_fallback (id INTEGER PRIMARY KEY)")
        cur.executemany(
            "INSERT INTO _syllable_count_fallback (id) VALUES (?)",
            [(wid,) for wid in oov_count_candidates],
        )
        cur.execute(
            "UPDATE words SET syllable_count = "
            "LENGTH(syllable_text) - LENGTH(REPLACE(syllable_text, '·', '')) + 1 "
            "WHERE syllable_count IS NULL AND id IN (SELECT id FROM _syllable_count_fallback)"
        )
        syl_fallback = cur.rowcount
        cur.execute("DROP TABLE IF EXISTS _syllable_count_fallback")
    conn.commit()
    cov = syllable_coverage(conn)
    if (
        min_syllable_coverage_pct is not None
        and cov["with_phonetics"] > 0
        and cov["pct_of_phonetic"] < min_syllable_coverage_pct
    ):
        raise ValueError(
            f"refusing to finalize: syllable_text covers "
            f"{cov['pct_of_phonetic']:.1f}% of words with phonetics "
            f"({cov['with_text_and_phonetics']:,}/{cov['with_phonetics']:,}), "
            f"below the {min_syllable_coverage_pct:.1f}% gate "
            f"(--min-syllable-coverage to override)"
        )
    print(
        f"syllables: filled={syl['filled']} repaired={syl['repaired']} "
        f"still_missing={syl['still_missing']} inconsistent_remaining={syl['inconsistent_remaining']} "
        f"pyphen_failures={syl['pyphen_failures']} "
        f"syllable_count_fallback={syl_fallback} "
        f"coverage_of_phonetic={cov['pct_of_phonetic']:.1f}% "
        f"({cov['with_text_and_phonetics']}/{cov['with_phonetics']})"
    )

    cur.execute("PRAGMA journal_mode = DELETE")
    cur.execute("ANALYZE")
    # PF-2 (PF-m12): lightweight stats refresh after ANALYZE. VACUUM is
    # build-time only and stays below; never run VACUUM on-device against
    # the shipped lexicon.
    cur.execute("PRAGMA optimize")
    cur.execute("VACUUM")

    # KG-P3: build gate — a corrupt build must fail here, before gzip/push,
    # never downstream. integrity_check is the full gate (push_lexicon's
    # quick_check is only its faster subset and runs at sideload time).
    # foreign_key_check covers the REFERENCES declared in schema.sql; it
    # reports violations whether or not foreign_keys enforcement is on.
    integrity = cur.execute("PRAGMA integrity_check").fetchone()[0]
    if integrity != "ok":
        raise ValueError(
            f"refusing to finalize: PRAGMA integrity_check failed: {integrity!r} — "
            "the built database is corrupt and must not ship"
        )
    fk_violations = cur.execute("PRAGMA foreign_key_check").fetchall()
    if fk_violations:
        raise ValueError(
            f"refusing to finalize: PRAGMA foreign_key_check found "
            f"{len(fk_violations)} violation(s) (first 5): {fk_violations[:5]!r}"
        )

    # DP-m1: db_meta is written here, last — built_at stamps completion,
    # not the start of the finalize, and word_count is re-read after the
    # backfill rather than before it. A build that failed any gate above
    # leaves no db_meta behind to be mistaken for a finished artifact.
    word_count = cur.execute("SELECT COUNT(*) FROM words").fetchone()[0]
    cur.execute("INSERT OR REPLACE INTO db_meta VALUES ('built_at', ?)", (datetime.now(timezone.utc).isoformat(),))
    cur.execute("INSERT OR REPLACE INTO db_meta VALUES ('schema_version', ?)", (SCHEMA_VERSION,))
    cur.execute("INSERT OR REPLACE INTO db_meta VALUES ('word_count', ?)", (str(word_count),))
    # KG-m5: the embedding lock. No embeddings exist yet (KG-M3/D1), so
    # the values record that explicitly — 'none' / '0' — instead of
    # leaving the question unasked. The day D1 picks a model, the build
    # that embeds must write the model id + dims here; a runtime or ETL
    # check can then refuse a lexicon whose embedding keys do not match
    # the model that produced its vectors.
    cur.execute("INSERT OR REPLACE INTO db_meta VALUES ('embedding_model', 'none')")
    cur.execute("INSERT OR REPLACE INTO db_meta VALUES ('embedding_dims', '0')")
    # KG-M8 (size gate, measurement half): the artifact size at finalize
    # time, after VACUUM, in bytes. The enforcing cap needs Glenn's
    # release-size number and is not invented here — this key is the
    # ratchet input the cap will gate on.
    cur.execute("INSERT OR REPLACE INTO db_meta VALUES ('db_size_bytes', ?)", (str(_db_bytes(cur)),))
    conn.commit()



# ============================================================================
# Q1 — QuickDic/DictionaryPC staged Wiktionary ETL (REA pass 2 §3.2 Q1)
#
# Design adaptation (Apache-2.0, rdoeffinger/DictionaryPC @ 6f07b6de):
# dump -> SAX splitter by language section -> per-pair builder with
# pluggable input formats -> golden-file regression tests. Per-language
# stoplists are plain-text inputs; per-source provenance (EntrySource name
# + count) is persisted in the output; the build prints the 50 most common
# tokens as a sanity signal (IndexBuilder.build() analog).
#
# What was adapted vs left out:
# - Splitter: WiktionarySplitter's SAX section split is re-implemented with
#   xml.etree.ElementTree.iterparse (streaming, bounded memory) over
#   bz2/xz/gz/plain dumps; the heading regex, the Translingual carry-over,
#   the Spanish {{ES}} special case and the namespace-title guard are all
#   carried over as design. The Java writes DataOutputStream writeUTF
#   records; the Python stage writes one JSON object per section instead
#   (simpler to diff, same (title, heading, text) triple).
# - Builder: DictionaryBuilder's --inputN x100 CLI becomes --input0..19
#   with Name/Format/Charset/PageLimit/FlipColumns per input; the format
#   switch becomes the INPUT_PARSERS registry. Formats: kaikki_jsonl (the
#   existing ingest_kaikki, wrapped), tab_separated (DictFileParser TAB),
#   chemnitz (DictFileParser DOUBLE_COLON/PIPE), wiktionary_split (the
#   splitter's .data output, WholeSectionToHtmlParser's role: one entry per
#   whole section). EnToTranslation / EnForeign / EnTranslationToTranslation
#   per-language function callbacks are NOT ported: LexiForge is an
#   English-lemma lexicon, not a translation-pair dictionary, so there is
#   no pair to build and no callback to plug in — the parser-per-source
#   shape is the transferable part.
# - IndexBuilder's token accumulation / sorted-index build is NOT ported:
#   LexiForge's index is SQLite FTS5, built by finalize_db(); rebuilding a
#   sorted-token index in Python would duplicate the FTS5 the app already
#   ships. The transferable pieces — stoplist filtering at insert and the
#   top-50 token print — are ported (most_common_tokens + load_stoplist).
# - generate_dictionaries.sh's per-pair driver loop and `7z -mx=9` zipping
#   are NOT ported: there are no pairs to drive, and gzip/push already
#   live in fetch_and_build_full.py / push_lexicon.py.
# ============================================================================

#: Maximum numbered --inputN the staged CLI accepts (DictionaryBuilder
#: allows 100; 20 covers every real driver — generate_dictionaries.sh
#: uses at most 5 inputs per dictionary).
MAX_STAGED_INPUTS = 20

#: Default language-name patterns for --split-langs codes without an
#: explicit pattern. A code maps to the Wiktionary level-2 heading for
#: that language; pass "code:regex" for anything else.
SPLIT_LANG_NAMES = {
    "en": "English",
    "de": "German",
    "fr": "French",
    "it": "Italian",
    "es": "Spanish",
    "pt": "Portuguese",
}

#: Page titles under these namespaces are never dictionary entries
#: (WiktionarySplitter.endPage's colon-title guard, English + the major
#: languages' equivalents it lists). Titles with any other "Prefix:" are
#: counted in stats["colon_titles"] and kept — a new namespace shows up
#: in the build log instead of silently vanishing.
SPLIT_NAMESPACE_PREFIXES = (
    "Wiktionary:", "Appendix:", "Help:", "Index:", "MediaWiki:",
    "Citations:", "Concordance:", "Glossary:", "Rhymes:", "Category:",
    "Wikisaurus:", "Transwiki:", "File:", "Thread:", "Template:",
    "Summary:", "Module:", "Reconstruction:",
    "Datei:", "Verzeichnis:", "Vorlage:", "Thesaurus:", "Kategorie:",
    "Hilfe:", "Reim:", "Rekonstruktion:", "Modul:",
    "Annexe:", "Catégori:", "Conjugaison:", "Convention:", "Modèle:",
    "Thésaurus:", "Projet:", "Aide:", "Fichier:", "Wiktionnaire:",
    "Portail:", "Racine:",
    "Wikizionario:", "Appendice:", "Categoria:", "Aiuto:", "Modulo:",
    "Apéndice:", "Archivo:", "Ayuda:", "Categoría:", "Plantilla:",
    "Wikcionario:",
    "Ajuda:", "Apêndice:", "Citações:", "Portal:", "Predefinição:",
    "Vocabulário:", "Wikcionário:", "Módulo:",
)

#: WiktionarySplitter.headingStartPattern, verbatim: a heading line is
#: one or more "=" followed by a non-"=" character.
SPLIT_HEADING_RE = re.compile(r"^(=+)[^=].*$", re.MULTILINE)
#: WiktionarySplitter.startSpanish: Spanish has no initial headings.
SPLIT_SPANISH_RE = re.compile(r"\{\{ES(\|[^{}=]*)?\}\}")


@dataclass
class EntrySource:
    """Provenance for one staged input (DictionaryPC EntrySource analog).

    DictionaryPC persists (name, numEntries) inside the .quickdic file;
    the staged pipeline persists the same pair — plus the input format
    and file basename — as db_meta rows (see record_entry_sources).
    """

    name: str
    format: str
    entries: int = 0
    input_file: str = ""


def load_stoplist(path: Path) -> frozenset[str]:
    """Load a per-language stoplist: plain text, one token per line.

    Blank lines and lines starting with "#" are ignored; tokens are
    lowercased and deduplicated. This is the plain-text-input shape
    DictionaryPC uses (data/inputs/stoplists/<lang>.txt); the file is
    what --stoplist <lang>:<path> points at. Raises FileNotFoundError
    for a missing file — a typo'd stoplist path must fail the build,
    not silently build without one.
    """
    tokens: set[str] = set()
    for raw in Path(path).read_text(encoding="utf-8").splitlines():
        token = raw.strip().lower()
        if not token or token.startswith("#"):
            continue
        tokens.add(token)
    return frozenset(tokens)


def _open_dump(path: Path):
    """Open a Wiktionary dump for binary streaming by suffix (.bz2/.xz/.gz/plain)."""
    suffix = path.suffix.lower()
    if suffix == ".bz2":
        return bz2.open(path, "rb")
    if suffix in (".xz", ".lzma"):
        return lzma.open(path, "rb")
    if suffix == ".gz":
        return gzip.open(path, "rb")
    return open(path, "rb")


def _localname(tag: str) -> str:
    return tag.rsplit("}", 1)[-1] if "}" in tag else tag


def _page_children(page_elem) -> tuple[str | None, str | None]:
    """Return (title, text) of a MediaWiki <page> element, or (None, None).

    Namespace-agnostic: dump tags carry the export-0.11 namespace, so
    children are matched by local name. <text> lives under <revision>.
    """
    title = None
    text = None
    for child in page_elem:
        name = _localname(child.tag)
        if name == "title":
            title = child.text or ""
        elif name == "revision":
            for sub in child:
                if _localname(sub.tag) == "text":
                    text = sub.text or ""
    return title, text


def _split_sections(text: str, languages: dict[str, str]) -> list[tuple[str, str, str]]:
    """Split one page's wikitext into (lang_code, heading, section_text).

    Mirrors WiktionarySplitter.endPage: headings are found with the
    heading regex; a "Translingual" section is carried over and appended
    to every language section that follows it (except Japanese, per the
    original); a section ends at the next heading of equal-or-shallower
    depth. The Spanish {{ES}} marker is rewritten to a Spanish heading
    first, as in the original. A heading matches a language when the
    language's pattern (regex, case-insensitive) searches inside it.
    """
    text = SPLIT_SPANISH_RE.sub("== {{lengua|es}} ==", text)
    matchers = {
        code: re.compile(pattern, re.IGNORECASE)
        for code, pattern in languages.items()
    }
    headings = list(SPLIT_HEADING_RE.finditer(text))
    translingual = ""
    sections: list[tuple[str, str, str]] = []
    for idx, match in enumerate(headings):
        heading = match.group(0)
        depth = len(match.group(1))
        start = match.end()
        end = len(text)
        for later in headings[idx + 1:]:
            if len(later.group(1)) <= depth:
                end = later.start()
                break
        body = text[start:end]
        if "Translingual" in heading:
            translingual = body
            continue
        for code, matcher in matchers.items():
            if matcher.search(heading):
                section = body
                if "Japanese" not in heading and translingual:
                    section += translingual
                sections.append((code, heading.strip(), section))
                break
    return sections


def split_wiktionary_dump(
    dump_path: Path,
    out_dir: Path,
    languages: dict[str, str],
) -> dict:
    """Stage 1 — split a Wiktionary XML dump into per-language .data files.

    Streaming SAX-style parse (iterparse, elements cleared after each
    page, so memory stays bounded on multi-GB dumps). Each language gets
    ``<code>.data`` in out_dir, one JSON object per section:
    ``{"title": ..., "heading": ..., "text": ...}`` — the (title, heading,
    section) triple WiktionarySplitter writes, in a diffable encoding
    instead of DataOutputStream writeUTF records.

    Returns stats: pages, sections_written {lang: count},
    skipped_titles (namespace/unsupported titles), colon_titles (other
    "Prefix:" titles, kept — first 10 listed), sections_total.
    """
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    handles = {
        code: open(out_dir / f"{code}.data", "w", encoding="utf-8")
        for code in languages
    }
    stats: dict = {
        "pages": 0,
        "sections_written": {code: 0 for code in languages},
        "skipped_titles": 0,
        "colon_titles": 0,
        "colon_title_samples": [],
    }
    try:
        with _open_dump(Path(dump_path)) as fh:
            context = ET.iterparse(fh, events=("end",))
            for _event, elem in context:
                if _localname(elem.tag) != "page":
                    continue
                title, text = _page_children(elem)
                elem.clear()
                if title is None or text is None:
                    continue
                stats["pages"] += 1
                if stats["pages"] % 100000 == 0:
                    print(f"split: {title}, count={stats['pages']}")
                if title.startswith("Unsupported titles/") or title.startswith(SPLIT_NAMESPACE_PREFIXES):
                    stats["skipped_titles"] += 1
                    continue
                if ":" in title:
                    stats["colon_titles"] += 1
                    if len(stats["colon_title_samples"]) < 10:
                        stats["colon_title_samples"].append(title)
                for code, heading, section in _split_sections(text, languages):
                    record = {"title": title, "heading": heading, "text": section}
                    handles[code].write(json.dumps(record, ensure_ascii=False) + "\n")
                    stats["sections_written"][code] += 1
    finally:
        for handle in handles.values():
            handle.close()
    stats["sections_total"] = sum(stats["sections_written"].values())
    print(
        f"split: {stats['pages']:,} pages -> "
        + ", ".join(f"{code}={n:,}" for code, n in stats["sections_written"].items())
        + f" ({stats['sections_total']:,} sections; skipped_titles={stats['skipped_titles']}"
        + (f", colon_titles={stats['colon_titles']} e.g. {stats['colon_title_samples']}" if stats["colon_titles"] else "")
        + ")"
    )
    return stats


def _insert_word_entry(
    conn: sqlite3.Connection,
    ctx: dict,
    lemma: str,
    pos: str,
    definitions: list[str],
) -> int | None:
    """Insert one word + its senses; the shared helper for the text parsers.

    Returns the word id, or None when the lemma is empty/overlong (the
    same 45-char guard ingest_kaikki applies). freq_rank comes from the
    staged context's freq_fn, so a wordfreq-less staged build degrades
    exactly like the legacy build (sentinel ranks, finalize refuses).
    """
    lemma = _nfc((lemma or "").strip())
    if not lemma or len(lemma) > 45:
        return None
    pos = (pos or "other").strip().lower()
    cur = conn.cursor()
    cur.execute(
        """INSERT OR IGNORE INTO words
           (lemma, lemma_lower, pos, freq_rank)
           VALUES (?, ?, ?, ?)""",
        (lemma, lemma.lower(), pos, ctx["freq_fn"](lemma.lower())),
    )
    cur.execute("SELECT id FROM words WHERE lemma_lower = ? AND pos = ?", (lemma.lower(), pos))
    row = cur.fetchone()
    if row is None:
        return None
    word_id = row[0]
    staged_ids = ctx["lemma_to_ids"].setdefault(lemma.lower(), [])
    if word_id not in staged_ids:
        staged_ids.append(word_id)
    # A word can arrive from several inputs (e.g. Kaikki + a split
    # Wiktionary section): continue sense_order past the senses already
    # stored instead of restarting at 0 and colliding with them.
    existing = cur.execute(
        "SELECT MAX(sense_order) FROM senses WHERE word_id = ?", (word_id,)
    ).fetchone()[0]
    order = 0 if existing is None else existing + 1
    for definition in definitions:
        definition = (definition or "").strip()
        if not definition:
            continue
        cur.execute(
            "INSERT INTO senses (word_id, sense_order, definition) VALUES (?, ?, ?)",
            (word_id, order, definition),
        )
        order += 1
    return word_id


def _read_text_lines(path: Path, charset: str):
    """Yield (lineno, line) of a text input, decoded strict (SW-l5 style).

    A line that does not decode raises UnicodeDecodeError naming the
    file — a corrupt input must fail the stage, never be silently
    skipped the way errors="ignore" would.
    """
    with open(path, "rb") as fh:
        for lineno, raw in enumerate(fh, start=1):
            try:
                line = raw.decode(charset)
            except UnicodeDecodeError as exc:
                raise ValueError(f"{path}: undecodable line {lineno}: {exc}") from exc
            yield lineno, line


def parse_kaikki_input(conn, path, source, ctx, *, charset="utf-8", page_limit=-1, **_kw) -> dict:
    """kaikki_jsonl — the existing ingest_kaikki, wrapped as a staged input.

    Kaikki dumps are UTF-8 JSONL by definition, so charset is accepted
    and ignored (documented, not silently honoured for a format that
    cannot vary). Returns the ingest stats; the source entry count is
    stats["words"].
    """
    _lemma_to_ids, stats = ingest_kaikki(
        conn, Path(path), ctx["freq_fn"],
        page_limit=page_limit, dead_letter=ctx.get("dead_letter"),
    )
    for lemma, ids in _lemma_to_ids.items():
        ctx["lemma_to_ids"].setdefault(lemma, []).extend(ids)
    source.entries = stats["words"]
    return stats


def parse_tab_separated(conn, path, source, ctx, *, charset="utf-8", page_limit=-1, flip_columns=False, **_kw) -> dict:
    """tab_separated — DictFileParser TAB analog: lemma \\t definition.

    Three columns (lemma \\t pos \\t definition) are also accepted, with
    pos defaulting to "other" for two-column lines. flip_columns swaps
    the first two fields, as DictFileParser's flipColumns does. Blank
    lines and lines starting with "#" are skipped; a line with no tab is
    counted in dropped_malformed, not guessed at.
    """
    _begin_immediate(conn)
    stats = {"lines": 0, "entries": 0, "dropped_malformed": 0, "dropped_lemma": 0}
    dead_letter = ctx.get("dead_letter")
    for _lineno, raw_line in _read_text_lines(Path(path), charset):
        line = raw_line.rstrip("\n")
        if stats["lines"] >= page_limit >= 0:
            break
        stats["lines"] += 1
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        fields = line.split("\t")
        if len(fields) < 2:
            stats["dropped_malformed"] += 1
            if dead_letter is not None:
                dead_letter.record(
                    source=Path(path).name, lineno=_lineno,
                    cause="malformed_line_no_tab", payload=line,
                )
            continue
        if len(fields) >= 3:
            lemma, pos, definition = fields[0], fields[1], "\t".join(fields[2:])
        else:
            lemma, pos, definition = fields[0], "other", fields[1]
        if flip_columns:
            lemma, definition = definition, lemma
        word_id = _insert_word_entry(conn, ctx, lemma, pos, [definition])
        if word_id is None:
            stats["dropped_lemma"] += 1
            if dead_letter is not None:
                dead_letter.record(
                    source=Path(path).name, lineno=_lineno,
                    cause="lemma_empty_or_too_long", payload=lemma.strip(),
                )
        else:
            stats["entries"] += 1
    conn.commit()
    source.entries = stats["entries"]
    return stats


def parse_chemnitz(conn, path, source, ctx, *, charset="utf-8", page_limit=-1, flip_columns=False, **_kw) -> dict:
    """chemnitz — DictFileParser DOUBLE_COLON/PIPE analog.

    Lines look like ``lemma :: translation1 | translation2`` (the
    dict.cc/Chemnitz shape DictionaryBuilder feeds with the chemnitz
    format): the left side is the headword, each ``|``-separated right
    side becomes one sense. flip_columns swaps the sides. Lines without
    "::" are counted in dropped_malformed.
    """
    _begin_immediate(conn)
    stats = {"lines": 0, "entries": 0, "dropped_malformed": 0, "dropped_lemma": 0}
    dead_letter = ctx.get("dead_letter")
    for _lineno, raw_line in _read_text_lines(Path(path), charset):
        line = raw_line.rstrip("\n")
        if stats["lines"] >= page_limit >= 0:
            break
        stats["lines"] += 1
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        if "::" not in line:
            stats["dropped_malformed"] += 1
            if dead_letter is not None:
                dead_letter.record(
                    source=Path(path).name, lineno=_lineno,
                    cause="malformed_line_no_separator", payload=line,
                )
            continue
        left, right = line.split("::", 1)
        if flip_columns:
            left, right = right, left
        definitions = [seg.strip() for seg in right.split("|")]
        word_id = _insert_word_entry(conn, ctx, left, "other", definitions)
        if word_id is None:
            stats["dropped_lemma"] += 1
            if dead_letter is not None:
                dead_letter.record(
                    source=Path(path).name, lineno=_lineno,
                    cause="lemma_empty_or_too_long", payload=left.strip(),
                )
        else:
            stats["entries"] += 1
    conn.commit()
    source.entries = stats["entries"]
    return stats


#: Whole-section entries keep at most this much of the section text as the
#: stored definition. Sections are raw wikitext; the cap keeps one huge
#: section from bloating the senses table while the full text stays in
#: the .data file for any later, markup-aware pass.
WIKTIONARY_SPLIT_DEFINITION_CHARS = 2000


def parse_wiktionary_split(conn, path, source, ctx, *, charset="utf-8", page_limit=-1, **_kw) -> dict:
    """wiktionary_split — the splitter's .data output, one entry per section.

    The WholeSectionToHtmlParser role: a whole Wiktionary language
    section becomes one entry, headword = page title, definition = the
    section's first non-empty paragraph (raw wikitext, capped — no
    markup stripping is attempted; that is a later pass's job, and
    inventing a cleaned gloss here would be worse than storing the raw
    paragraph). Subsection headings inside the section (lines starting
    with "=") are skipped when picking the paragraph, so a section that
    opens with "===Etymology 1===" yields its gloss, not the heading.
    Titles containing ":" are namespace pages the splitter kept (it only
    warns about them); they are not lemmas and are dropped here. A
    malformed JSONL line raises ValueError naming the file and line,
    like ingest_kaikki does.
    """
    _begin_immediate(conn)
    stats = {"lines": 0, "entries": 0, "dropped_empty": 0, "dropped_lemma": 0, "dropped_namespace": 0}
    for lineno, raw_line in _read_text_lines(Path(path), charset):
        line = raw_line.strip()
        if stats["lines"] >= page_limit >= 0:
            break
        stats["lines"] += 1
        if not line:
            continue
        try:
            record = json.loads(line)
        except json.JSONDecodeError as exc:
            raise ValueError(f"{path}: invalid JSON on line {lineno}: {exc}") from exc
        title = (record.get("title") or "").strip()
        if ":" in title:
            stats["dropped_namespace"] += 1
            continue
        text = (record.get("text") or "")
        paragraph = next(
            (para.strip() for para in text.split("\n")
             if para.strip() and not para.strip().startswith("=")),
            "",
        )
        if not paragraph:
            stats["dropped_empty"] += 1
            continue
        word_id = _insert_word_entry(
            conn, ctx, title, "other",
            [paragraph[:WIKTIONARY_SPLIT_DEFINITION_CHARS]],
        )
        if word_id is None:
            stats["dropped_lemma"] += 1
        else:
            stats["entries"] += 1
    conn.commit()
    source.entries = stats["entries"]
    return stats


#: Pluggable input formats for the staged builder (DictionaryBuilder's
#: format switch, as a registry instead of a switch statement — a new
#: format is one entry here plus a parse_* function, no CLI change).
INPUT_PARSERS = {
    "kaikki_jsonl": parse_kaikki_input,
    "tab_separated": parse_tab_separated,
    "chemnitz": parse_chemnitz,
    "wiktionary_split": parse_wiktionary_split,
}


@dataclass
class StagedInput:
    """One --inputN of the staged build: file + name + format + options."""

    path: Path
    name: str
    format: str
    charset: str = "utf-8"
    page_limit: int = -1
    flip_columns: bool = False


#: LC-M4 / LC-P4: license terms of the lexicon data sources, keyed by the
#: source name the provenance writers record. Written into the artifact
#: as ``etl_license:<name>`` db_meta rows (plain strings, not JSON — the
#: value IS the license identifier), so a shipped lexicon.db answers
#: "under what terms may this data be used" without the build log.
#: Keep in sync with THIRD_PARTY_LICENSES.md §5. wordfreq's Zipf ranks
#: are not a named input here (they arrive via the freq function, not an
#: input file); their CC BY-SA 4.0 terms live in THIRD_PARTY_LICENSES.md
#: §5 and in etl/requirements.txt.
SOURCE_LICENSES: dict[str, str] = {
    "kaikki": "CC BY-SA 4.0 + GFDL 1.3",
    "cmudict": "BSD-2-Clause",
    "oewn": "CC-BY 4.0",
}


def record_source_licenses(
    conn: sqlite3.Connection,
    names: list[str],
) -> None:
    """LC-M4 / LC-P4: write ``etl_license:<name>`` rows for known sources.

    Called by both provenance writers (record_entry_sources for the
    staged build, record_input_provenance for the legacy build) so the
    license rows land whichever builder produced the artifact. A name
    with no entry in SOURCE_LICENSES gets no row and a loud warning on
    stdout — a new source must be mapped before its terms are recorded,
    but an unmapped name never fails the build (the staged names are
    operator-supplied --inputN names).
    """
    cur = conn.cursor()
    _begin_immediate(conn)
    unknown = [name for name in names if name not in SOURCE_LICENSES]
    for name in names:
        license_text = SOURCE_LICENSES.get(name)
        if license_text is None:
            continue
        cur.execute(
            "INSERT OR REPLACE INTO db_meta VALUES (?, ?)",
            (f"etl_license:{name}", license_text),
        )
    conn.commit()
    if unknown:
        print(
            "provenance: no license recorded for "
            + ", ".join(unknown)
            + " — add to SOURCE_LICENSES in build_lexicon.py (LC-M4)"
        )


def record_entry_sources(
    conn: sqlite3.Connection,
    sources: list[EntrySource],
    stoplists: dict[str, frozenset[str]],
    with_oewn: bool = False,
) -> None:
    """Persist per-source provenance in the output (EntrySource analog).

    DictionaryPC persists (name, numEntries) per input inside the
    .quickdic file. The staged pipeline writes the same pair — plus
    format and file basename — as db_meta rows, so a shipped lexicon.db
    answers "which inputs built me, and how much did each contribute"
    without the build log. db_meta is the existing key/value table, so
    no schema change is needed (schema.sql untouched; the fingerprint
    gate only pins columns, not rows). Stoplists in use are recorded
    the same way, with their token counts.
    """
    cur = conn.cursor()
    _begin_immediate(conn)
    cur.execute(
        "INSERT OR REPLACE INTO db_meta VALUES ('etl_sources', ?)",
        (json.dumps([s.name for s in sources]),),
    )
    for source in sources:
        cur.execute(
            "INSERT OR REPLACE INTO db_meta VALUES (?, ?)",
            (
                f"etl_source:{source.name}",
                json.dumps({
                    "format": source.format,
                    "entries": source.entries,
                    "file": Path(source.input_file).name,
                }),
            ),
        )
    for lang, tokens in sorted(stoplists.items()):
        cur.execute(
            "INSERT OR REPLACE INTO db_meta VALUES (?, ?)",
            (f"etl_stoplist:{lang}", json.dumps({"tokens": len(tokens)})),
        )
    conn.commit()
    # LC-M4 / LC-P4: per-source license rows. OEWN edges are ingested
    # via the with_oewn flag, not an --inputN source, so it is not in
    # `sources` — add it explicitly when the edges were ingested.
    record_source_licenses(
        conn,
        [s.name for s in sources] + (["oewn"] if with_oewn else []),
    )
    print(
        "provenance: "
        + ", ".join(f"{s.name}={s.entries:,} ({s.format})" for s in sources)
    )


def _sha256_file(path: Path) -> str:
    """Stream a file's SHA-256 (no whole-file read)."""
    import hashlib

    digest = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def verify_input_manifest(manifest_path: Path, inputs: dict[str, Path]) -> dict[str, str]:
    """LC-M5: verify pinned input hashes before a build ingests anything.

    The manifest is JSON: {"kaikki": {"sha256": "<hex>"}, "cmudict":
    {"sha256": "<hex>"}}. A missing entry means "unpinned, record what
    was used"; a present entry must match the file on disk or the build
    fails here, before a byte is ingested. Returns the verified pins
    (name -> sha256) for the provenance record.
    """
    manifest = json.loads(Path(manifest_path).read_text(encoding="utf-8"))
    verified: dict[str, str] = {}
    for name, path in inputs.items():
        pin = (manifest.get(name) or {}).get("sha256")
        if not pin:
            continue
        actual = _sha256_file(path)
        if actual != pin.lower():
            raise ValueError(
                f"input manifest mismatch for {name} ({path}): "
                f"expected sha256 {pin}, got {actual} — refusing to build "
                f"from an unpinned input"
            )
        verified[name] = actual
        print(f"manifest: {name} sha256 verified ({path.name})")
    return verified


def record_input_provenance(
    conn: sqlite3.Connection,
    inputs: list[tuple[str, Path]],
    pinned: dict[str, str] | None = None,
    extra: dict[str, str] | None = None,
) -> None:
    """OE-M4 / LC-M5: record the legacy build's inputs in the artifact.

    The staged pipeline already persists per-source provenance
    (record_entry_sources); the legacy kaikki/cmudict build wrote only
    built_at/schema_version/word_count, so a shipped lexicon.db could
    not answer which inputs built it. Each input gets a db_meta row
    `etl_source:<name>` with its file basename, byte size, and pinned
    SHA-256 when a manifest verified one; `etl_sources` lists the names
    in build order. `extra` carries non-file inputs the same way
    (e.g. the OEWN release "oewn:2024" — the third input, already
    pinned by name).
    """
    pinned = pinned or {}
    cur = conn.cursor()
    _begin_immediate(conn)
    names = [name for name, _ in inputs] + list((extra or {}).keys())
    cur.execute(
        "INSERT OR REPLACE INTO db_meta VALUES ('etl_sources', ?)",
        (json.dumps(names),),
    )
    for name, path in inputs:
        record: dict[str, object] = {
            "file": Path(path).name,
            "bytes": Path(path).stat().st_size if Path(path).exists() else None,
        }
        if name in pinned:
            record["sha256"] = pinned[name]
        cur.execute(
            "INSERT OR REPLACE INTO db_meta VALUES (?, ?)",
            (f"etl_source:{name}", json.dumps(record)),
        )
    for name, value in (extra or {}).items():
        cur.execute(
            "INSERT OR REPLACE INTO db_meta VALUES (?, ?)",
            (f"etl_source:{name}", json.dumps({"version": value})),
        )
    conn.commit()
    # LC-M4 / LC-P4: per-source license rows for the legacy inputs
    # (kaikki, cmudict, plus oewn via `extra`).
    record_source_licenses(conn, names)
    print(
        "provenance: "
        + ", ".join(f"{name}={Path(path).name}" for name, path in inputs)
        + (f", oewn={extra['oewn']}" if extra and "oewn" in extra else "")
    )


def _peak_rss_mb() -> float | None:
    """DP-m4: peak resident set size of this process in MiB, or None.

    Printed at the end of every build so the in-memory cost of the
    ingest accumulators (lemma_to_ids, the per-stage flush buffers) is
    visible in the build log without --profile; --profile's tracemalloc
    report stays the detailed view.
    """
    try:
        import resource

        return resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024.0
    except Exception:
        return None


def _print_peak_rss() -> None:
    peak = _peak_rss_mb()
    if peak is not None:
        print(f"peak RSS: {peak:.1f} MB")


def _write_sha256_manifest(out_path: Path) -> Path:
    """KG-M6 / KG-P7: write the SHA-256 release manifest for a built artifact.

    The manifest sits next to the artifact as ``<out>.sha256`` in
    ``sha256sum`` format (``<hex>  <basename>``), so it verifies with
    ``sha256sum -c``. It covers the promoted artifact only: call after
    the atomic ``os.replace``, never for the ``.tmp`` build file. No
    consumer verifies it yet — push_lexicon's quick_check is the
    follow-up reader; the writer existing is what this row closes.
    """
    manifest_path = out_path.with_name(out_path.name + ".sha256")
    digest = _sha256_file(out_path)
    manifest_path.write_text(f"{digest}  {out_path.name}\n", encoding="utf-8")
    print(f"manifest: wrote {manifest_path.name} ({digest[:12]}...)")
    return manifest_path


#: FTS5-indexed text is tokenized the same way queries.reverse_search
#: splits a query, so the sanity signal counts what the index counts.
TOKEN_RE = re.compile(r"[a-z0-9][a-z0-9'-]*")


def most_common_tokens(
    conn: sqlite3.Connection,
    stoplist: frozenset[str] = frozenset(),
    limit: int = 50,
) -> list[tuple[str, int]]:
    """Count tokens across lemmas + sense definitions, stoplist-filtered.

    IndexBuilder.build()'s sanity signal, adapted: QuickDic counts
    indexed tokens per token-row; LexiForge counts the tokens FTS5
    indexes (lemmas + sense definitions). Single-character tokens are
    noise ("a", "I", "s" from possessives) and are dropped; ties break
    by token ascending so the output is deterministic across runs.
    """
    counts: Counter = Counter()
    cur = conn.cursor()
    for (lemma,) in cur.execute("SELECT lemma_lower FROM words"):
        for token in TOKEN_RE.findall(lemma.lower()):
            if len(token) > 1 and token not in stoplist:
                counts[token] += 1
    for (definition,) in cur.execute("SELECT definition FROM senses"):
        for token in TOKEN_RE.findall(definition.lower()):
            if len(token) > 1 and token not in stoplist:
                counts[token] += 1
    return sorted(counts.items(), key=lambda kv: (-kv[1], kv[0]))[:limit]


def print_most_common_tokens(tokens: list[tuple[str, int]]) -> None:
    """Print the top-50 token sanity signal (IndexBuilder.build() analog)."""
    print("Most common tokens:")
    for token, count in tokens:
        print(f"  {token} ({count})")


def _resolve_freq_fn(allow_no_wordfreq: bool):
    """Shared wordfreq resolution for the legacy and staged entry points.

    Factored out of main() unchanged: without wordfreq the build fails
    closed unless --allow-no-wordfreq is passed, in which case every
    rank becomes the sentinel and finalize_db() still refuses to ship
    the database (see check_rank_distribution).
    """
    try:
        from wordfreq import zipf_frequency

        return lambda w: int((8.0 - zipf_frequency(w, "en")) * 10000)
    except ImportError:
        if not allow_no_wordfreq:
            print(
                "error: wordfreq is not installed; every freq_rank would "
                "default to 999999 and the mobile-slim cut would be arbitrary. "
                "Install it (pip install -r etl/requirements.txt) or re-run "
                "with --allow-no-wordfreq to proceed anyway (finalize_db() "
                "will still refuse to finalize this database).",
                file=sys.stderr,
            )
            raise SystemExit(1)
        print(
            "warning: wordfreq is not installed and --allow-no-wordfreq was "
            "passed; all freq_rank values will default to 999999 and "
            "finalize_db() will refuse to finalize this database",
            file=sys.stderr,
        )
        return lambda w: SENTINEL_FREQ_RANK


def run_staged_build(
    *,
    schema: Path,
    out: Path,
    inputs: list[StagedInput],
    stoplists: dict[str, frozenset[str]] | None = None,
    freq_fn=None,
    with_oewn: bool = False,
    mobile_slim: bool = False,
    keep_words: tuple[str, ...] = (),
    split_dump: Path | None = None,
    split_out_dir: Path | None = None,
    split_languages: dict[str, str] | None = None,
    min_syllable_coverage_pct: float | None = 85.0,
) -> dict:
    """Run the staged build end to end; returns a report dict.

    Stages, in order: (1) optional dump split; (2) each --inputN through
    its registered parser, in numeric order; (3) optional OEWN edges;
    (4) optional mobile slim; (5) finalize_db (FTS5 rebuild, indexes,
    integrity + rank gates); (6) provenance rows in db_meta; (7) the
    top-50 token sanity print. Output is atomic (DP-P1): the build goes
    to ``<out>.tmp`` and is renamed into place only after finalize
    passes, so a failed build leaves the previous good artifact alone.
    """
    stoplists = stoplists or {}
    if freq_fn is None:
        freq_fn = _resolve_freq_fn(allow_no_wordfreq=False)
    if not inputs:
        raise ValueError("staged build needs at least one --inputN (see --help)")
    if split_dump is not None:
        split_wiktionary_dump(
            split_dump, split_out_dir or out.parent / "split",
            split_languages or {"en": SPLIT_LANG_NAMES["en"]},
        )

    build_path = out.with_name(out.name + ".tmp")
    if build_path.exists():
        build_path.unlink()
    # KG-M7: dead-letter file next to the artifact; initialized before
    # the try so the failure path can always close/unlink it.
    dead_letter_path = out.with_name(out.name + ".dead-letter.jsonl")
    dead_letter: DeadLetter | None = None
    conn: sqlite3.Connection | None = None
    try:
        conn = sqlite3.connect(build_path)
        # SQ-m7: synchronous=OFF + journal_mode=MEMORY is safe ONLY on this
        # connection, because it builds a .tmp file promoted by atomic
        # os.replace only after finalize_db() (which resets journal_mode to
        # DELETE and runs the KG-P3 integrity gate) passes — a crash leaves
        # a torn .tmp that the next build unlinks, never a torn shipped
        # artifact. Do not copy these PRAGMAs onto a connection that writes
        # the release path directly (build_seed_db.py and slim_from_full.py
        # build .tmp + replace for the same reason).
        conn.executescript("PRAGMA synchronous = OFF; PRAGMA journal_mode = MEMORY; PRAGMA temp_store = MEMORY;")
        conn.executescript(Path(schema).read_text(encoding="utf-8"))

        timings: dict[str, float] = {}
        dead_letter = DeadLetter(dead_letter_path)
        ctx: dict = {"lemma_to_ids": {}, "freq_fn": freq_fn, "dead_letter": dead_letter}
        sources: list[EntrySource] = []
        for staged in inputs:
            parser = INPUT_PARSERS.get(staged.format)
            if parser is None:
                raise ValueError(
                    f"unknown input format for {staged.name}: {staged.format!r} "
                    f"(known: {', '.join(sorted(INPUT_PARSERS))})"
                )
            source = EntrySource(
                name=staged.name, format=staged.format,
                input_file=str(staged.path),
            )
            stats = timed_stage(
                timings, f"input:{staged.name}",
                lambda p=parser, s=staged, src=source: p(
                    conn, s.path, src, ctx,
                    charset=s.charset, page_limit=s.page_limit,
                    flip_columns=s.flip_columns,
                ),
            )
            sources.append(source)
            print(f"input {staged.name} ({staged.format}): {stats}")
        if with_oewn:
            timed_stage(timings, "ingest_oewn", lambda: ingest_oewn(conn, ctx["lemma_to_ids"]))
        if mobile_slim:
            timed_stage(
                timings, "apply_mobile_slim",
                lambda: apply_mobile_slim(conn, extra_words=tuple(keep_words)),
            )
        timed_stage(timings, "finalize_db", lambda: finalize_db(conn, min_syllable_coverage_pct))
        if mobile_slim:
            # DP-m5: the slim_from_full.py derivation stamps db_meta
            # profile='mobile-slim'; the staged --mobile-slim build must
            # stamp the same row, or the two slim paths ship DBs that
            # differ in db_meta. Written here, after finalize_db, next to
            # the provenance rows (which also land post-finalize, and
            # whose commit below covers this row) and before the atomic
            # promote — the artifact is still only promoted after every
            # row is in place.
            conn.execute("INSERT OR REPLACE INTO db_meta VALUES ('profile', 'mobile-slim')")
        record_entry_sources(conn, sources, stoplists, with_oewn=with_oewn)
        all_stoplist = frozenset().union(*stoplists.values()) if stoplists else frozenset()
        top_tokens = most_common_tokens(conn, all_stoplist)
        print_most_common_tokens(top_tokens)
        print(f"stage total: {sum(timings.values()):.2f}s")
        _print_peak_rss()
        word_count = conn.execute("SELECT COUNT(*) FROM words").fetchone()[0]
        conn.close()
        dead_letter.close()
        if dead_letter.counts:
            print(f"dead-letter: {dead_letter.counts} -> {dead_letter_path}")
    except BaseException:
        if dead_letter is not None:
            try:
                dead_letter.close()
            except Exception:
                pass
        # Windows cannot unlink a DB held by an open connection (WinError 32);
        # close before removing the partial build.
        if conn is not None:
            try:
                conn.close()
            except Exception:
                pass
        dead_letter_path.unlink(missing_ok=True)
        build_path.unlink(missing_ok=True)
        raise
    os.replace(build_path, out)
    _write_sha256_manifest(out)
    print(f"Built {out} ({out.stat().st_size / (1024 * 1024):.1f} MB)")
    return {
        "sources": [
            {"name": s.name, "format": s.format, "entries": s.entries}
            for s in sources
        ],
        "top_tokens": top_tokens,
        "word_count": word_count,
    }


def _parse_split_langs(spec: str) -> dict[str, str]:
    """Parse --split-langs "en,de,fr" or "en:English,xx:Custom.*".

    A bare code uses SPLIT_LANG_NAMES; "code:pattern" uses the pattern
    verbatim (regex, case-insensitive). Unknown bare codes are rejected
    instead of guessed at.
    """
    languages: dict[str, str] = {}
    for item in spec.split(","):
        item = item.strip()
        if not item:
            continue
        if ":" in item:
            code, pattern = item.split(":", 1)
            languages[code.strip()] = pattern.strip()
        elif item in SPLIT_LANG_NAMES:
            languages[item] = SPLIT_LANG_NAMES[item]
        else:
            raise ValueError(
                f"unknown --split-langs code {item!r} (known: "
                f"{', '.join(sorted(SPLIT_LANG_NAMES))}); use 'code:pattern' for a custom language"
            )
    if not languages:
        raise ValueError("--split-langs needs at least one language")
    return languages


def staged_main(argv=None):
    """CLI entry point for the staged pipeline: `build_lexicon.py staged ...`."""
    parser = argparse.ArgumentParser(
        description="Staged Wiktionary ETL (Q1): dump -> split -> per-input build",
        epilog="Input formats: " + ", ".join(sorted(INPUT_PARSERS)) + ". "
        "Each --inputN takes --inputNName (required), --inputNFormat, "
        "--inputNCharset (default utf-8), --inputNPageLimit (default -1, "
        "no limit), --inputNFlipColumns. Stoplists: repeat --stoplist "
        "lang:path (plain text, one token per line).",
    )
    parser.add_argument("--schema", type=Path, default=Path("schema.sql"))
    parser.add_argument("--out", type=Path, default=Path("lexicon.db"))
    parser.add_argument("--dump", type=Path, default=None,
                        help="Wiktionary XML dump to split first (stage 1); "
                        ".bz2/.xz/.gz/plain")
    parser.add_argument("--split-out-dir", type=Path, default=None,
                        help="Where stage 1 writes <lang>.data (default: <out-dir>/split)")
    parser.add_argument("--split-langs", default="en",
                        help='Languages to split, e.g. "en,de" or "en:English,xx:Custom.*" (default: en)')
    for i in range(MAX_STAGED_INPUTS):
        parser.add_argument(f"--input{i}", type=Path, default=None)
        parser.add_argument(f"--input{i}Name", default=None)
        parser.add_argument(f"--input{i}Format", default=None)
        parser.add_argument(f"--input{i}Charset", default="utf-8")
        parser.add_argument(f"--input{i}PageLimit", type=int, default=-1)
        parser.add_argument(f"--input{i}FlipColumns", action="store_true")
    parser.add_argument("--stoplist", action="append", default=[],
                        metavar="LANG:PATH",
                        help="Per-language stoplist file (repeatable)")
    parser.add_argument("--with-oewn", action="store_true",
                        help="Run the Open English WordNet edge stage after inputs")
    parser.add_argument("--mobile-slim", action="store_true",
                        help="Keep only active English lemmas + all grounded links")
    parser.add_argument("--keep-word", action="append", default=[],
                        help="Extra lemma to retain in --mobile-slim (repeatable)")
    parser.add_argument("--allow-no-wordfreq", action="store_true",
                        help="Proceed without wordfreq (all freq_rank values "
                        "become 999999; finalize_db() still refuses to "
                        "finalize such a database)")
    parser.add_argument("--min-syllable-coverage", type=float, default=85.0,
                        help="DP-m3: refuse to finalize when syllable_text "
                        "covers less than this percent of words with "
                        "phonetics (default 85.0; 0 disables the gate)")
    args = parser.parse_args(argv)

    inputs: list[StagedInput] = []
    for i in range(MAX_STAGED_INPUTS):
        path = getattr(args, f"input{i}")
        if path is None:
            continue
        name = getattr(args, f"input{i}Name")
        if not name:
            parser.error(f"--input{i} needs --input{i}Name (human-readable source name)")
        fmt = getattr(args, f"input{i}Format")
        if not fmt:
            parser.error(f"--input{i} needs --input{i}Format")
        inputs.append(StagedInput(
            path=path, name=name, format=fmt,
            charset=getattr(args, f"input{i}Charset"),
            page_limit=getattr(args, f"input{i}PageLimit"),
            flip_columns=getattr(args, f"input{i}FlipColumns"),
        ))

    stoplists: dict[str, frozenset[str]] = {}
    for spec in args.stoplist:
        if ":" not in spec:
            parser.error(f"--stoplist needs LANG:PATH, got {spec!r}")
        lang, stoplist_path = spec.split(":", 1)
        lang = lang.strip()
        if not lang or not stoplist_path.strip():
            parser.error(f"--stoplist needs LANG:PATH, got {spec!r}")
        stoplists[lang] = load_stoplist(Path(stoplist_path.strip()))

    freq_fn = _resolve_freq_fn(args.allow_no_wordfreq)
    run_staged_build(
        schema=args.schema,
        out=args.out,
        inputs=inputs,
        stoplists=stoplists,
        freq_fn=freq_fn,
        with_oewn=args.with_oewn,
        mobile_slim=args.mobile_slim,
        keep_words=tuple(args.keep_word),
        split_dump=args.dump,
        split_out_dir=args.split_out_dir,
        split_languages=_parse_split_langs(args.split_langs) if args.dump else None,
        min_syllable_coverage_pct=(
            None if args.min_syllable_coverage <= 0 else args.min_syllable_coverage
        ),
    )


def main():
    parser = argparse.ArgumentParser(description="Build Sovereign LexiForge lexicon.db")
    parser.add_argument("--kaikki", type=Path, required=True)
    parser.add_argument("--cmudict", type=Path, required=True)
    parser.add_argument("--schema", type=Path, default=Path("schema.sql"))
    parser.add_argument("--out", type=Path, default=Path("lexicon.db"))
    parser.add_argument("--skip-oewn", action="store_true", help="Skip Open English WordNet stage")
    parser.add_argument("--mobile-slim", action="store_true", help="Keep only active English lemmas + all grounded links")
    parser.add_argument("--keep-word", action="append", default=[], help="Extra lemma to retain in --mobile-slim (repeatable)")
    parser.add_argument(
        "--profile", action="store_true",
        help="Run the build under cProfile + tracemalloc and print the "
        "top-25 cumulative profile and top-10 allocations at the end. "
        "The artifact is identical to an unprofiled run.",
    )
    parser.add_argument(
        "--allow-no-wordfreq", action="store_true",
        help="Proceed without wordfreq (all freq_rank values become 999999). "
        "Debug aid only: check_rank_distribution() in finalize_db() still "
        "refuses to finalize such a database, so this flag can never ship a "
        "degraded lexicon.",
    )
    parser.add_argument(
        "--min-syllable-coverage", type=float, default=85.0,
        help="DP-m3: refuse to finalize when syllable_text covers less "
        "than this percent of words with phonetics (default 85.0; 0 "
        "disables the gate)",
    )
    parser.add_argument(
        "--input-manifest", type=Path, default=None,
        help="LC-M5: JSON file pinning input SHA-256 hashes, e.g. "
        '{"kaikki": {"sha256": "<hex>"}, "cmudict": {"sha256": "<hex>"}}; '
        "a mismatch fails the build before ingest",
    )
    args = parser.parse_args()

    # Q1: wordfreq resolution is shared with the staged entry point.
    freq_fn = _resolve_freq_fn(args.allow_no_wordfreq)

    if args.profile:
        _, report = run_with_profile(lambda: build(args, freq_fn))
        print(report)
    else:
        build(args, freq_fn)


def build(args, freq_fn) -> None:
    """The build itself (main() minus arg parsing and --profile wiring)."""
    # DP-P1/DP-M2: build to a temp file and rename into place only after the
    # finalize gate (KG-P3 integrity_check) passes. A killed build leaves the
    # previous good artifact untouched; the old unconditional unlink() here
    # used to destroy it before a single byte was written. The temp file is
    # removed on any failure, including a gate failure.
    build_path = args.out.with_name(args.out.name + ".tmp")
    if build_path.exists():
        build_path.unlink()
    # KG-M7: the dead-letter file lives next to the artifact
    # (<out>.dead-letter.jsonl); a failed build unlinks the .tmp DB
    # and the dead-letter dies with it, so a stale file can never be
    # mistaken for the current build's drops. Initialized before the
    # try so the failure path can always close/unlink it.
    dead_letter_path = args.out.with_name(args.out.name + ".dead-letter.jsonl")
    dead_letter: DeadLetter | None = None
    conn: sqlite3.Connection | None = None
    try:
        # LC-M5: verify pinned input hashes before ingesting anything.
        pinned: dict[str, str] = {}
        if getattr(args, "input_manifest", None):
            pinned = verify_input_manifest(
                args.input_manifest,
                {"kaikki": args.kaikki, "cmudict": args.cmudict},
            )
        conn = sqlite3.connect(build_path)
        # SQ-m7: synchronous=OFF + journal_mode=MEMORY is safe ONLY on this
        # connection, because it builds a .tmp file promoted by atomic
        # os.replace only after finalize_db() (which resets journal_mode to
        # DELETE and runs the KG-P3 integrity gate) passes — a crash leaves
        # a torn .tmp that the next build unlinks, never a torn shipped
        # artifact. Do not copy these PRAGMAs onto a connection that writes
        # the release path directly (build_seed_db.py and slim_from_full.py
        # build .tmp + replace for the same reason).
        conn.executescript("PRAGMA synchronous = OFF; PRAGMA journal_mode = MEMORY; PRAGMA temp_store = MEMORY;")
        conn.executescript(args.schema.read_text(encoding="utf-8"))

        timings: dict[str, float] = {}
        dead_letter = DeadLetter(dead_letter_path)
        lemma_to_ids, _kaikki_stats = timed_stage(
            timings, "ingest_kaikki",
            lambda: ingest_kaikki(conn, args.kaikki, freq_fn, dead_letter=dead_letter),
        )
        timed_stage(timings, "ingest_cmudict", lambda: ingest_cmudict(conn, args.cmudict, lemma_to_ids))
        if not args.skip_oewn:
            timed_stage(timings, "ingest_oewn", lambda: ingest_oewn(conn, lemma_to_ids))
        if args.mobile_slim:
            timed_stage(
                timings, "apply_mobile_slim",
                lambda: apply_mobile_slim(conn, extra_words=tuple(args.keep_word)),
            )
        timed_stage(
            timings, "finalize_db",
            lambda: finalize_db(
                conn,
                None if args.min_syllable_coverage <= 0 else args.min_syllable_coverage,
            ),
        )
        if args.mobile_slim:
            # DP-m5 (same as run_staged_build above): the slim_from_full.py
            # derivation stamps db_meta profile='mobile-slim'; this legacy
            # build path — the one fetch_and_build_full.py drives — must
            # stamp the same row, or the two slim paths ship DBs that
            # differ in db_meta. Written here, after finalize_db, next to
            # the provenance rows (whose commit below covers this row) and
            # before the atomic promote.
            conn.execute("INSERT OR REPLACE INTO db_meta VALUES ('profile', 'mobile-slim')")
        # OE-M4 / LC-M5: record which inputs built this artifact (the
        # staged pipeline already does this; the legacy build did not).
        record_input_provenance(
            conn,
            [("kaikki", args.kaikki), ("cmudict", args.cmudict)],
            pinned=pinned,
            extra={} if args.skip_oewn else {"oewn": "oewn:2024"},
        )
        print(f"stage total: {sum(timings.values()):.2f}s")
        _print_peak_rss()
        conn.close()
        dead_letter.close()
        if dead_letter.counts:
            print(f"dead-letter: {dead_letter.counts} -> {dead_letter_path}")
    except BaseException:
        if dead_letter is not None:
            try:
                dead_letter.close()
            except Exception:
                pass
        # Windows cannot unlink a DB held by an open connection (WinError 32);
        # close before removing the partial build.
        if conn is not None:
            try:
                conn.close()
            except Exception:
                pass
        dead_letter_path.unlink(missing_ok=True)
        build_path.unlink(missing_ok=True)
        raise
    os.replace(build_path, args.out)
    _write_sha256_manifest(args.out)
    print(f"Built {args.out} ({args.out.stat().st_size / (1024 * 1024):.1f} MB)")


if __name__ == "__main__":
    # Q1: `build_lexicon.py staged ...` runs the staged pipeline; every
    # other invocation is the legacy kaikki/cmudict build (including the
    # fetch_and_build_full.py driver, which shells out with legacy flags).
    if len(sys.argv) > 1 and sys.argv[1] == "staged":
        staged_main(sys.argv[2:])
    else:
        main()
