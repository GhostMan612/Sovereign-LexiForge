# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Tests for SW-l2: push_lexicon.py must never leave a world-readable staged copy.

The staged DB in /data/local/tmp used to be `chmod 666` so that `run-as`
(app UID) could `cp` it — any app on the device could read the staged
lexicon during the window. The fix tightens the staged copy to 0600 and
copies it into the app with a shell redirect (the shell UID opens the 0600
file and pipes it into `run-as ... sh -c 'cat > files/lexicon.db'`), then
removes the staged copy after a successful install.
"""

import hashlib
import sqlite3
import subprocess
import sys
from pathlib import Path

import pytest

import push_lexicon

PACKAGE = "com.sovereign.lexiforge"
STAGED = "/data/local/tmp/lexicon.db"


class FakeRun:
    """Records adb invocations; returns canned success for every command."""

    def __init__(self):
        self.calls = []

    def __call__(self, *command, check=True):
        self.calls.append(command)
        return subprocess.CompletedProcess(args=command, returncode=0, stdout="", stderr="")


def flat_calls(fake):
    return [" ".join(call) for call in fake.calls]


def test_install_staged_copy_never_chmods_world_readable():
    fake = FakeRun()
    push_lexicon.install_staged_copy(fake, PACKAGE, STAGED)
    assert not any("chmod 666" in call for call in flat_calls(fake))
    assert ("shell", "chmod", "600", STAGED) in fake.calls


def test_install_staged_copy_copies_via_shell_redirect_not_run_as_cp():
    fake = FakeRun()
    push_lexicon.install_staged_copy(fake, PACKAGE, STAGED)
    # run-as (app UID) can no longer read the 0600 staged file directly:
    # no `run-as <pkg> cp <staged>` may appear anywhere in the stream.
    assert not any(
        call[:4] == ("shell", "run-as", PACKAGE, "cp") for call in fake.calls
    )
    redirect = [
        call for call in fake.calls
        if len(call) == 4 and call[:3] == ("shell", "sh", "-c")
    ]
    assert len(redirect) == 1
    assert redirect[0][3] == (
        f"run-as {PACKAGE} sh -c 'cat > files/lexicon.db' < {STAGED}"
    )
    # The installed file keeps its old mode inside the app-private filesDir.
    assert ("shell", "run-as", PACKAGE, "chmod", "644", "files/lexicon.db") in fake.calls


def test_install_staged_copy_refuses_an_unexpected_package_name():
    fake = FakeRun()
    with pytest.raises(SystemExit):
        push_lexicon.install_staged_copy(fake, "com.evil; rm -rf /", STAGED)
    with pytest.raises(SystemExit):
        push_lexicon.install_staged_copy(fake, "com.sovereign.lexiforge' --x", STAGED)
    assert fake.calls == []


def make_valid_db(path: Path) -> None:
    conn = sqlite3.connect(path)
    try:
        conn.execute("CREATE TABLE t (x TEXT)")
        conn.execute("INSERT INTO t VALUES ('seed')")
        conn.commit()
    finally:
        conn.close()


def test_main_issues_no_666_and_removes_the_staged_copy(tmp_path, monkeypatch):
    db = tmp_path / "lexicon.db"
    make_valid_db(db)
    local_size = db.stat().st_size
    local_sha = hashlib.sha256(db.read_bytes()).hexdigest()

    recorded = []

    def fake_run_checked(cmd, timeout_s=None, check=True, text=None, capture_output=None):
        recorded.append(tuple(cmd))
        tail = tuple(cmd[3:])  # strip ["adb", "-s", <serial>]
        if tail[:4] == ("shell", "run-as", PACKAGE, "stat"):
            out = f"{local_size}\n"
        elif tail[:4] == ("shell", "run-as", PACKAGE, "sha256sum"):
            out = f"{local_sha}  files/lexicon.db\n"
        elif tail[:4] == ("shell", "run-as", PACKAGE, "sqlite3"):
            out = "ok\n"
        else:
            out = ""
        return subprocess.CompletedProcess(args=cmd, returncode=0, stdout=out, stderr="")

    monkeypatch.setattr(push_lexicon, "run_checked", fake_run_checked)
    monkeypatch.setattr(
        sys, "argv",
        ["push_lexicon.py", "--db", str(db), "--serial", "TESTSERIAL", "--package", PACKAGE],
    )
    push_lexicon.main()

    flat = [" ".join(call) for call in recorded]
    assert not any("chmod 666" in call for call in flat)
    assert ("shell", "chmod", "600", STAGED) in [
        tuple(call[3:]) for call in recorded
    ]
    # The staged copy is removed after the on-device validation succeeds.
    assert tuple(["adb", "-s", "TESTSERIAL", "shell", "rm", "-f", STAGED]) in recorded


def test_no_666_literal_remains_in_push_lexicon_source():
    # Pins the finding itself: the world-readable chmod must not come back
    # in a later edit under a different call shape.
    source = Path(push_lexicon.__file__).read_text()
    assert '"666"' not in source
    assert "'666'" not in source
