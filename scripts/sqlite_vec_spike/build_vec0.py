#!/usr/bin/env python3
"""Build libvec0.so (sqlite-vec) for Android arm64 with the project's NDK.

Pinned inputs (verified by SHA-256 before use):
  - sqlite-vec v0.1.9 amalgamation
    https://github.com/asg017/sqlite-vec/releases/download/v0.1.9/sqlite-vec-0.1.9-amalgamation.zip
    sha256 b87cdda12112657ba5ab8842f0088a4090982eaf41f22b2bd6d495b81765a8c9
  - SQLite 3.51.0 amalgamation (headers only: sqlite3ext.h / sqlite3.h)
    https://www.sqlite.org/2025/sqlite-amalgamation-3510000.zip
    sha256 1caf7116f2910600d04473ad69d37ec538fa62fa36adccd37b5e0e43647c98be

The official sqlite-vec Android aarch64 prebuilt is NOT usable: its LOAD
segments are 4 KB-aligned (checked: LOAD alignment 0x1000 < 0x4000), so it
fails Play's 16 KB page-size requirement. Rebuilding from the pinned
amalgamation with `-Wl,-z,max-page-size=16384` produces a passing library.

Output: android/app/src/debug/jniLibs/arm64-v8a/libvec0.so
Debug-only: the spike ships no extension in release builds.

Usage: python scripts/sqlite_vec_spike/build_vec0.py
"""
import hashlib
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

VEC_URL = 'https://github.com/asg017/sqlite-vec/releases/download/v0.1.9/sqlite-vec-0.1.9-amalgamation.zip'
VEC_SHA = 'b87cdda12112657ba5ab8842f0088a4090982eaf41f22b2bd6d495b81765a8c9'
SQLITE_URL = 'https://www.sqlite.org/2025/sqlite-amalgamation-3510000.zip'
SQLITE_SHA = '1caf7116f2910600d04473ad69d37ec538fa62fa36adccd37b5e0e43647c98be'
API_LEVEL = '26'  # :app minSdk
REPO = Path(__file__).resolve().parents[2]
OUT = REPO / 'android' / 'app' / 'src' / 'debug' / 'jniLibs' / 'arm64-v8a' / 'libvec0.so'


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, 'rb') as f:
        for chunk in iter(lambda: f.read(1 << 20), b''):
            h.update(chunk)
    return h.hexdigest()


def fetch(url: str, expected: str, dest: Path) -> None:
    if dest.exists() and sha256(dest) == expected:
        return
    print(f'downloading {url}')
    with urllib.request.urlopen(url) as r, open(dest, 'wb') as f:
        shutil.copyfileobj(r, f)
    actual = sha256(dest)
    if actual != expected:
        raise SystemExit(f'SHA-256 mismatch for {url}: expected {expected}, got {actual}')


def find_ndk() -> Path:
    props = REPO / 'android' / 'local.properties'
    sdk = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    if not sdk and props.exists():
        m = re.search(r'sdk\.dir=(.+)', props.read_text())
        if m:
            sdk = m.group(1).strip().replace('\\:', ':').replace('\\\\', '\\')
    if not sdk:
        raise SystemExit('Android SDK not found (ANDROID_HOME or local.properties sdk.dir)')
    ndks = sorted((Path(sdk) / 'ndk').glob('*'), key=lambda p: p.name, reverse=True)
    if not ndks:
        raise SystemExit(f'no NDK under {Path(sdk) / "ndk"}')
    return ndks[0]


def main() -> int:
    tmp = Path(tempfile.mkdtemp(prefix='vec0-build-'))
    try:
        vec_zip = tmp / 'sqlite-vec.zip'
        fetch(VEC_URL, VEC_SHA, vec_zip)
        with zipfile.ZipFile(vec_zip) as z:
            z.extractall(tmp / 'vec')

        sqlite_zip = tmp / 'sqlite.zip'
        fetch(SQLITE_URL, SQLITE_SHA, sqlite_zip)
        with zipfile.ZipFile(sqlite_zip) as z:
            z.extractall(tmp / 'sqlite')
        sqlite_hdr = next((tmp / 'sqlite').glob('*/sqlite3ext.h')).parent

        ndk = find_ndk()
        host = 'windows-x86_64' if os.name == 'nt' else ('darwin-x86_64' if sys.platform == 'darwin' else 'linux-x86_64')
        cc = ndk / 'toolchains' / 'llvm' / 'prebuilt' / host / 'bin' / f'aarch64-linux-android{API_LEVEL}-clang'
        if os.name == 'nt':
            cc = cc.with_suffix('.cmd')
        if not cc.exists():
            raise SystemExit(f'clang not found: {cc}')

        out = tmp / 'libvec0.so'
        cmd = [
            str(cc), '-shared', '-fPIC', '-O2',
            '-I', str(sqlite_hdr),
            '-o', str(out), str(tmp / 'vec' / 'sqlite-vec.c'),
            '-Wl,-z,max-page-size=16384',
        ]
        print(' '.join(cmd))
        subprocess.run(cmd, check=True)

        # The 16 KB ELF gate is the acceptance check for this artifact.
        gate = subprocess.run(
            [sys.executable, str(REPO / 'scripts' / 'check_16kb.py'), str(out),
             '--readelf', str(ndk / 'toolchains' / 'llvm' / 'prebuilt' / host / 'bin' /
                              ('llvm-readelf.exe' if os.name == 'nt' else 'llvm-readelf'))],
            capture_output=True, text=True,
        )
        print(gate.stdout.strip() or gate.stderr.strip())
        if gate.returncode != 0:
            raise SystemExit('16 KB gate failed for the built library')

        OUT.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(out, OUT)
        print(f'wrote {OUT} (sha256 {sha256(OUT)})')
        return 0
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == '__main__':
    raise SystemExit(main())
