#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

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

SQLITE_MAGIC = b"SQLite format 3\x00"
EXPECTED_JOURNAL_MODE = "delete"


def require_delete_journal_mode(path: Path) -> str:
    """Fail loudly unless `path` is a valid SQLite DB in DELETE journal mode.

    `shutil.copyfile` copies only the main DB file: a WAL-mode database
    keeps uncheckpointed data in its `-wal` sidecar, which would be left
    behind, so the copy would silently lose data. The lexicon asset stays
    DELETE-mode, read-only, by deliberate decision (wave-2 Spec 8 / m22,
    audit m24) — the mode is asserted here, never changed. Returns the
    journal mode (`"delete"`).

    The mode is read from the file header (bytes 18-19, the documented
    file-format read/write versions: 1 = rollback/DELETE, 2 = WAL) rather
    than via `PRAGMA journal_mode`, because opening a WAL database — even
    read-only — creates `-wal`/`-shm` sidecars next to it, the very files
    this guard protects against dropping.
    """
    path = Path(path)
    with path.open("rb") as handle:
        header = handle.read(20)
    if header[: len(SQLITE_MAGIC)] != SQLITE_MAGIC:
        raise SystemExit(f"Not a SQLite database: {path}")
    if len(header) < 20:
        raise SystemExit(f"Truncated SQLite header: {path}")
    versions = header[18:20]
    if versions == b"\x02\x02":
        raise SystemExit(
            f"Refusing to copy {path}: journal_mode is 'wal', expected "
            f"'{EXPECTED_JOURNAL_MODE}' — copying only the main file would "
            "silently drop uncheckpointed -wal data"
        )
    if versions != b"\x01\x01":
        raise SystemExit(
            f"Refusing to copy {path}: unknown journal-mode bytes {versions!r} "
            f"(expected rollback/DELETE)"
        )
    wal_sidecar = path.with_name(path.name + "-wal")
    if wal_sidecar.exists():
        raise SystemExit(
            f"Refusing to copy {path}: unexpected {wal_sidecar.name} sidecar — "
            "a DELETE-mode database has no -wal file, so this copy would "
            "silently drop uncheckpointed data"
        )
    return EXPECTED_JOURNAL_MODE


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--full", type=Path, default=HERE / "lexicon.db")
    parser.add_argument("--out", type=Path, default=HERE / "lexicon_slim.db")
    parser.add_argument(
        "--keep-word", action="append", default=[],
        help="Extra lemma to retain (repeatable)",
    )
    args = parser.parse_args()

    # m24: copyfile() copies only the main file, so the source must be
    # DELETE-mode (and have no -wal sidecar) or the slim DB silently loses
    # uncheckpointed data. Fail before copying, not after.
    # DP-P1/DP-M2: copy to a temp file and rename into place only after
    # finalize_db (with the KG-P3 integrity gate) passes, so a killed or
    # failed slim derivation never replaces the previous good slim artifact.
    require_delete_journal_mode(args.full)
    tmp_db = args.out.with_name(args.out.name + ".tmp")
    if tmp_db.exists():
        tmp_db.unlink()
    conn: sqlite3.Connection | None = None
    try:
        shutil.copyfile(args.full, tmp_db)
        # SQ-m6: autocommit connection — every write rides an explicit
        # transaction (apply_mobile_slim opens BEGIN IMMEDIATE up front;
        # finalize_db commits its own phases). The default
        # isolation_level="" would leave the whole derivation riding one
        # implicit transaction with no explicit boundary.
        conn = sqlite3.connect(tmp_db, isolation_level=None)
        apply_mobile_slim(conn, extra_words=tuple(args.keep_word))
        finalize_db(conn)
        conn.execute("INSERT OR REPLACE INTO db_meta VALUES ('profile', 'mobile-slim')")
        conn.commit()
        conn.close()
        tmp_db.replace(args.out)
    except BaseException:
        # Windows cannot unlink a DB held by an open connection (WinError 32);
        # close before removing the partial derivation.
        if conn is not None:
            try:
                conn.close()
            except Exception:
                pass
        tmp_db.unlink(missing_ok=True)
        raise

    gz = Path(str(args.out) + ".gz")
    # SW-l1: write to a temp file and rename, so an interrupted run never
    # truncates/destroys the previous good release artifact in place.
    # DP-P1: re-read the temp file (gzip CRC/end-of-stream check) before the
    # rename, so a truncated gzip can never be promoted to the release path.
    gz_tmp = Path(str(gz) + ".tmp")
    try:
        with args.out.open("rb") as source, gzip.open(gz_tmp, "wb", compresslevel=6) as target:
            shutil.copyfileobj(source, target, length=1024 * 1024)
        with gzip.open(gz_tmp, "rb") as check:
            while check.read(1024 * 1024):
                pass
        gz_tmp.replace(gz)
    except BaseException:
        gz_tmp.unlink(missing_ok=True)
        raise

    conn = sqlite3.connect(args.out)
    print(f"slim DB: {args.out.stat().st_size / 1e6:.1f} MB (gzipped {gz.stat().st_size / 1e6:.1f} MB)")
    print(f"words: {conn.execute('SELECT COUNT(*) FROM words').fetchone()[0]:,}")
    conn.close()


if __name__ == "__main__":
    main()
