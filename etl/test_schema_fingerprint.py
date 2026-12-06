#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Pin the Android column fingerprint to ``etl/schema.sql`` (SW-P3 / SW-K3).

``LexiconRepository.REQUIRED_COLUMNS`` is the runtime column fingerprint: the
app rejects a lexicon whose fingerprinted tables lack an expected column. The
fingerprint and the schema live in two different languages (Kotlin vs SQL) in
the same repo, and nothing enforced that they agree — so an ETL column change
that forgot the fingerprint would only surface as a startup failure on a
device (SW-K3). This gate asserts the fingerprint equals the columns parsed
from ``etl/schema.sql`` for every fingerprinted table, so drift fails CI
instead of installs.

Note the deliberate asymmetry: at *runtime* the fingerprint is a SUBSET check
(``expected ⊆ actual``) — an extra column is tolerated so a future ETL column
addition cannot brick installs. This *gate* is exact equality, so the
fingerprint must still move in the same PR as any schema change (see the
checklist comment on ``REQUIRED_COLUMNS`` — in particular OE-P7's
folded-lemma blocking-key column on ``words`` and any KG-P13 schema-v3
evolution). The gate is the enforcement; the subset check is the safety net.

Why pytest, not a JVM test: the JVM unit tests cannot read ``etl/schema.sql``
at test time (it lives outside the Android module), while a pytest test can
read both files directly. The Kotlin side is parsed, not imported, so this
test needs no Android toolchain.
"""

import re
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCHEMA_SQL = REPO_ROOT / "etl" / "schema.sql"
LEXICON_REPOSITORY = (
    REPO_ROOT
    / "android"
    / "app"
    / "src"
    / "main"
    / "java"
    / "com"
    / "sovereign"
    / "lexiforge"
    / "data"
    / "lexicon"
    / "LexiconRepository.kt"
)

# First tokens of lines inside a CREATE TABLE body that are table
# constraints, not columns.
CONSTRAINT_FIRST_TOKENS = {"PRIMARY", "UNIQUE", "FOREIGN", "CHECK", "CONSTRAINT"}


def parse_schema_columns(sql_text: str) -> dict[str, set[str]]:
    """Parse ``CREATE TABLE name (...)`` blocks into ``{table: {columns}}``.

    ``CREATE VIRTUAL TABLE`` (lexicon_fts) is not a plain table and is not
    fingerprinted, so it is skipped. Inline ``--`` comments are stripped.
    """
    tables: dict[str, set[str]] = {}
    pattern = re.compile(r"CREATE TABLE (\w+) \((.*?)\n\);", re.DOTALL)
    for match in pattern.finditer(sql_text):
        table, body = match.group(1), match.group(2)
        columns: set[str] = set()
        for raw_line in body.splitlines():
            line = raw_line.split("--", 1)[0].strip().rstrip(",")
            if not line:
                continue
            first_token = line.split(None, 1)[0].split("(")[0].strip("(),")
            if first_token.upper() in CONSTRAINT_FIRST_TOKENS:
                continue
            columns.add(first_token)
        tables[table] = columns
    return tables


def parse_required_columns(kotlin_text: str) -> dict[str, set[str]]:
    """Parse the ``REQUIRED_COLUMNS`` map out of LexiconRepository.kt."""
    fingerprint: dict[str, set[str]] = {}
    pattern = re.compile(r'"(\w+)"\s+to\s+setOf\((.*?)\)', re.DOTALL)
    for match in pattern.finditer(kotlin_text):
        table, body = match.group(1), match.group(2)
        fingerprint[table] = set(re.findall(r'"(\w+)"', body))
    return fingerprint


def test_fingerprint_tables_exist_in_schema():
    schema = parse_schema_columns(SCHEMA_SQL.read_text())
    fingerprint = parse_required_columns(LEXICON_REPOSITORY.read_text())
    assert fingerprint, "REQUIRED_COLUMNS parsed as empty — parser drift?"
    assert schema, "schema.sql parsed as empty — parser drift?"
    missing_tables = sorted(set(fingerprint) - set(schema))
    assert not missing_tables, (
        f"fingerprint names tables absent from etl/schema.sql: {missing_tables}"
    )


def test_fingerprint_columns_equal_schema_columns():
    schema = parse_schema_columns(SCHEMA_SQL.read_text())
    fingerprint = parse_required_columns(LEXICON_REPOSITORY.read_text())
    mismatches = []
    for table, expected in sorted(fingerprint.items()):
        actual = schema[table]
        if expected != actual:
            mismatches.append(
                f"{table}: fingerprint-only={sorted(expected - actual)} "
                f"schema-only={sorted(actual - expected)}"
            )
    assert not mismatches, (
        "REQUIRED_COLUMNS drifted from etl/schema.sql — move the fingerprint "
        "in the same PR as the schema change (SW-P3 checklist on "
        "REQUIRED_COLUMNS; OE-P7/KG-P13):\n" + "\n".join(mismatches)
    )
