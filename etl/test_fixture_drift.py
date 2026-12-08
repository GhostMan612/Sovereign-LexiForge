#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Pin the JVM lexicon fixtures to ``etl/schema.sql`` (audit #5, S7 / qa-m1).

The Kotlin ``LexiconRepository*Test`` fixtures (plus the Dossier fixture) are
hand-copied ``CREATE TABLE`` strings that drifted from production: every one
still carried ``freq_rank INTEGER NOT NULL DEFAULT 999999`` after
``etl/schema.sql`` moved to ``DEFAULT 80000`` (SW-L3), all were missing the
table-level constraints (``UNIQUE(lemma_lower, pos)`` on ``words``, the
``PRIMARY KEY``s on the edge/morpheme tables, ``UNIQUE`` on
``etymology_nodes``/``morphemes``, ``REFERENCES`` on the FK columns, the
``era_label DEFAULT 'Historical'``), ``pie_roots`` was absent from
Dedupe/Boundary/BulkLookup, and ``etymology_nodes``/``etymology_edges`` were
absent from the Dossier fixture — so a fixture could pass while production
rejected the same rows, and vice versa. The production validation gate
(``REQUIRED_TABLES``, ``validateLexicon``) could not catch it because the
fixtures never matched the shipped shape.

Why pytest, not a JVM test: same reason as ``test_schema_fingerprint.py`` —
the JVM unit tests cannot read ``etl/schema.sql`` at test time (it lives
outside the Android module), while a pytest test can read both files
directly. The Kotlin side is parsed, not imported, so this test needs no
Android toolchain.

What it checks, per fixture file:

1. The fixture's table set equals the production table set (plain tables
   plus the ``lexicon_fts`` virtual table) — a missing table is drift.
2. Each fixture table's normalized DDL equals the production DDL for that
   table — columns in order, types, ``NOT NULL``, ``DEFAULT`` values,
   ``REFERENCES``, and table-level ``PRIMARY KEY``/``UNIQUE`` constraints.

Normalization lowercases SQL keywords (never the contents of single-quoted
literals, so ``DEFAULT 'Historical'`` keeps its case) and collapses
whitespace, so formatting differences between the one-line Kotlin strings
and the commented multi-line ``schema.sql`` do not fail the test. Only
``CREATE TABLE``/``CREATE VIRTUAL TABLE`` string literals are extracted
from the Kotlin files, so the ``FingerprintTest`` mutation variants — built
with ``removeSuffix``/``replace`` on ``defaultWordsDdl``, not literals —
are not mistaken for fixtures.

