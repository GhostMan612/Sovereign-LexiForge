# PB-P2 — `release.yml` + corrected Pack 9 16 KB gate + release manifest (SPEC)

**Status:** SPEC-ONLY. The workflow file (`.github/workflows/release.yml`)
and the gate script (`scripts/check_16kb_alignment.py`) cannot be applied
from this VM (GitHub token 403s on `.github/workflows/*`), and the
release job itself needs decisions D3/D12 below. This spec is the
apply-ready text: Glenn (or a workflow-scoped token) applies it in one
session, together with the M18 `ci-workflow.patch` base — do not redo
that base. Land the gate **before** PB-P4, so the 16 KB fix is measured
red→green.

**Sources:** Play Billing & Store Release 10-Pack audit, 2026-12-04
(PB-M3, PB-C2, PB-C4); track PB-T1 §PB-P2; handbook corrections PB-C1–C5.
Verified against `main` at the time of writing: `.github/workflows/`
contains only `ci.yml` (42 lines, 2 jobs — `etl-tests`,
`android-unit-tests`; only build step is
`./gradlew :app:testDebugUnitTest`); zero hits for `assembleRelease`,
`bundleRelease`, `lint`, `connectedCheck`; no `release.yml` exists.
The release block exists but is never executed
(`android/app/build.gradle.kts:37–42` — `release { isMinifyEnabled =
true; proguardFiles(...) }`); R8 is entirely unexercised (PB-m1).
The release artifact's native inventory is **three** `.so` files
(`liblexiforge_llama.so`, `libc++_shared.so`,
`libsqliteJni.so` — `abiFilters` arm64-v8a only), so the gate must
enumerate the AAB contents, never hard-code filenames.

## 1. Why the book's gate cannot be copied verbatim (PB-C2 / C4)

Pack 9's CI gate is broken three ways (fragment, substring assertion,
`bundleProRelease` flavor-specificity — there is no `bundleProRelease`
here; the real task is `bundleRelease`). Even corrected for the
substring bug, the book's gate checks only **one** of Google's three
checks: it checks ELF `LOAD` alignment only. Google's
`check_elf_alignment.sh` checks three things per 64-bit `.so`:

1. every `PT_LOAD` `p_align` ≥ 2**14 (0x4000),
2. zip alignment of uncompressed `.so` entries (`zipalign -c -P 16`),
3. `GNU_RELRO` end alignment.

The corrected gate below checks all three. It also enumerates whatever
`.so` files the AAB actually contains instead of hard-coding
`arm64-v8a` (this repo is arm64-only by `abiFilters`, but the gate
should not assume it), and it fails if there are zero `.so` files —
a vacuous pass is a bug.

## 2. `release.yml` (draft text — Glenn applies)

```yaml
# .github/workflows/release.yml — LexiForge release gate (DRAFT text; Glenn applies)
name: Release

on:
  push:
    tags: ["v*.*.*"]
  workflow_dispatch:

permissions:
  contents: write

concurrency:
  group: release-${{ github.ref }}
  cancel-in-progress: false

jobs:
  build-signed-aab:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4  # SHA-pin per GC-P6 before landing
      - uses: actions/setup-java@v4  # SHA-pin per GC-P6 before landing
        with:
          distribution: temurin
          java-version: "17"
      - uses: android-actions/setup-android@v3  # SHA-pin per GC-P6 before landing
      - uses: gradle/actions/setup-gradle@v4  # SHA-pin per GC-P6 before landing
      - name: Install pinned Android toolchain
        run: sdkmanager "platforms;android-36" "build-tools;36.0.0" "ndk;28.2.13676358" "cmake;3.22.1"
      - name: Build release AAB
        run: ./gradlew :app:bundleRelease
        working-directory: android
      - name: Verify 16 KB ELF alignment (every PT_LOAD, zip, RELRO)
        run: python3 scripts/check_16kb_alignment.py app/build/outputs/bundle/release/app-release.aab
      - name: Verify zip alignment
        run: ${ANDROID_SDK_ROOT}/build-tools/36.0.0/zipalign -c -P 16 -v 4 app/build/outputs/bundle/release/app-release.aab
      - name: Release manifest
        run: |
          {
            echo "versionCode=$(grep -m1 versionCode android/app/build.gradle.kts)"
            echo "git SHA=${{ github.sha }}"
            echo "AAB SHA-256=$(sha256sum app/build/outputs/bundle/release/app-release.aab | cut -d' ' -f1)"
          } >> "$GITHUB_STEP_SUMMARY"
```

Notes on the YAML:

- **SHA-pin all four actions per GC-P6/D1 before landing** (the
  `# SHA-pin` comments mark the spots; resolve the pins at apply time,
  do not paste floating tags).
