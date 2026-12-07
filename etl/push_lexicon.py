#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Sideload a lexicon.db into a debuggable LexiForge install via adb run-as.

The DB is staged in /data/local/tmp (owner-only, mode 0600 — SW-l2) and
copied into the app with a shell redirect, which avoids Android's
scoped-storage restrictions on /sdcard.

Validation (audit m24): the DB used to be adb-copied with zero checks, so a
truncated push or a WAL-mode file would land silently and only fail later
inside the app. This script now validates twice:

* before pushing, locally: the file must be a valid SQLite DB in DELETE
  journal mode (the .bak rollback in LexiconRepository.replaceDatabase()
  moves only the main file, so a WAL-mode DB would silently lose its
  uncheckpointed -wal data) and must pass a read-only PRAGMA quick_check;
* after the on-device copy: the installed file's size and SHA-256 must match
  the local file exactly, and a read-only PRAGMA quick_check is run on the
  device when the sqlite3 CLI is present.

Size and hash mismatches (and a failing quick_check) are hard errors. The
two on-device tools (sha256sum, sqlite3) are not present on every Android
build; when one is absent the script prints an explicit WARNING and carries
on with the checks that did run — it never silently skips validation.
"""
import argparse
import hashlib
import re
import sqlite3
import subprocess
import sys
from pathlib import Path

from slim_from_full import require_delete_journal_mode
from subprocess_util import main_with_timeout_exit, run_checked

# MB-P3 wall-clock bound (seconds) per adb operation. A push of the
# multi-hundred-MB asset over USB is the long pole; 10 minutes covers
# it with margin, and a hung adb is reaped with its process group
# instead of hanging the operator's terminal.
ADB_TIMEOUT_S = 600

HERE = Path(__file__).resolve().parent
DEFAULT_DB = HERE / "lexicon.db"

# SW-l2: the staged copy in /data/local/tmp must never be world-readable.
# `adb push` creates it world-readable by default, so the mode is tightened
# to owner-only (0600, shell UID) immediately after the push — and the copy
# into the app runs as a shell redirect (`run-as ... sh -c 'cat >
# files/lexicon.db' < staged`), because run-as (app UID) cannot read a 0600
# file owned by shell. The staged copy is removed after a successful
# install so no copy lingers in the world-readable /data/local/tmp dir.
# The package name is interpolated into that one `sh -c` string, so it is
# validated against a strict pattern first; anything else fails closed.
_PACKAGE_RE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$")


def install_staged_copy(run, package: str, staged: str) -> None:
    """Copy the staged DB into the app's filesDir without ever making it world-readable.

    `run` is the adb runner (same call signature as in main()). The staged
    file is owned by the shell UID, so run-as (app UID) cannot read it
    directly: the shell opens it (0600, owner shell) and redirects it into
    `run-as <package> sh -c 'cat > files/lexicon.db'`, which writes as the
    app UID. The installed file is then 0644 inside the app-private filesDir
    (unchanged — the directory itself is app-private).
    """
    if not _PACKAGE_RE.fullmatch(package):
        raise SystemExit(
            f"Refusing to interpolate unexpected package name into a shell command: {package!r}"
        )
    run("shell", "chmod", "600", staged)
    run(
        "shell",
        "sh",
        "-c",
        f"run-as {package} sh -c 'cat > files/lexicon.db' < {staged}",
    )
    run("shell", "run-as", package, "chmod", "644", "files/lexicon.db")


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with Path(path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def local_quick_check(path: Path) -> None:
    """Read-only PRAGMA quick_check of the local DB; hard-fails unless ok."""
    conn = sqlite3.connect(f"{Path(path).resolve().as_uri()}?mode=ro", uri=True)
    try:
        rows = conn.execute("PRAGMA quick_check").fetchall()
    finally:
        conn.close()
    if rows != [("ok",)]:
        raise SystemExit(f"Local database failed quick_check: {path}: {rows!r}")


def validate_local_db(path: Path) -> None:
    """Pre-push gate: DELETE journal mode (m24) + read-only quick_check."""
    require_delete_journal_mode(path)
    local_quick_check(path)


def parse_stat_size(output: str) -> int | None:
    """Parse `stat -c %s` output (a single integer), or None if unparseable."""
    text = output.strip()
    return int(text) if text.isdigit() else None


def parse_ls_size(output: str) -> int | None:
    """Parse the size field (5th column) of an `ls -l` line, or None."""
    parts = output.split()
    if len(parts) >= 5 and parts[4].isdigit():
        return int(parts[4])
    return None


def parse_sha256sum(output: str) -> str | None:
    """Parse the hex digest from `sha256sum <file>` output, or None."""
    parts = output.split()
    if parts and len(parts[0]) == 64 and all(c in "0123456789abcdef" for c in parts[0].lower()):
        return parts[0].lower()
    return None


def validate_on_device(run, package: str, local_size: int, local_sha256: str) -> None:
    """Validate the DB installed at files/lexicon.db against the local file.

    `run` is the adb runner (same call signature as in main()). Size and
    SHA-256 mismatches are hard errors. When sha256sum or sqlite3 is absent
    on the device, an explicit WARNING is printed and validation continues
    with the checks that could run — never a silent skip.
    """
    remote = "files/lexicon.db"

    size = None
    stat = run("shell", "run-as", package, "stat", "-c", "%s", remote, check=False)
    if stat.returncode == 0:
        size = parse_stat_size(stat.stdout)
    if size is None:
        listing = run("shell", "run-as", package, "ls", "-l", remote)
        size = parse_ls_size(listing.stdout)
    if size is None:
        raise SystemExit(
            "Could not determine on-device size of files/lexicon.db "
            "(neither stat nor ls -l gave a size); refusing to trust the push"
        )
    if size != local_size:
        raise SystemExit(
            f"Pushed lexicon size mismatch: device has {size} bytes, "
            f"local file has {local_size} bytes"
        )

    digest = run("shell", "run-as", package, "sha256sum", remote, check=False)
    device_sha = parse_sha256sum(digest.stdout) if digest.returncode == 0 else None
    if device_sha is None:
        print(
            "WARNING: sha256sum is not available on this device; "
            "on-device validation is size-only (size matched) and the "
            "content hash was NOT verified",
            file=sys.stderr,
        )
    elif device_sha != local_sha256:
        raise SystemExit(
            f"Pushed lexicon SHA-256 mismatch: device has {device_sha}, "
            f"local file has {local_sha256}"
        )

    check = run("shell", "run-as", package, "sqlite3", remote, "PRAGMA quick_check;", check=False)
    if check.returncode != 0 or not check.stdout.strip():
        print(
            "WARNING: sqlite3 is not available on this device; "
            "on-device PRAGMA quick_check was NOT run (size"
            + (" and SHA-256" if device_sha is not None else "")
            + " matched)",
            file=sys.stderr,
        )
    elif check.stdout.strip() != "ok":
        raise SystemExit(
            f"On-device quick_check failed for files/lexicon.db: {check.stdout.strip()!r}"
        )

    verified = f"{size} bytes"
    verified += f", sha256 {device_sha}" if device_sha is not None else ", sha256 unverified (tool absent)"
    verified += ", quick_check ok" if check.stdout.strip() == "ok" else ", quick_check not run (tool absent)"
    print(f"validated on device: {verified}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Push lexicon.db into the app's filesDir")
    parser.add_argument("--db", type=Path, default=DEFAULT_DB)
    parser.add_argument("--serial", default="ZT4222BMWN")
    parser.add_argument("--package", default="com.sovereign.lexiforge")
    parser.add_argument("--reuse-device-copy", action="store_true", help="Skip adb push if already staged on device")
    args = parser.parse_args()

    if not args.db.exists():
        raise SystemExit(f"Missing database: {args.db}")
    # m24: refuse a WAL-mode or corrupt DB before it ever reaches the device.
    validate_local_db(args.db)
    local_size = args.db.stat().st_size
    local_sha256 = sha256_of(args.db)
    print(f"local DB validated: {local_size} bytes, sha256 {local_sha256}")
    adb = ["adb", "-s", args.serial]
    package = args.package
    staged = "/data/local/tmp/lexicon.db"

    def run(*command: str, check: bool = True) -> subprocess.CompletedProcess:
        # MB-P3: every adb invocation is bounded and process-group
        # reaped; the adb child runs with the minimal environment.
        return run_checked([*adb, *command], timeout_s=ADB_TIMEOUT_S,
                           check=check, text=True, capture_output=True)

    print(f"stopping {package} ...")
    run("shell", "am", "force-stop", package)
    if not args.reuse_device_copy:
        # SW-l2: pre-create the staged file owner-only so that, if `adb
        # push` preserves an existing file's mode, the copy is never
        # world-readable even during the transfer. Whether push preserves
        # the mode is unverified on-device; install_staged_copy() chmods
        # 0600 again right after the push either way.
        run("shell", "touch", staged)
        run("shell", "chmod", "600", staged)
        print(f"pushing {args.db.stat().st_size / 1e6:.1f} MB to {staged} ...", flush=True)
        run("push", str(args.db), staged)
    else:
        print(f"reusing {staged}")
    install_staged_copy(run, package, staged)
    # m24: the staged file is re-validated against the local file after the
    # copy, so a truncated push (or a stale --reuse-device-copy) fails here
    # instead of inside the app.
    validate_on_device(run, package, local_size, local_sha256)
    # SW-l2: no staged copy lingers in /data/local/tmp after a successful install.
    run("shell", "rm", "-f", staged)
    print("launching app ...")
    run("shell", "am", "start", "-n", f"{package}/.MainActivity")
    print("done")


if __name__ == "__main__":
    raise SystemExit(main_with_timeout_exit(main))
