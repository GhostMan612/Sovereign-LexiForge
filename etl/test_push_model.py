# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Tests for the SW-L2 / LC-m10 push_model verification (no device needed).

* `verify_gguf_magic` must accept a GGUF header and refuse a renamed
  non-GGUF file, an empty file, and a truncated header.
* `sanitise_name` must accept a plain basename and reject any path-shaped
  name (`/`, `\\`, `..`, empty) that would escape `files/models/`.
* `parse_stat_size` / `parse_ls_size` / `parse_sha256sum` must parse real
  on-device output and return None on garbage.
* `validate_on_device` (driven by a fake adb runner) must fail loudly on
  size / SHA-256 mismatches and on an unparseable on-device size, fall
  back from `stat` to `ls -l`, and print an explicit WARNING (not silently
  skip) when sha256sum is absent on the device.
* `install_staged_copy` / `main` (driven by a fake adb runner) must never
  chmod the staged copy world-readable, must copy it into the app with a
  shell redirect (run-as cannot read a 0600 shell-owned file), and must
  remove the staged copy after a successful install.

The real adb push / shell redirect / launch are not exercised here; they
are device-verifiable only.
"""
import hashlib
import subprocess
import sys
from pathlib import Path

import pytest

import push_model

PACKAGE = "com.sovereign.lexiforge"
STAGED = "/data/local/tmp/model.gguf"
REMOTE = "files/models/model.gguf"


def make_gguf(path: Path, payload: bytes = b"model bytes" * 100) -> Path:
    path.write_bytes(b"GGUF" + payload)
    return path


def test_verify_gguf_magic_accepts_gguf_header(tmp_path):
    model = make_gguf(tmp_path / "model.gguf")
    push_model.verify_gguf_magic(model)


def test_verify_gguf_magic_rejects_renamed_non_gguf(tmp_path):
    fake = tmp_path / "model.gguf"
    fake.write_bytes(b"this is not a gguf file at all")
    with pytest.raises(SystemExit, match="Not a GGUF file"):
        push_model.verify_gguf_magic(fake)


def test_verify_gguf_magic_rejects_empty_and_truncated(tmp_path):
    empty = tmp_path / "empty.gguf"
    empty.write_bytes(b"")
    with pytest.raises(SystemExit, match="Not a GGUF file"):
        push_model.verify_gguf_magic(empty)
    short = tmp_path / "short.gguf"
    short.write_bytes(b"GG")
    with pytest.raises(SystemExit, match="Not a GGUF file"):
        push_model.verify_gguf_magic(short)


def test_sha256_of_matches_hashlib(tmp_path):
    model = make_gguf(tmp_path / "model.gguf")
    assert push_model.sha256_of(model) == hashlib.sha256(model.read_bytes()).hexdigest()


def test_sanitise_name_accepts_plain_basename():
    assert push_model.sanitise_name("qwen2.5-0.5b-instruct-q4_k_m.gguf") == (
        "qwen2.5-0.5b-instruct-q4_k_m.gguf"
    )
    assert push_model.sanitise_name("model.gguf") == "model.gguf"


@pytest.mark.parametrize(
    "bad",
    ["", ".", "..", "sub/model.gguf", "../evil.gguf", "a/b/c.gguf", "..\\evil.gguf", "a\\b.gguf"],
)
def test_sanitise_name_rejects_path_shaped_names(bad):
    with pytest.raises(SystemExit, match="Invalid model name"):
        push_model.sanitise_name(bad)


def test_parse_stat_size():
    assert push_model.parse_stat_size("494032768\n") == 494032768
    assert push_model.parse_stat_size("not a number\n") is None


def test_parse_ls_size():
    line = "-rw-r--r-- 1 u0_a123 u0_a123 494032768 2026-12-05 12:00 model.gguf"
    assert push_model.parse_ls_size(line) == 494032768
    assert push_model.parse_ls_size("garbage") is None


def test_parse_sha256sum():
    digest = "e" * 64
    assert push_model.parse_sha256sum(f"{digest}  files/models/model.gguf\n") == digest
    assert push_model.parse_sha256sum("sha256sum: not found\n") is None


class FakeRun:
    """Stand-in for the adb runner in push_model.main()."""

    def __init__(self, size, sha, sha_available=True, stat_available=True):
        self.size = size
        self.sha = sha
        self.sha_available = sha_available
        self.stat_available = stat_available

    def __call__(self, *command, check=True):
        if "stat" in command:
            if not self.stat_available:
                return subprocess.CompletedProcess(command, 127, "", "stat: not found")
            return subprocess.CompletedProcess(command, 0, f"{self.size}\n", "")
        if "sha256sum" in command:
            if not self.sha_available:
                return subprocess.CompletedProcess(command, 127, "", "sha256sum: not found")
            return subprocess.CompletedProcess(command, 0, f"{self.sha}  files/models/model.gguf\n", "")
        if "ls" in command:
            return subprocess.CompletedProcess(
                command, 0,
                f"-rw-r--r-- 1 u g {self.size} 2026-12-05 12:00 model.gguf\n", "",
            )
        raise AssertionError(f"unexpected command: {command}")


def test_validate_on_device_ok(capsys):
    push_model.validate_on_device(
        FakeRun(1234, "b" * 64), "com.sovereign.lexiforge", "files/models/model.gguf", 1234, "b" * 64
    )
    assert "validated on device" in capsys.readouterr().out


def test_validate_on_device_size_mismatch_raises():
    with pytest.raises(SystemExit, match="size mismatch"):
        push_model.validate_on_device(
            FakeRun(999, "b" * 64), "com.sovereign.lexiforge", "files/models/model.gguf", 1234, "b" * 64
        )


def test_validate_on_device_sha_mismatch_raises():
    with pytest.raises(SystemExit, match="SHA-256 mismatch"):
        push_model.validate_on_device(
            FakeRun(1234, "c" * 64), "com.sovereign.lexiforge", "files/models/model.gguf", 1234, "b" * 64
        )


def test_validate_on_device_unparseable_size_raises():
    class NoSizeRun(FakeRun):
        def __call__(self, *command, check=True):
            if "stat" in command or "ls" in command:
                return subprocess.CompletedProcess(command, 0, "garbage\n", "")
            return super().__call__(*command, check=check)

    with pytest.raises(SystemExit, match="Could not determine on-device size"):
        push_model.validate_on_device(
            NoSizeRun(1234, "b" * 64), "com.sovereign.lexiforge", "files/models/model.gguf", 1234, "b" * 64
        )


def test_validate_on_device_missing_sha256sum_warns_loudly(capsys):
    # sha256sum may not exist on a user build: explicit WARNING, not a
    # silent skip — and the size check that did run still guards the push.
    push_model.validate_on_device(
        FakeRun(1234, "b" * 64, sha_available=False),
        "com.sovereign.lexiforge", "files/models/model.gguf", 1234, "b" * 64,
    )
    assert "WARNING: sha256sum is not available" in capsys.readouterr().err


def test_validate_on_device_falls_back_to_ls_when_stat_missing(capsys):
    push_model.validate_on_device(
        FakeRun(1234, "b" * 64, stat_available=False),
        "com.sovereign.lexiforge", "files/models/model.gguf", 1234, "b" * 64,
    )
    assert "validated on device" in capsys.readouterr().out


class RecordingRun:
    """Records adb invocations; returns canned success for every command."""

    def __init__(self):
        self.calls = []

    def __call__(self, *command, check=True):
        self.calls.append(command)
        return subprocess.CompletedProcess(args=command, returncode=0, stdout="", stderr="")


# SW-l2 / LC-m10 remainder: the staged model in /data/local/tmp used to be
# `chmod 666` so that `run-as` (app UID) could `cp` it — any app on the
# device could read the staged model during the window. The fix tightens
# the staged copy to 0600 and copies it into the app with a shell redirect
# (mirroring push_lexicon.install_staged_copy), then removes the staged
# copy after a successful install.
def test_install_staged_copy_never_chmods_world_readable():
    fake = RecordingRun()
    push_model.install_staged_copy(fake, PACKAGE, STAGED, REMOTE)
    assert not any("chmod 666" in " ".join(call) for call in fake.calls)
    assert ("shell", "chmod", "600", STAGED) in fake.calls


def test_install_staged_copy_copies_via_shell_redirect_not_run_as_cp():
    fake = RecordingRun()
    push_model.install_staged_copy(fake, PACKAGE, STAGED, REMOTE)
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
        f"run-as {PACKAGE} sh -c 'cat > {REMOTE}' < {STAGED}"
    )
    # The installed file keeps its old mode inside the app-private filesDir.
    assert ("shell", "run-as", PACKAGE, "chmod", "644", REMOTE) in fake.calls


def test_install_staged_copy_refuses_an_unexpected_package_name():
    fake = RecordingRun()
    with pytest.raises(SystemExit):
        push_model.install_staged_copy(fake, "com.evil; rm -rf /", STAGED, REMOTE)
    with pytest.raises(SystemExit):
        push_model.install_staged_copy(fake, "com.sovereign.lexiforge' --x", STAGED, REMOTE)
    assert fake.calls == []


def test_install_staged_copy_refuses_shell_unsafe_model_name():
    # The staged/remote paths are interpolated into one `sh -c` string, so
    # a name carrying shell metacharacters (space, quote, $, ;) must fail
    # closed here rather than reach the device shell.
    fake = RecordingRun()
    with pytest.raises(SystemExit):
        push_model.install_staged_copy(
            fake, PACKAGE, "/data/local/tmp/my model.gguf", "files/models/my model.gguf"
        )
    with pytest.raises(SystemExit):
        push_model.install_staged_copy(
            fake, PACKAGE, "/data/local/tmp/x';id;.gguf", "files/models/x';id;.gguf"
        )
    assert fake.calls == []


def test_main_issues_no_666_and_removes_the_staged_copy(tmp_path, monkeypatch):
    model = make_gguf(tmp_path / "model.gguf")
    local_size = model.stat().st_size
    local_sha = hashlib.sha256(model.read_bytes()).hexdigest()

    recorded = []

    def fake_run_checked(cmd, timeout_s=None, check=True, text=None, capture_output=None):
        recorded.append(tuple(cmd))
        tail = tuple(cmd[3:])  # strip ["adb", "-s", <serial>]
        if tail[:4] == ("shell", "run-as", PACKAGE, "stat"):
            out = f"{local_size}\n"
        elif tail[:4] == ("shell", "run-as", PACKAGE, "sha256sum"):
            out = f"{local_sha}  {REMOTE}\n"
        else:
            out = ""
        return subprocess.CompletedProcess(args=cmd, returncode=0, stdout=out, stderr="")

    monkeypatch.setattr(push_model, "run_checked", fake_run_checked)
    monkeypatch.setattr(
        sys, "argv",
        ["push_model.py", str(model), "--serial", "TESTSERIAL", "--package", PACKAGE],
    )
    push_model.main()

    flat = [" ".join(call) for call in recorded]
    assert not any("chmod 666" in call for call in flat)
    assert ("shell", "chmod", "600", STAGED) in [
        tuple(call[3:]) for call in recorded
    ]
    # The staged copy is removed after the on-device validation succeeds.
    assert tuple(["adb", "-s", "TESTSERIAL", "shell", "rm", "-f", STAGED]) in recorded


def test_no_666_literal_remains_in_push_model_source():
    # Pins the finding itself: the world-readable chmod must not come back
    # in a later edit under a different call shape.
    source = Path(push_model.__file__).read_text()
    assert '"666"' not in source
    assert "'666'" not in source