- **`paths:` + `concurrency:` per G3-1/G3-2** are the shapes above
  (tag + `workflow_dispatch` triggers; `cancel-in-progress: false` —
  a release in flight is never cancelled by a newer push).
- **Toolchain line is provisional:** `platforms;android-36` /
  `build-tools;36.0.0` assume PB-P3 (API 36 cascade) has landed, and
  `ndk;28.2.13676358` is a placeholder for whatever NDK PB-D1 settles
  — do not land it unexamined; confirm the exact r28 revision
  available from `sdkmanager --list` at build time. If PB-P3 has not
  landed when this is applied, keep the 35 toolchain from `ci.yml`
  and flip it with PB-P3.
- **Signing is not in this job yet.** No `signingConfig`, no keystore,
  no CI secret exists anywhere (PB-m3; decision D2 is Glenn's call).
  Until D2 lands, `bundleRelease` produces an **unsigned** AAB and the
  job proves the build + gate only. Do not invent secret names — per
  GD-M5, no literal secret name goes into any draft until Glenn names
  the real one. When D2 lands, the signing shape is the house pattern
  (Tagger / IndiOSINT / Atlas): an env-gated `signingConfigs {
  release { … } }` block reading the keystore path/passwords from
  environment variables (never from committed files), wired only onto
  the `release` buildType, with the release build **failing closed**
  (no silent fallback to the debug keystore — Tagger's
  fallback-to-debug shape is the anti-pattern; Atlas's fail-closed
  comment is the pattern). Upload key: 4096-bit RSA generated once via
  the book's `keytool` command (Pack 6 §7), stored as an encrypted
  offline backup + a base64 CI secret.
- **Mapping/symbols are not in this job yet.** `debugSymbolLevel`
  and the `mapping.txt` archive step belong to PB-P5, which lands its
  pieces with this release job — coordinate, do not duplicate.

## 3. `scripts/check_16kb_alignment.py` (draft text — lands with the workflow)

```python
# scripts/check_16kb_alignment.py — corrected Pack 9 gate (parse, not substring)
# Usage: python3 scripts/check_16kb_alignment.py <aab-path>
# Fails the job unless EVERY 64-bit .so in the AAB passes all three Google checks:
#   (1) every PT_LOAD p_align is 0x4000 or a multiple of it (2**14+),
#   (2) GNU_RELRO end address is 16 KB aligned, or no writable data follows
#       RELRO in the same LOAD segment, (3) the .so is present at all.
# Zip alignment is checked separately by `zipalign -c -P 16` (see release.yml).
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

LOAD_RE = re.compile(r"^\s*LOAD\s+0x[0-9a-f]+\s+0x[0-9a-f]+\s+0x[0-9a-f]+\s+0x[0-9a-f]+\s+0x[0-9a-f]+\s+\S+\s+0x([0-9a-f]+)\s*$")
RELRO_RE = re.compile(r"^\s*GNU_RELRO\s+0x[0-9a-f]+\s+0x([0-9a-f]+)\s+0x[0-9a-f]+\s+0x[0-9a-f]+\s+0x([0-9a-f]+)\s+\S+\s+0x[0-9a-f]+\s*$")

def segments(so_path: Path):
    out = subprocess.check_output(
        ["llvm-readelf", "-lW", str(so_path)], text=True
    )
    loads, relro = [], None
    for line in out.splitlines():
        m = LOAD_RE.match(line)
        if m:
            loads.append(int(m.group(1), 16))
        m = RELRO_RE.match(line)
        if m:
            relro = (int(m.group(1), 16), int(m.group(2), 16))
    return loads, relro

def main() -> int:
    aab = Path(sys.argv[1])
    failures: list[str] = []
    with zipfile.ZipFile(aab) as z:
        sos = [n for n in z.namelist() if n.endswith(".so")]
    if not sos:
        print("FAIL: no .so files found in AAB — gate cannot pass vacuously")
        return 1
    with tempfile.TemporaryDirectory() as tmp:
        for name in sos:
            with zipfile.ZipFile(aab) as z:
                data = z.read(name)
            so_path = Path(tmp) / Path(name).name
            so_path.write_bytes(data)
            loads, relro = segments(so_path)
            if not loads:
                failures.append(f"{name}: no PT_LOAD segments parsed")
                continue
            for align in loads:
                if align < 0x4000 or align % 0x4000 != 0:
                    failures.append(f"{name}: PT_LOAD p_align 0x{align:x} < 0x4000")
            if relro is not None:
                virt, memsiz = relro
                if (virt + memsiz) % 0x4000 != 0:
                    failures.append(
                        f"{name}: GNU_RELRO end 0x{virt + memsiz:x} not 16 KB aligned"
                    )
            print(f"OK {name}: {len(loads)} PT_LOAD, aligns "
                  f"{[hex(a) for a in loads]}, RELRO end "
                  f"{hex(relro[0] + relro[1]) if relro else 'none'}")
    if failures:
        print("FAIL: 16 KB alignment gate failed:")
        for f in failures:
            print(f"  - {f}")
        return 1
    print("ALL .SO LIBRARIES PASSED 16 KB ALIGNMENT GATE")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
```

Notes on the script:

- `llvm-readelf -lW` (wide output, one segment per line) is what the
  regexes assume — plain `readelf -l` wraps 64-bit entries over two
  lines and breaks line parsing (the fourth, unlisted way the book's
  gate is fragile). `llvm-readelf` ships with the NDK toolchain;
  `readelf` from binutils also works if `-W` is passed.
- The gate enumerates every `.so` in the AAB (no hard-coded ABI) and
  fails if there are zero `.so` files.
- The RELRO check as written requires the RELRO end to be 16 KB
  aligned. Google's rule allows the alternative "no writable data
  follows RELRO in the same LOAD" — if a real `.so` ever trips the
  strict form while satisfying the alternative, relax the check to
  test the alternative explicitly rather than weakening the gate to
  LOAD-only.

## 4. Acceptance

- Workflow runs on a `v*` tag (and on `workflow_dispatch`).
- Gate fails on a deliberately 4 KB-aligned fixture `.so` (prove it
  can go red) and passes on the real AAB.
- Manifest row (versionCode, git SHA, AAB SHA-256, gate output)
  appears in the run summary.
- `bundleRelease` runs green end-to-end on the tag run (unsigned
  until D2 lands — the job proves build + gate, not signing).

## 5. Decisions needed (Glenn's call — not settled here)

- **D3 — release.yml adoption order:** Atlas #10 vs LexiForge K2 vs
  HuntingDog. Which repo's release workflow lands first, and does
  one Glenn apply session carry several?
- **D12 — adopt the corrected gate shape:** approve §2–§3 as the
  gate (vs the book's as-printed gate, which is broken per §1).
- **D2 — upload key** (PB-m3 / PB-P6): generate the 4096-bit RSA
  upload key and name the CI secret. Nothing can ship to Play until
  this lands; the gate job is still worth landing first because it
  proves build + alignment without signing.
- **D4 — versionCode scheme** (PB-m2 / PB-P6): `versionCode` is still
  1 and `versionName` `0.1.0-alpha`; Pack 6's deterministic derivation
  (`major*10000 + minor*100 + patch`, or CI run number) is unadopted.
  The first real Play upload needs a scheme first, or Play rejects
  the second upload for a reused versionCode. The manifest step in
  §2 prints the current versionCode so the gap stays visible.
- **PB-D1 — NDK r28 vs stay on r27** (PB-P4, after this gate):
  preferred is bumping `ndkVersion` to r28+ (aligns by default,
  including the STL `.so`); fallback is staying on r27 and letting
  this gate prove `libc++_shared.so`. The gate must verify the flag's
  actual effect on the shipped `.so` files rather than assume it —
  PR #46's `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON` flag is the
  *only* alignment mechanism for the own-built lib, does not touch
  prebuilt AAR `.so` files, and its comment over-claims coverage
  (PB-m4 — fixed in PB-P4, not here).

## 6. Sequencing

1. This spec (PB-P2) — docs PR, merges under the normal rule.
2. Glenn applies `release.yml` + the gate script in one session
   (with the M18 `ci-workflow.patch` base; SHA-pin actions per GC-P6
   at apply time; confirm the r28 NDK revision from
   `sdkmanager --list`).
3. PB-P4 (16 KB fix: correct the flag comment, add the explicit
   `target_link_options` in `CMakeLists.txt`, NDK decision PB-D1) —
   measured red→green by this gate.
4. PB-P5 (release block: `isShrinkResources`, `debugSymbolLevel`,
   `@Keep` audit, `mapping.txt` archive) lands its CI pieces with
   this release job; PB-P6 (versionCode scheme + signing) unblocks
   the first signed upload.

## 7. Files this spec covers (when applied)

- `.github/workflows/release.yml` (new — Glenn applies).
- `scripts/check_16kb_alignment.py` (new — lands with the workflow).
- Nothing else: no Gradle, manifest, or source change is part of
  PB-P2. Do not bundle PB-P3 (API 36 cascade), PB-P4 (16 KB fix),
  PB-P5 (R8/symbols), or PB-P6 (versioning/signing) into the apply.
