#!/usr/bin/env python3
"""Per-table page counts for a lexicon DB (PF-2 / PF-m13).

Uses SQLite's ``dbstat`` virtual table to size the FTS5 duplication question
(m19): ``lexicon_fts`` is a content-storing FTS5 table, so its shadow tables
duplicate the ``words`` / ``senses`` text. Nobody had measured the duplication
until this tool; the number it prints is the input to the external-content
decision (KG-P11), not the decision itself.

Usage:
    python etl/report_dbstat.py --db <path-to-lexicon.db>

Opens read-only; never touches the shipped asset's bytes. Run it against the
shipped slim after a rebuild to get the real figure — the synthetic fixture
numbers are a smoke test only.
"""

import argparse
import sqlite3
from pathlib import Path

# FTS5 shadow tables of lexicon_fts; reported as one subtotal.
FTS_SHADOW_PREFIX = "lexicon_fts_"


def dbstat_report(conn: sqlite3.Connection) -> list[dict]:
    """One row per table: pages, payload bytes, unused bytes, page size."""
    page_size = conn.execute("PRAGMA page_size").fetchone()[0]
    rows = conn.execute(
        "SELECT name, COUNT(*) AS pages, SUM(payload) AS payload,"
        " SUM(unused) AS unused FROM dbstat GROUP BY name"
    ).fetchall()
    out = []
    for name, pages, payload, unused in rows:
        out.append(
            {
                "name": name,
                "pages": pages,
                "payload": payload or 0,
                "unused": unused or 0,
                "page_size": page_size,
            }
        )
    return sorted(out, key=lambda row: row["pages"], reverse=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--db", type=Path, required=True)
    args = parser.parse_args()
    conn = sqlite3.connect(f"file:{args.db}?mode=ro", uri=True)
    rows = dbstat_report(conn)
    page_size = rows[0]["page_size"] if rows else 4096
    total_pages = sum(row["pages"] for row in rows)
    print(f"dbstat: {args.db} (page_size={page_size}, total_pages={total_pages})")
    print(f"{'table':<28} {'pages':>7} {'payload MB':>10} {'unused MB':>10}")
    fts_pages = 0
    fts_payload = 0
    for row in rows:
        name = row["name"]
        if name.startswith(FTS_SHADOW_PREFIX) or name == "lexicon_fts":
            fts_pages += row["pages"]
            fts_payload += row["payload"]
            continue
        print(
            f"{name:<28} {row['pages']:>7} {row['payload'] / 1_048_576:>10.2f}"
            f" {row['unused'] / 1_048_576:>10.2f}"
        )
    print(
        f"{'lexicon_fts (shadow total)':<28} {fts_pages:>7}"
        f" {fts_payload / 1_048_576:>10.2f}"
    )
    print(
        "FTS5 shadow share of pages:"
        f" {100.0 * fts_pages / max(total_pages, 1):.1f}%"
    )
    conn.close()


if __name__ == "__main__":
    main()
