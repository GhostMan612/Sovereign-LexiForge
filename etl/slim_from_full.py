#!/usr/bin/env python3
"""Derive the --mobile-slim release DB from an existing full lexicon.db.

Uses the same filter and finalisation as `build_lexicon.py --mobile-slim`, but
skips re-parsing the 534 MB Kaikki corpus.
"""
import argparse
import gzip
import shutil
import sqlite3
from pathlib import Path

from build_lexicon import apply_mobile_slim, finalize_db

HERE = Path(__file__).resolve().parent


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--full", type=Path, default=HERE / "lexicon.db")
    parser.add_argument("--out", type=Path, default=HERE / "lexicon_slim.db")
    parser.add_argument(
        "--keep-word", action="append", default=[],
        help="Extra lemma to retain (repeatable)",
    )
    args = parser.parse_args()

    shutil.copyfile(args.full, args.out)
    conn = sqlite3.connect(args.out)
    apply_mobile_slim(conn, extra_words=tuple(args.keep_word))
    finalize_db(conn)
    conn.execute("INSERT OR REPLACE INTO db_meta VALUES ('profile', 'mobile-slim')")
    conn.commit()
    conn.close()

    gz = Path(str(args.out) + ".gz")
    with args.out.open("rb") as source, gzip.open(gz, "wb", compresslevel=6) as target:
        shutil.copyfileobj(source, target, length=1024 * 1024)

    conn = sqlite3.connect(args.out)
    print(f"slim DB: {args.out.stat().st_size / 1e6:.1f} MB (gzipped {gz.stat().st_size / 1e6:.1f} MB)")
    print(f"words: {conn.execute('SELECT COUNT(*) FROM words').fetchone()[0]:,}")
    conn.close()


if __name__ == "__main__":
    main()
