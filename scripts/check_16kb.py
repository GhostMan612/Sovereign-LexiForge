#!/usr/bin/env python3
"""16 KB ELF alignment gate for the assembled release APK (GD-P1 / GD-M1).

Checks every ``.so`` in the APK: every ``LOAD`` segment's alignment must be
>= 0x4000 (16 KiB). Parses ``readelf -lW`` output with plain Python -- no
awk, no ``strtonum()``. ``strtonum()`` is a gawk extension; the Pack 6 gate
script copied verbatim fails on ubuntu-latest's mawk ("function strtonum
never defined", exit 2) -- see GD-M2. Hex strings are compared as integers
parsed by Python, never by awk.

The check runs over *every* ``.so`` in the unzipped APK (all ABIs, any
directory), not just ``lib/arm64-v8a/`` -- a single outdated prebuilt AAR
``.so`` (SQLite, OpenSSL, old llama.cpp) fails Play submission even if the
app's own C++ is aligned (gd-m4).

Also runs ``zipalign -c -P 16 -v 4`` on the APK when ``zipalign`` is on PATH
(the Android SDK build-tools provide it in CI). When ``zipalign`` is absent
the zipalign half is skipped with a warning; the ELF half is the gate.

Usage:
    python3 scripts/check_16kb.py <path-to-apk> [--min-align 16384]
    python3 scripts/check_16kb.py <path-to-.so>   # check a single library

Exit codes: 0 = every .so is 16 KB-aligned (and zipalign passes, if run);
1 = a .so failed the alignment check (or zipalign failed);
2 = usage / tooling error (no .so found, readelf missing, bad APK).
"""

import argparse
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

# A readelf -lW program-header line. Columns (wide format):
#   Type Offset VirtAddr PhysAddr FileSiz MemSiz Flg Align
# e.g. "  LOAD  0x000000 0x0000000000000000 0x0000000000000000 0x001234 ... R E 0x1000"
# The Flg column is one OR two tokens ("R", "R E", "RW"), so a LOAD line has
# 8 or 9 whitespace-separated tokens and the alignment is always the last
# one, a hex integer. Parse by splitting -- never by fixed column positions.
HEX_RE = re.compile(r"^0x[0-9a-fA-F]+$")


def find_readelf() -> str:
    """Prefer llvm-readelf (the NDK toolchain's reader) when present."""
    for name in ("llvm-readelf", "readelf"):
        path = shutil.which(name)
        if path:
            return path
    raise FileNotFoundError("neither llvm-readelf nor readelf found on PATH")


def load_alignments(readelf: str, so_path: Path) -> list[int]:
    """Return the alignment of every LOAD segment in one .so, as integers."""
    try:
        proc = subprocess.run(
            [readelf, "-lW", str(so_path)],
            capture_output=True, text=True, check=True, timeout=120,
        )
    except subprocess.CalledProcessError as exc:
        raise RuntimeError(
            f"{readelf} failed on {so_path} (exit {exc.returncode}): "
            f"{exc.stderr.strip()}"
        ) from exc
    aligns = []
    for line in proc.stdout.splitlines():
        tokens = line.split()
        if len(tokens) in (8, 9) and tokens[0] == "LOAD" and HEX_RE.match(tokens[-1]):
            aligns.append(int(tokens[-1], 16))
    if not aligns:
        raise RuntimeError(f"no LOAD segments parsed from {so_path} -- not an ELF?")
    return aligns


def check_so(readelf: str, so_path: Path, min_align: int) -> list[str]:
    """Return a list of failure strings for one .so (empty = pass)."""
    failures = []
    try:
        aligns = load_alignments(readelf, so_path)
    except (RuntimeError, subprocess.TimeoutExpired) as exc:
        return [f"{so_path}: ERROR: {exc}"]
    for align in aligns:
        if align < min_align:
            failures.append(
                f"{so_path}: LOAD alignment 0x{align:x} < "
                f"0x{min_align:x} ({min_align} bytes)"
            )
    return failures


def collect_sos(apk_path: Path, tmpdir: Path) -> list[Path]:
    """Return every .so inside the APK (all ABIs, any directory)."""
    try:
        with zipfile.ZipFile(apk_path) as zf:
            names = [n for n in zf.namelist() if n.endswith(".so")]
            if not names:
                raise RuntimeError(f"no .so files found in {apk_path}")
            zf.extractall(tmpdir)
    except zipfile.BadZipFile as exc:
        raise RuntimeError(f"{apk_path} is not a valid ZIP/APK: {exc}") from exc
    return sorted(tmpdir.rglob("*.so"))


def run_zipalign(apk_path: Path) -> tuple[bool, str]:
    """Run `zipalign -c -P 16 -v 4`; return (ran, message)."""
    zipalign = shutil.which("zipalign")
    if not zipalign:
        return False, "zipalign not on PATH -- zipalign half skipped (warning only)"
    proc = subprocess.run(
        [zipalign, "-c", "-P", "16", "-v", "4", str(apk_path)],
        capture_output=True, text=True, timeout=300,
    )
    if proc.returncode != 0:
        tail = (proc.stdout + proc.stderr).strip().splitlines()[-5:]
        return True, "zipalign FAILED:\n" + "\n".join(tail)
    return True, "zipalign -c -P 16 -v 4: OK"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Fail if any .so in an APK has a LOAD alignment below 16 KB."
    )
    parser.add_argument("path", type=Path, help="APK file or single .so to check")
    parser.add_argument("--min-align", type=int, default=16384,
                        help="minimum LOAD alignment in bytes (default: 16384)")
    parser.add_argument("--readelf", default=None,
                        help="readelf binary to use (default: llvm-readelf, else readelf)")
    args = parser.parse_args(argv)

    if not args.path.is_file():
        print(f"error: {args.path} does not exist or is not a file", file=sys.stderr)
        return 2
    if args.min_align <= 0:
        print("error: --min-align must be positive", file=sys.stderr)
        return 2

    try:
        readelf = args.readelf or find_readelf()
    except FileNotFoundError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2

    failures: list[str] = []
    checked = 0
    # Versioned libraries (libfoo.so.0, libfoo.so.1.2) have suffix ".0", not
    # ".so" -- accept any path with ".so" among its suffixes.
    is_single_so = ".so" in args.path.suffixes
    if is_single_so:
        failures = check_so(readelf, args.path, args.min_align)
        checked = 1
        so_list = [args.path]
    else:
        try:
            with tempfile.TemporaryDirectory(prefix="check-16kb-") as td:
                so_list = collect_sos(args.path, Path(td))
                checked = len(so_list)
                for so in so_list:
                    failures.extend(check_so(readelf, so, args.min_align))
        except RuntimeError as exc:
            print(f"error: {exc}", file=sys.stderr)
            return 2

    for failure in failures:
        print(f"FAIL: {failure}")
    if failures:
        print(f"16 KB gate FAILED: {len(failures)} bad LOAD segment(s) "
              f"in {checked} .so file(s)")
        return 1

    print(f"16 KB gate PASSED: {checked} .so file(s), every LOAD alignment "
          f">= 0x{args.min_align:x}")

    if is_single_so:
        pass  # no zipalign half for a bare .so
    else:
        ran, message = run_zipalign(args.path)
        print(message)
        if ran and message.startswith("zipalign FAILED"):
            return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
