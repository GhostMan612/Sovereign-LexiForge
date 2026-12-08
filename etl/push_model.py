#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Sideload a GGUF model into LexiForge's on-device model directory.

Validation (SW-L2, LC-m10): the script used to adb-copy a model with zero
checks, so a truncated push over a flaky USB/adb link — or a file merely
renamed `.gguf` — landed silently and was discovered only at model-load
time inside the app. This is the exact failure mode `push_lexicon.py` was
hardened against at m24, so this script mirrors its verification shape:

* before pushing, locally: the file must start with the GGUF magic bytes
  (`GGUF`), and its size + SHA-256 are recorded;
* after the on-device copy: the installed file's size and SHA-256 must
  match the local file exactly.

Size and hash mismatches are hard errors, and "done" is printed only
after every check that could run has passed. `sha256sum` is not present
on every Android build; when it is absent the script prints an explicit
WARNING and carries on with the size check that did run — it never
silently skips validation.
"""
import argparse
import hashlib
import re
import subprocess
import sys
from pathlib import Path

from subprocess_util import main_with_timeout_exit, run_checked

# MB-P3 wall-clock bound (seconds) per adb operation. A push of a
# multi-GB GGUF over USB is the long pole; 10 minutes covers it with
# margin, and a hung adb is reaped with its process group instead of
# hanging the operator's terminal.
ADB_TIMEOUT_S = 600

GGUF_MAGIC = b"GGUF"


# SW-l2 / LC-m10 remainder: the staged copy in /data/local/tmp must never
# be world-readable. `adb push` creates it world-readable by default, so
# the mode is tightened to owner-only (0600, shell UID) immediately after
# the push — and the copy into the app runs as a shell redirect (`run-as
# ... sh -c 'cat > files/models/<name>' < staged`), because run-as (app
# UID) cannot read a 0600 file owned by shell. The staged copy is removed
# after a successful install so no copy lingers in the world-readable
# /data/local/tmp dir. The package name and the staged/remote paths are
# interpolated into that one `sh -c` string, so they are validated against
# strict patterns first; anything else fails closed.
_PACKAGE_RE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$")
_SHELL_SAFE_RE = re.compile(r"^[A-Za-z0-9._/+-]+$")


def install_staged_copy(run, package: str, staged: str, remote: str) -> None:
    """Copy the staged model into the app's files/models without ever making it world-readable.

    `run` is the adb runner (same call signature as in main()). The staged
    file is owned by the shell UID, so run-as (app UID) cannot read it
    directly: the shell opens it (0600, owner shell) and redirects it into
    `run-as <package> sh -c 'cat > <remote>'`, which writes as the app
    UID. The installed file is then 0644 inside the app-private filesDir
    (unchanged — the directory itself is app-private).
    """
    if not _PACKAGE_RE.fullmatch(package):
        raise SystemExit(
            f"Refusing to interpolate unexpected package name into a shell command: {package!r}"
        )
    for label, path in (("staged", staged), ("remote", remote)):
        if not _SHELL_SAFE_RE.fullmatch(path):
            raise SystemExit(
                f"Refusing to interpolate unexpected {label} path into a shell command: {path!r} "
                "(rename the model to letters, digits, '.', '_', '-' or '+' and retry)"
            )
    run("shell", "chmod", "600", staged)
    run(
        "shell",
        "sh",
        "-c",
        f"run-as {package} sh -c 'cat > {remote}' < {staged}",
    )
    run("shell", "run-as", package, "chmod", "644", remote)


def sha256_of(path: Path) -> str:
    digest = hashlib.sha256()
    with Path(path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def verify_gguf_magic(path: Path) -> None:
    """Pre-push gate: the file must start with the GGUF magic bytes.

    A suffix check alone lets any renamed file through; the magic is the
    cheapest proof the bytes are a GGUF container at all.
    """
    with Path(path).open("rb") as handle:
        magic = handle.read(len(GGUF_MAGIC))
    if magic != GGUF_MAGIC:
        raise SystemExit(
            f"Not a GGUF file: {path} starts with {magic!r}, expected {GGUF_MAGIC!r}"
        )


def sanitise_name(name: str) -> str:
    """Validate `--name` as a plain basename for the destination file.

    The name is interpolated into `/data/local/tmp/{name}` and
    `files/models/{name}`, so a `/` or `..` component would escape the
    intended directories. Reject path-shaped names outright rather than
    silently rewriting them — the operator should see the mistake.
    """
    if not name or name in (".", "..") or "/" in name or "\\" in name or "\x00" in name:
        raise SystemExit(f"Invalid model name (must be a plain filename): {name!r}")
    return name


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


def validate_on_device(run, package: str, remote: str, local_size: int, local_sha256: str) -> None:
    """Validate the model installed at `remote` against the local file.

    `run` is the adb runner (same call signature as in main()). Size and
    SHA-256 mismatches are hard errors. When sha256sum is absent on the
    device, an explicit WARNING is printed and validation continues with
    the size check that could run — never a silent skip.
    """
    size = None
    stat = run("shell", "run-as", package, "stat", "-c", "%s", remote, check=False)
    if stat.returncode == 0:
        size = parse_stat_size(stat.stdout)
    if size is None:
        listing = run("shell", "run-as", package, "ls", "-l", remote)
        size = parse_ls_size(listing.stdout)
    if size is None:
        raise SystemExit(
            f"Could not determine on-device size of {remote} "
            "(neither stat nor ls -l gave a size); refusing to trust the push"
        )
    if size != local_size:
        raise SystemExit(
            f"Pushed model size mismatch: device has {size} bytes, "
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
            f"Pushed model SHA-256 mismatch: device has {device_sha}, "
            f"local file has {local_sha256}"
        )

    verified = f"{size} bytes"
    verified += f", sha256 {device_sha}" if device_sha is not None else ", sha256 unverified (tool absent)"
    print(f"validated on device: {verified}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Push a .gguf into the app's files/models")
    parser.add_argument("model", type=Path, help="local .gguf file")
    parser.add_argument("--serial", default="ZT4222BMWN")
    parser.add_argument("--package", default="com.sovereign.lexiforge")
    parser.add_argument("--name", help="destination filename (defaults to source name)")
    args = parser.parse_args()

    if not args.model.is_file():
        raise SystemExit(f"Missing model: {args.model}")
    if args.model.suffix.lower() != ".gguf":
        raise SystemExit("Only .gguf files are supported")
    # SW-L2: refuse a non-GGUF payload before it ever reaches the device.
    verify_gguf_magic(args.model)
    local_size = args.model.stat().st_size
    local_sha256 = sha256_of(args.model)
    print(f"local model validated: {local_size} bytes, sha256 {local_sha256}")

    name = sanitise_name(args.name or args.model.name)
    adb = ["adb", "-s", args.serial]
    package = args.package
    staged = f"/data/local/tmp/{name}"
    remote = f"files/models/{name}"

    def run(*command: str, check: bool = True) -> subprocess.CompletedProcess:
        # MB-P3: every adb invocation is bounded and process-group
        # reaped; the adb child runs with the minimal environment.
        return run_checked([*adb, *command], timeout_s=ADB_TIMEOUT_S,
                           check=check, text=True, capture_output=True)

    print(f"stopping {package} ...")
    run("shell", "am", "force-stop", package)
    # SW-l2: pre-create the staged file owner-only so that, if `adb push`
    # preserves an existing file's mode, the copy is never world-readable
    # even during the transfer. Whether push preserves the mode is
    # unverified on-device; install_staged_copy() chmods 0600 again right
    # after the push either way.
    run("shell", "touch", staged)
    run("shell", "chmod", "600", staged)
    print(f"pushing {args.model.stat().st_size / 1e6:.1f} MB to {staged} ...", flush=True)
    run("push", str(args.model), staged)
    run("shell", "run-as", package, "mkdir", "-p", "files/models")
    # SW-l2: the staged copy is tightened to 0600 and copied into the app
    # with a shell redirect (run-as cannot read a 0600 shell-owned file),
    # mirroring push_lexicon.install_staged_copy.
    install_staged_copy(run, package, staged, remote)
    # SW-L2: the installed file is re-validated against the local file
    # after the copy, so a truncated push fails here instead of at
    # model-load time inside the app. "done" prints only after this passes.
    validate_on_device(run, package, remote, local_size, local_sha256)
    run("shell", "rm", "-f", staged)
    print("launching app ...")
    run("shell", "am", "start", "-n", f"{package}/.MainActivity")
    print("done: Settings > On-Board GGUF should now show this model")


if __name__ == "__main__":
    raise SystemExit(main_with_timeout_exit(main))
