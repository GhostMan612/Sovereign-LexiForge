#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""
One-command full offline lexicon pipeline.

Downloads the latest open corpora into etl/raw/ (gitignored), compiles the full
lexicon.db with build_lexicon.py, gzips it for release, runs the verification
harness on five probe words, and prints size/row counts.
"""
import argparse
import gzip
import hashlib
import os
import shutil
import sqlite3
import sys
import urllib.request
from pathlib import Path

from subprocess_util import main_with_timeout_exit, minimal_env, run_checked

HERE = Path(__file__).resolve().parent
RAW = HERE / "raw"
DB = HERE / "lexicon.db"
GZ = HERE / "lexicon.db.gz"

# MB-P3 wall-clock bounds for the child processes (seconds). The build
# is multi-hour by design, so its bound is generous (6 h) — it exists
# to reap a hung build, not to rush a slow one. The probe is a quick
# smoke check; pip/wn downloads get 15 minutes each.
PROBE_TIMEOUT_S = 300
PIP_TIMEOUT_S = 900
WN_TIMEOUT_S = 900
BUILD_TIMEOUT_S = 21600

SOURCES = {
    "kaikki.org-dictionary-English.jsonl.gz":
        "https://kaikki.org/dictionary/English/kaikki.org-dictionary-English.jsonl.gz",
    "cmudict.dict":
        "https://raw.githubusercontent.com/cmusphinx/cmudict/master/cmudict.dict",
}
# OE-m8: the fetcher used to send bare urlopen() requests with no
# User-Agent — the default "Python-urllib/3.x" identifies nothing and
# some mirrors rate-limit or block it. Same value as
# HttpClients.USER_AGENT on the Android side.
FETCH_USER_AGENT = "Sovereign-LexiForge-ETL/0.2.0-alpha"
PROBE_WORDS = ["vigilant", "melancholy", "petrichor", "cordial", "nostalgia"]


def sqlite_versions(conn: sqlite3.Connection) -> tuple[str, str]:
    """DP-m9: which SQLite is executing queries here — the runtime
    library version (SELECT sqlite_version()) and the Python module's
    linked version. They agree in CPython (the module links the
    runtime library); a mismatch would mean the probe queries run
    against a different SQLite than the module reports."""
    runtime = conn.execute("SELECT sqlite_version()").fetchone()[0]
    return runtime, sqlite3.sqlite_version


def download(name: str, url: str) -> Path:
    target = RAW / name
    receipt = target.with_name(target.name + ".sha256")
    if target.exists() and target.stat().st_size > 0 and receipt.exists():
        with target.open("rb") as cached:
            digest = hashlib.file_digest(cached, "sha256").hexdigest()
        if digest == receipt.read_text(encoding="ascii").strip():
            print(f"reusing verified {target.name} ({target.stat().st_size / 1e6:.1f} MB)")
            return target
    print(f"downloading {name} from {url} ...", flush=True)
    target.parent.mkdir(parents=True, exist_ok=True)
    partial = target.with_name(target.name + ".part")
    try:
        request = urllib.request.Request(url, headers={"User-Agent": FETCH_USER_AGENT})
        with urllib.request.urlopen(request, timeout=120) as response, partial.open("wb") as out:
            total = int(response.headers.get("Content-Length") or 0)
            done = 0
            digest = hashlib.sha256()
            while True:
                chunk = response.read(1024 * 1024)
                if not chunk:
                    break
                out.write(chunk)
                digest.update(chunk)
                done += len(chunk)
                if total:
                    print(f"\r  {done / total * 100:5.1f}% ({done / 1e6:.0f}/{total / 1e6:.0f} MB)", end="", flush=True)
            if not done or (total and done != total):
                raise IOError(f"Incomplete download: {done} bytes, expected {total}")
        # Validate gzip CRC/end-of-stream before promoting compressed corpora.
        if name.endswith(".gz"):
            with gzip.open(partial, "rb") as source:
                while source.read(1024 * 1024):
                    pass
        partial.replace(target)
        receipt.write_text(digest.hexdigest() + "\n", encoding="ascii")
    except BaseException:
        partial.unlink(missing_ok=True)
        raise
    print()
    return target


def gzip_db() -> None:
    # SW-l1: write to a temp file and rename, so an interrupted run never
    # truncates/destroys the previous good release artifact in place.
    # DP-P1: re-read the temp file (gzip CRC/end-of-stream check) before the
    # rename, so a truncated gzip can never be promoted to the release path.
    print(f"gzipping {DB.name} ...", flush=True)
    tmp = GZ.with_name(GZ.name + ".tmp")
    try:
        with DB.open("rb") as source, gzip.open(tmp, "wb", compresslevel=6) as target:
            shutil.copyfileobj(source, target, length=1024 * 1024)
        with gzip.open(tmp, "rb") as check:
            while check.read(1024 * 1024):
                pass
        os.replace(tmp, GZ)
    except BaseException:
        tmp.unlink(missing_ok=True)
        raise


def report() -> None:
    if not DB.exists():
        print(f"error: lexicon database not found at {DB}", file=sys.stderr)
        raise SystemExit(1)
    conn = sqlite3.connect(DB.resolve().as_uri() + "?mode=ro", uri=True)
    print("\nDatabase summary:")
    print(f"  path: {DB}")
    runtime_version, module_version = sqlite_versions(conn)
    print(f"  sqlite: runtime {runtime_version} (python sqlite3 {module_version})")
    archive = f"{GZ.stat().st_size / 1e6:.1f} MB" if GZ.exists() else "not present"
    print(f"  size: {DB.stat().st_size / 1e6:.1f} MB (gzipped {archive})")
    failed = False
    for table in ("words", "senses", "phonetics", "ontology_edges", "etymology_nodes",
                  "etymology_edges", "pie_roots", "morphemes", "word_morphemes", "doublet_pairs", "lexicon_fts"):
        try:
            count = conn.execute(f"SELECT COUNT(*) FROM {table}").fetchone()[0]
            print(f"  {table:18s} {count:>9,}")
        except sqlite3.Error as error:
            failed = True
            print(f"  {table:18s} ERROR: {error}")
    for key, value in conn.execute("SELECT key, value FROM db_meta"):
        print(f"  meta.{key:14s} {value}")
    try:
        from build_lexicon import syllable_coverage

        cov = syllable_coverage(conn)
        print(
            f"  syllable_text: {cov['with_text_and_phonetics']:,}/{cov['with_phonetics']:,} "
            f"of words with phonetics ({cov['pct_of_phonetic']:.1f}%; "
            f"inconsistent part counts: {cov['inconsistent_part_counts']:,})"
        )
    except ImportError:
        pass
    conn.close()

    for word in PROBE_WORDS:
        print(f"\nverifying '{word}':", flush=True)
        # MB-P3: bounded, process-group-reaped, minimal-env probe. The
        # full operator environment is no longer passed through — only
        # the allow-list plus PYTHONIOENCODING.
        result = run_checked(
            [sys.executable, str(HERE / "queries.py"), "--db", str(DB), "--word", word],
            timeout_s=PROBE_TIMEOUT_S, cwd=HERE, capture_output=True, text=True,
            encoding="utf-8", errors="replace",
            env=minimal_env(extra={"PYTHONIOENCODING": "utf-8"}),
        )
        print(result.stdout.strip() or "(no output)")
        if result.returncode:
            failed = True
            print(result.stderr.strip(), file=sys.stderr)
    if failed:
        raise SystemExit(1)


def main() -> None:
    parser = argparse.ArgumentParser(description="Fetch corpora and build the full lexicon.db")
    parser.add_argument("--skip-download", action="store_true")
    parser.add_argument("--skip-oewn", action="store_true")
    parser.add_argument("--verify-only", action="store_true", help="Report an existing lexicon.db without rebuilding")
    # DP-M4: build_lexicon.py has verified --input-manifest since B02,
    # but this fetcher never passed one through — a fetched build
    # ingested whatever the mirrors served, pinned by nothing. The
    # manifest is JSON {"kaikki": {"sha256": ...}, "cmudict": {...}};
    # the build verifies it before ingesting a byte (and records the
    # verified pins as etl_source:* provenance rows).
    parser.add_argument("--input-manifest", type=Path, default=None,
                        help="JSON input-manifest to verify corpora against before building")
    args = parser.parse_args()

    if args.verify_only:
        report()
        return

    RAW.mkdir(parents=True, exist_ok=True)
    if not args.skip_download:
        kaikki = download("kaikki.org-dictionary-English.jsonl.gz", SOURCES["kaikki.org-dictionary-English.jsonl.gz"])
        cmu = download("cmudict.dict", SOURCES["cmudict.dict"])
        if not args.skip_oewn:
            print("installing/updating Open English WordNet (oewn:2024) ...", flush=True)
            run_checked([sys.executable, "-m", "pip", "install", "-q", "-r", str(HERE / "requirements.txt")],
                        timeout_s=PIP_TIMEOUT_S, check=True)
            run_checked([sys.executable, "-m", "wn", "download", "oewn:2024"],
                        timeout_s=WN_TIMEOUT_S, check=True)
    else:
        kaikki = RAW / "kaikki.org-dictionary-English.jsonl.gz"
        cmu = RAW / "cmudict.dict"

    print("compiling full lexicon.db ...", flush=True)
    command = [
        sys.executable, str(HERE / "build_lexicon.py"),
        "--kaikki", str(kaikki),
        "--cmudict", str(cmu),
        "--schema", str(HERE / "schema.sql"),
        "--out", str(DB),
    ]
    if args.skip_oewn:
        command.append("--skip-oewn")
    if args.input_manifest is not None:
        command += ["--input-manifest", str(args.input_manifest)]
    run_checked(command, timeout_s=BUILD_TIMEOUT_S, cwd=HERE, check=True)
    # DP-P1/DP-M1: verify (report: counts, probe words, and the finalize
    # integrity gate inside the build) BEFORE any .gz exists. A failed
    # verification must not leave a release candidate behind.
    report()
    gzip_db()


if __name__ == "__main__":
    raise SystemExit(main_with_timeout_exit(main))
