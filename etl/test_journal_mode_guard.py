# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Tests for the m24 journal-mode guards and push validation.

* `slim_from_full.require_delete_journal_mode` must accept a DELETE-mode
  DB and refuse a WAL-mode DB, a non-SQLite file, and a DB with a stray
  `-wal` sidecar (each of which `shutil.copyfile` would silently corrupt).
* `push_lexicon.validate_on_device` must fail loudly on size / SHA-256 /
  quick_check mismatches, and must print an explicit WARNING (not silently
  skip) when sha256sum or sqlite3 is absent on the device.
"""
import hashlib
import sqlite3
import subprocess
from pathlib import Path

import pytest

import push_lexicon
import slim_from_full


def make_db(path: Path, journal_mode: str | None = None) -> Path:
    # NB: PRAGMA journal_mode is a no-op inside an open transaction, so the
    # mode must be set before any write starts one.
    conn = sqlite3.connect(path)
    try:
        if journal_mode:
            conn.execute(f"PRAGMA journal_mode={journal_mode}")
        conn.execute("CREATE TABLE t (x TEXT)")
        conn.execute("INSERT INTO t VALUES ('hello')")
        conn.commit()
    finally:
        conn.close()
    return path


def journal_mode_of(path: Path) -> str:
    # Header bytes 18-19 (file-format read/write versions): 1 = DELETE,
    # 2 = WAL. Read from the file, not via PRAGMA: opening a WAL database
    # read-only creates -wal/-shm sidecars next to it.
    with Path(path).open("rb") as handle:
        header = handle.read(20)
    return "wal" if header[18:20] == b"\x02\x02" else "delete"


def test_require_delete_journal_mode_accepts_delete_db(tmp_path):
    db = make_db(tmp_path / "lexicon.db")
    assert journal_mode_of(db) == "delete"
    assert slim_from_full.require_delete_journal_mode(db) == "delete"


def test_require_delete_journal_mode_rejects_wal_db(tmp_path):
    db = make_db(tmp_path / "lexicon.db", journal_mode="WAL")
    assert journal_mode_of(db) == "wal"
    with pytest.raises(SystemExit, match="journal_mode is 'wal'"):
        slim_from_full.require_delete_journal_mode(db)


def test_require_delete_journal_mode_rejects_garbage_file(tmp_path):
    junk = tmp_path / "lexicon.db"
    junk.write_bytes(b"this is not a sqlite database at all")
    with pytest.raises(SystemExit, match="Not a SQLite database"):
        slim_from_full.require_delete_journal_mode(junk)


def test_require_delete_journal_mode_rejects_wal_sidecar(tmp_path):
    db = make_db(tmp_path / "lexicon.db")
    (tmp_path / "lexicon.db-wal").write_bytes(b"stale wal content")
    with pytest.raises(SystemExit, match="-wal sidecar"):
        slim_from_full.require_delete_journal_mode(db)


def test_local_quick_check_passes_on_valid_db(tmp_path):
    db = make_db(tmp_path / "lexicon.db")
    push_lexicon.local_quick_check(db)


def test_sha256_of_matches_hashlib(tmp_path):
    payload = b"lexicon bytes" * 100
    db = tmp_path / "lexicon.db"
    db.write_bytes(payload)
    assert push_lexicon.sha256_of(db) == hashlib.sha256(payload).hexdigest()


def test_parse_stat_size():
    assert push_lexicon.parse_stat_size("137961983\n") == 137961983
    assert push_lexicon.parse_stat_size("not a number\n") is None


def test_parse_ls_size():
    line = "-rw-r--r-- 1 u0_a123 u0_a123 137961983 2026-12-04 12:00 lexicon.db"
    assert push_lexicon.parse_ls_size(line) == 137961983
    assert push_lexicon.parse_ls_size("garbage") is None


def test_parse_sha256sum():
    digest = "a" * 64
    assert push_lexicon.parse_sha256sum(f"{digest}  files/lexicon.db\n") == digest
    assert push_lexicon.parse_sha256sum("sha256sum: not found\n") is None


class FakeRun:
    """Stand-in for the adb runner in push_lexicon.main()."""

    def __init__(self, size, sha, quick="ok", sha_available=True, sqlite_available=True):
        self.size = size
        self.sha = sha
        self.quick = quick
        self.sha_available = sha_available
        self.sqlite_available = sqlite_available

    def __call__(self, *command, check=True):
        if "stat" in command:
            return subprocess.CompletedProcess(command, 0, f"{self.size}\n", "")
        if "sha256sum" in command:
            if not self.sha_available:
                return subprocess.CompletedProcess(command, 127, "", "sha256sum: not found")
            return subprocess.CompletedProcess(command, 0, f"{self.sha}  files/lexicon.db\n", "")
        if "sqlite3" in command:
            if not self.sqlite_available:
                return subprocess.CompletedProcess(command, 127, "", "sqlite3: not found")
            return subprocess.CompletedProcess(command, 0, self.quick + "\n", "")
        if "ls" in command:
            return subprocess.CompletedProcess(
                command, 0,
                f"-rw-r--r-- 1 u g {self.size} 2026-12-04 12:00 lexicon.db\n", "",
            )
        raise AssertionError(f"unexpected command: {command}")


def test_validate_on_device_ok(capsys):
    push_lexicon.validate_on_device(FakeRun(1234, "b" * 64), "com.sovereign.lexiforge", 1234, "b" * 64)
    assert "validated on device" in capsys.readouterr().out


def test_validate_on_device_size_mismatch_raises():
    with pytest.raises(SystemExit, match="size mismatch"):
        push_lexicon.validate_on_device(FakeRun(999, "b" * 64), "com.sovereign.lexiforge", 1234, "b" * 64)


def test_validate_on_device_sha_mismatch_raises():
    with pytest.raises(SystemExit, match="SHA-256 mismatch"):
        push_lexicon.validate_on_device(FakeRun(1234, "c" * 64), "com.sovereign.lexiforge", 1234, "b" * 64)


def test_validate_on_device_quick_check_failure_raises():
    with pytest.raises(SystemExit, match="quick_check failed"):
        push_lexicon.validate_on_device(
            FakeRun(1234, "b" * 64, quick="*** corrupt ***"),
            "com.sovereign.lexiforge", 1234, "b" * 64,
        )


def test_validate_on_device_missing_tools_warn_loudly(capsys):
    # Neither tool may exist on a user build: explicit WARNINGs, not a
    # silent skip — and the size check that did run still guards the push.
    push_lexicon.validate_on_device(
        FakeRun(1234, "b" * 64, sha_available=False, sqlite_available=False),
        "com.sovereign.lexiforge", 1234, "b" * 64,
    )
    err = capsys.readouterr().err
    assert "WARNING: sha256sum is not available" in err
    assert "WARNING: sqlite3 is not available" in err


def test_validate_on_device_falls_back_to_ls_when_stat_missing(capsys):
    class NoStatRun(FakeRun):
        def __call__(self, *command, check=True):
            if "stat" in command:
                return subprocess.CompletedProcess(command, 127, "", "stat: not found")
            return super().__call__(*command, check=check)

    push_lexicon.validate_on_device(NoStatRun(1234, "b" * 64), "com.sovereign.lexiforge", 1234, "b" * 64)
    assert "validated on device" in capsys.readouterr().out
