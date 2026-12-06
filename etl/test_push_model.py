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

Device-dependent paths (the real adb push / run-as copy / launch) are not
exercised here; they are device-verifiable only.
"""
import hashlib
import subprocess
from pathlib import Path

import pytest

import push_model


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