Out of scope, deliberately: the ETL Python fixtures
(``test_rhyme_keys.py``, ``test_benchmarks.py``, ``test_build_profile.py``)
are minimal by design for pure-function tests (rhyme keys, plan gates) and
do not model the shipped DB; the shipped-DB golden SHA pin (qa-m7) is
OE-D5-gated — the OE-P1 rebuild changes the released asset SHA, Glenn's
call before rebuilding — so it is not pinned here either.
"""

import re
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCHEMA_SQL = REPO_ROOT / "etl" / "schema.sql"
LEXICON_TEST_DIR = (
    REPO_ROOT
    / "android"
    / "app"
    / "src"
    / "test"
    / "java"
    / "com"
    / "sovereign"
    / "lexiforge"
    / "data"
    / "lexicon"
)
DOSSIER_TEST = (
    REPO_ROOT
    / "android"
    / "app"
    / "src"
    / "test"
    / "java"
    / "com"
    / "sovereign"
    / "lexiforge"
    / "ui"
    / "dossier"
    / "DossierViewModelTest.kt"
)

# Every Kotlin file whose fixture must model the shipped lexicon exactly.
FIXTURE_FILES = [
    LEXICON_TEST_DIR / "LexiconRepositoryDedupeTest.kt",
    LEXICON_TEST_DIR / "LexiconRepositoryBoundaryTest.kt",
    LEXICON_TEST_DIR / "LexiconRepositoryBulkLookupTest.kt",
    LEXICON_TEST_DIR / "LexiconRepositoryBundledAssetTest.kt",
    LEXICON_TEST_DIR / "LexiconRepositoryValidationTest.kt",
    LEXICON_TEST_DIR / "LexiconRepositoryFingerprintTest.kt",
    LEXICON_TEST_DIR / "LexiconRepositoryQuarantineTest.kt",
    LEXICON_TEST_DIR / "LexiconDownloadManagerTest.kt",
    DOSSIER_TEST,
]


def strip_sql_comments(sql_text: str) -> str:
    """Remove ``--`` comments, keeping ``--`` inside single-quoted literals."""
    kept = []
    for line in sql_text.splitlines():
        out = []
        in_quote = False
        i = 0
        while i < len(line):
            ch = line[i]
            if ch == "'":
                in_quote = not in_quote
                out.append(ch)
                i += 1
            elif ch == "-" and line[i : i + 2] == "--" and not in_quote:
                break
            else:
                out.append(ch)
                i += 1
        kept.append("".join(out))
    return "\n".join(kept)


def lower_outside_quotes(text: str) -> str:
    """Lowercase everything except single-quoted literal contents."""
    parts = re.split(r"('(?:[^']|'')*')", text)
    return "".join(p if p.startswith("'") else p.lower() for p in parts)


def normalize_ddl(body: str) -> tuple[str, ...]:
    """Normalize a CREATE TABLE body to an ordered tuple of items.

    Splits on top-level commas only (parentheses depth 0), so
    ``PRIMARY KEY (a, b)`` stays one item. Each item is whitespace-collapsed
    with spaces around punctuation removed, so formatting cannot drift.
    """
    body = lower_outside_quotes(" ".join(body.split()))
    items = []
    depth = 0
    current = []
    for ch in body:
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        if ch == "," and depth == 0:
            items.append("".join(current).strip())
            current = []
        else:
            current.append(ch)
    tail = "".join(current).strip()
    if tail:
        items.append(tail)
    normalized = []
    for item in items:
        item = re.sub(r"\s+", " ", item)
        item = item.replace("( ", "(").replace(" )", ")").replace(" ,", ",")
        normalized.append(item)
    return tuple(normalized)


def normalize_using(clause: str) -> str:
    """Normalize an ``USING fts5(...)`` clause the way table bodies are."""
    text = lower_outside_quotes(" ".join(clause.split()))
    return text.replace("( ", "(").replace(" )", ")").replace(" ,", ",")


def parse_schema(sql_text: str) -> dict[str, tuple[str, ...]]:
    """Parse ``etl/schema.sql`` into ``{table: normalized DDL items}``.

    Plain tables map to their normalized body items; the ``lexicon_fts``
    virtual table maps to its normalized ``USING fts5(...)`` clause.
    """
    clean = strip_sql_comments(sql_text)
    tables: dict[str, tuple[str, ...]] = {}
    for match in re.finditer(
        r"CREATE TABLE (\w+) \((.*?)\)\s*;", clean, re.DOTALL
    ):
        tables[match.group(1)] = normalize_ddl(match.group(2))
    for match in re.finditer(
        r"CREATE VIRTUAL TABLE (\w+) USING (fts5\(.*?\))\s*;", clean, re.DOTALL
    ):
        tables[match.group(1)] = ("using " + normalize_using(match.group(2)),)
    return tables


def extract_kotlin_string_runs(kotlin_text: str) -> list[str]:
    """Join adjacent Kotlin string literals into their concatenated values.

    Handles the fixture shapes in-tree: a single literal inside
    ``st.execute("...")``, the multi-line ``+`` concatenation of
    ``defaultWordsDdl``, and the plain literals of the ``listOf`` DDL block
    in ``LexiconDownloadManagerTest``. Escaped quotes inside a literal are
    unescaped; nothing else in these files needs unescaping.
    """
    # Re-scan with spans: a run is a maximal sequence of literals joined by
    # '+' (allowing whitespace/newlines around the operator).
    runs: list[str] = []
    spans = [
        (m.start(), m.end(), m.group(1))
        for m in re.finditer(r'"((?:[^"\\]|\\.)*)"', kotlin_text)
    ]
    i = 0
    while i < len(spans):
        start, end, value = spans[i]
        joined = [value.replace('\\"', '"').replace("\\\\", "\\")]
        j = i
        while j + 1 < len(spans):
            gap = kotlin_text[spans[j][1] : spans[j + 1][0]]
            if re.fullmatch(r"\s*\+\s*", gap):
                nxt = spans[j + 1][2].replace('\\"', '"').replace("\\\\", "\\")
                joined.append(nxt)
                j += 1
            else:
                break
        runs.append("".join(joined))
        i = j + 1
    return runs


def parse_fixture(kotlin_text: str) -> dict[str, tuple[str, ...]]:
    """Extract the fixture DDL from one Kotlin test file.

    Only ``CREATE TABLE`` / ``CREATE VIRTUAL TABLE`` literal runs count, so
    DDL built by mutation in a test (``FingerprintTest``'s ``replace`` /
    ``removeSuffix`` variants) is not treated as a fixture.
    """
    tables: dict[str, tuple[str, ...]] = {}
    for run in extract_kotlin_string_runs(kotlin_text):
        text = run.strip().rstrip(";")
        plain = re.match(r"CREATE TABLE (\w+) \((.*)\)$", text, re.DOTALL)
        if plain:
            tables[plain.group(1)] = normalize_ddl(plain.group(2))
            continue
        virtual = re.match(
            r"CREATE VIRTUAL TABLE (\w+) USING (fts5\(.*\))$", text, re.DOTALL
        )
        if virtual:
            tables[virtual.group(1)] = (
                "using " + normalize_using(virtual.group(2)),
            )
    return tables


def test_fixtures_match_production_schema():
    production = parse_schema(SCHEMA_SQL.read_text(encoding="utf-8"))
    assert production, "etl/schema.sql parsed to zero tables"
    for fixture_file in FIXTURE_FILES:
        assert fixture_file.exists(), f"fixture file missing: {fixture_file}"
        fixture = parse_fixture(fixture_file.read_text(encoding="utf-8"))
        missing = sorted(set(production) - set(fixture))
        extra = sorted(set(fixture) - set(production))
        assert not missing, (
            f"{fixture_file.name}: fixture is missing tables from "
            f"etl/schema.sql: {missing} — add them so the fixture models "
            f"the shipped DB"
        )
        assert not extra, (
            f"{fixture_file.name}: fixture has tables not in "
            f"etl/schema.sql: {extra} — remove them or update schema.sql"
        )
        for table in sorted(production):
            assert fixture[table] == production[table], (
                f"{fixture_file.name}: fixture DDL for `{table}` drifted from "
                f"etl/schema.sql.\n  fixture:    {fixture[table]}\n"
                f"  production: {production[table]}\n  Copy the production "
                f"definition into the fixture (or change schema.sql and the "
                f"fixture together)."
            )
