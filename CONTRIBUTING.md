# Contributing & Developer Setup

## Local Toolchain Requirements

- **Android Tooling** (installed under `C:\android` on primary dev host):
  - JDK 17+ (or Android Studio Ladybug+ bundled JBR)
  - Android SDK (`compileSdk 35`, `build-tools`, `platform-tools` / `adb`)
  - Android NDK 27 + CMake 3.22 (required for `android/app/src/main/cpp/` `llama.cpp` JNI build)
- **Python 3.11+**: For `etl/` scripts and `pytest`.

Create `android/local.properties` (gitignored):
```properties
sdk.dir=C:\android\sdk
# NDK version is pinned in android/app/build.gradle.kts (ndkVersion = "27.0.12077973")
```

## Mandatory Verification Gates

Every change must pass both test suites and compile a clean `arm64-v8a` debug APK before committing:

```bash
# 1. Python ETL & Schema Tests (33 tests)
python -m pytest etl -q

# 2. Android JVM Unit Tests (154 active tests, 1 gated cloud test; 155 @Test annotations total) & Debug APK Build
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

## Multi-Device ADB Rule

Always target a specific device serial (`adb -s <SERIAL>`) when multiple phones are connected so sibling test devices are untouched:
```bash
adb devices -l
adb -s ZT4222BMWN install -r android/app/build/outputs/apk/debug/app-debug.apk
```

## Git Hygiene

- Primary branch is `main`.
- Never commit full `.db`, `.db.gz`, `.gguf`, `.onnx`, or raw `.jsonl` corpora (the 196 KB seed `android/app/src/main/assets/lexicon.db` is the sole intentional exception in `.gitignore`).
- Keep CMake `.cxx/` build intermediates gitignored.

## Reconciliation Loop Procedure (GC-P4)

This section is the repo's copy of the merge-loop rules. It amends audit #4
plan Q7; do not write a second competing loop doc elsewhere.

### Draft-PR lifecycle (the only sanctioned sequence)

1. Open the fix as a **draft** PR.
2. Mark it ready for review before any merge attempt — draft PRs cannot be
   merged via the API:
   ```bash
   gh pr ready <number>
   ```
3. Merge **only** when CI is verified green on the PR head **and** the PR is
   MERGEABLE/CLEAN. Never merge on "no run yet" (CI events can lag); red
   stays open. Squash-merge:
   ```bash
   gh pr merge <number> --squash
   ```
4. Verify the merge commit landed on `main` **before** touching the branch:
   ```bash
   gh pr view <number> --json state,mergedAt,mergeCommit
   ```
5. Only then, as a **separate step**, delete the head branch:
   ```bash
   gh pr branch --delete <number>
   ```
   or `git push origin --delete <branch>`.

### FORBIDDEN: the chained delete

The Git & CI/CD Master Handbook Pack 8 §1 prints this one-liner:

```bash
gh pr ready && gh pr merge --squash --delete-branch
```

**Do not paste it into any loop script, prompt, or runbook.** The `&&`
guards only on the merge command's exit code, not on the merge commit being
present and correct on `main`. If the merge succeeds but local state is
wrong (wrong branch, stale ref, wrong remote), the delete still fires.
This is exactly the failure mode of the 4 Dec 2026 PR #23 incident: a
failed draft-PR merge followed by a chained delete removed PR #23's head
branch and auto-closed the PR; the branch had to be restored from
`pull/23/head`. GitHub-side auto-delete of head branches (a repo setting)
is a different mechanism — it fires only after a successful merge, so it
cannot reproduce PR #23 — but whether it is on or off is Glenn's call in
the ruleset settings pass; the CLI chain stays forbidden either way.

### Glenn's Rules 9–12 (standing mandate, 6 Dec 2026)

As recorded in audit #12 (GC-P4), the loop rules are:

- **Rule 9 — token scope.** The token on this VM cannot push edits to
  `.github/workflows/*`; workflow changes are drafted here and applied by
  Glenn from his browser/laptop.
- **Rule 10 — draft PRs must be marked ready.** Draft PRs cannot be merged
  via the API; mark ready first (step 2 above).
- **Rule 11 — never chain a branch delete after a merge.** Confirm the
  merge commit on `main` first, then prune as a separate step (steps 4–5
  above). This is the PR #23 rule.
- **Rule 12 — 2,000 min/month GitHub Actions cap.** Keep CI minutes-aware:
  no minutes-tripling matrices, no gratuitous re-runs; main CI is
  informational only, PR-head green is the gate.

### GX-P2 — graphics decoders and rule lists (GX-M9 correction, fold of audit #8)

Do not cite the 10-pack's 15-row decoder as the whole graphics reference.
It is **not** a superset of the 4-pack's 13-row decoder: 7 rows were fully
dropped, 2 survive only in generalized form, 4 retained, 9 genuinely new.
**Keep both decoders and both rule lists in-repo** — the tables below are
the in-repo copies (source: Android Graphics handbook notes §10.2/§10.4/
§10.7, verified against the Graphics Masterbook; also summarized in
`docs/handbooks/README.md`). Do not "fix" the book by deleting either
table, and do not cite the new decoder for a dropped row — cite the
pack section that still carries the rule instead.

Dropped rows (7, fully gone from the 10-pack decoder): old row 1
(Filament `.filamat` version mismatch — rebuild with exact SDK `matc`;
**the single most important Filament survival rule in the whole set**;
still lives in Pack 1 §1.4's version-lock box — cite that, not the
decoder), old row 3 (Filament 3D view ignores Compose rounded corners —
`TextureView` instead of `SurfaceView`; partly covered by Pack 8's
matrix), old row 4 (mic-RMS glow via
`MaterialInstance.setParameter("pulse", v)`), old row 5 (raw Lottie
`.json` bloats APK — export compressed `.lottie`; still in Pack 2 §2.1),
old row 7 (Lottie vector colors via `LottieDynamicProperties` + `KeyPath`;
still in Pack 2 §2.4), old row 9 (interactive multi-state Lottie,
`dotlottie-android` v2 State Machine; still in Pack 2 §2.3), old row 12
(crisp Canvas labels via `rememberTextMeasurer()` + `drawText()` — **the
G1-3 row, the Root Map labels fix**; still lives in Pack 3 §3.3 — cite
§3.3 for G1-3, not the decoder). Generalized survivors: old row 6
(Lottie lambda scrub) → new row 3; old row 8 (Lottie masks clip wrong on
one GPU) → new row 9.

#### 10-pack decoder (15 rows, §10.2) — measurement / blur / picking / teardown reference

| # | Symptom or goal | Exact API / term to ask for | Pack |
|---|---|---|---|
| 1 | No visibility into live production jank | Wire `JankStats.createAndTrack(window)` + `PerformanceMetricsState` | 4 |
| 2 | FrameMetrics listener causes jank | Pass a dedicated background `HandlerThread` to `addOnFrameMetricsAvailableListener` | 4 |
| 3 | Compose animation drops to 30 FPS | Move read into lambda `graphicsLayer { }` or `offset { }` (Draw/Layout only) | 5 |
| 4 | Custom Canvas triggers GC pauses | Move allocations into `Modifier.drawWithCache { ... onDrawBehind { } }` | 3/5 |
| 5 | Full-screen blur kills FPS on Moto G | Keep `RenderEffect` blur small/static or use translucent scrims over lists | 5 |
| 6 | Filament PBR metals render pitch black | Bake HDRI with `cmgen --format=ktx` and load via `KTX1Loader` | 1/6 |
| 7 | Filament `View.pick()` misses taps | Pass `surfaceView.height - event.y.toInt()` as Y coordinate | 6 |
| 8 | Crash closing Filament / GL screen | Synchronize/block in `onDestroyed`; destroy Assets/View before Engine | 6/8 |
| 9 | Lottie animation stutters on scroll | Use `.lottie` (DotLottie), hardware rendering, pause when off-screen | 2 |
| 10 | `BlendMode.Clear` punches black hole | Set `graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }` | 3/5 |
| 11 | AGSL `RuntimeShader` crashes Android 11 | Gate with `Build.VERSION.SDK_INT >= 33` and provide `Brush` fallback | 3 |
| 12 | Tween snaps awkwardly on re-tap | Switch to interruptible `spring()` / `Animatable` with gesture velocity | 7 |
| 13 | High GPU bandwidth drain (4x red) | Audit with `debug.hwui.overdraw show` and strip redundant backgrounds | 9 |
| 14 | Profiling numbers look terrible | Always run `dumpsys gfxinfo` and JankStats on Release/Benchmark builds | 9 |
| 15 | Native 3D/Filament `.so` fails Play | Link with NDK r27+ `-Wl,-z,max-page-size=16384` and verify via `readelf` | 8 |

Row 11's wording is sloppy: `RuntimeShader` does not exist before API 33,
so on API 31 the failure is a linkage error, not a shader crash — but the
prescribed guard is correct. New rows 1–2 are the G1-1 measurement rows
(wire JankStats, tag the Mind Map route, read the overrun); new row 3 is
the G1-1 fix row in one line; new row 5 is the orb-card blur row; new
row 15 is the first 16 KB row this set has ever printed.

#### Retained 4-pack decoder (13 rows, §10.7) — Filament / Lottie / `drawText` reference

| # | Symptom or goal | Exact API / term to ask for | Pack |
|---|---|---|---|
| 1 | Filament crashes immediately loading `.filamat` | Version mismatch: rebuild with exact SDK `matc` | 1 |
| 2 | 3D GLB model renders pitch-black with no highlights | Missing `IndirectLight` (IBL `.ktx` via `cmgen`) | 1 |
| 3 | Filament 3D view ignores Compose rounded corners | Host in `TextureView` instead of `SurfaceView` | 1 |
| 4 | Need to animate 3D glow intensity from mic RMS | `MaterialInstance.setParameter("pulse", v)` | 1 |
| 5 | Raw Lottie `.json` bloats APK size by megabytes | Export compressed `.lottie` (DotLottie ZIP) | 2 |
| 6 | Lottie animation recomposes whole screen at 60fps | Pass `progress = { progress }` lambda | 2 |
| 7 | Need Lottie vector colors to match Material 3 theme | `LottieDynamicProperties` + `KeyPath` | 2 |
| 8 | Lottie masks/mattes clip wrong on one GPU | Test `RenderMode.SOFTWARE` or simplify mattes | 2 |
| 9 | Interactive multi-state Lottie (idle/hover/tap) | `dotlottie-android` v2 State Machine | 2 |
| 10 | Compose Canvas stutters / triggers GC pauses | Move `Path` / `Brush` to `drawWithCache` + `rewind()` | 3 |
| 11 | `BlendMode.Clear` draws black instead of transparent | `graphicsLayer { CompositingStrategy.Offscreen }` | 3 |
| 12 | Need crisp labels drawn directly on a Canvas chart | `rememberTextMeasurer()` + `drawText()` | 3 |
| 13 | Custom per-pixel neon ripple shader crashes API 31 | Guard `RuntimeShader` with `SDK_INT >= 33` | 3 |

Rows 1–4 are the Filament survival checklist; rows 10–12 are the Canvas
survival checklist; row 11 is the single most likely "why is my glow
black" answer in any of Glenn's Canvas code. Row 10 was closed for Mind
Map edges by PR #18; row 12 is still open for static labels (G1-3).
Row 4 is the Filament-orb mic-RMS row. Row 6 is the Lottie-orb row.

#### Rule lists — Top 10 Golden Rules (§10.4) plus the three dropped 4-pack rules

1. **Measure live jank:** wire JankStats + `PerformanceMetricsState` on every Android app.
2. **Off-main metrics:** run `FrameMetrics` listeners on a dedicated `HandlerThread`.
3. **Defer state reads:** read animation states inside lambda `graphicsLayer { }` / `offset { }`.
4. **Cache draw objects:** allocate `Path` / `Brush` / `Shader` inside `drawWithCache`.
5. **Gate API 31/33 FX:** guard `RenderEffect` (API 31+) and AGSL `RuntimeShader` (API 33+).
6. **Prefer springs:** use velocity-preserving `spring()` over rigid fixed-duration tweens.
7. **SurfaceView for 3D:** use `AndroidExternalSurface` / `SurfaceView` + block on teardown.
8. **Bake IBL + free CPU:** load KTX IBL in Filament and call `releaseSourceData()` after upload.
9. **Audit overdraw:** check `debug.hwui.overdraw` and `dumpsys gfxinfo` on Release builds.
10. **Automate visuals:** run Paparazzi/Roborazzi screenshot tests + 16 KB ELF gate in CI.

Rules 3–5 are the LexiForge Canvas rules (PR #18 implemented 3–4 for the
Mind Map; 5 is the blur/AGSL gating work). Rules 1–2 and 9–10 are the
measurement rules. Rules 7–8 are Filament-only and bind only if the 3D orb
is adopted. **Dropped from the 4-pack's Top 8 — retained here, do not
lose them:** the `matc`-to-SDK version-lock rule (old rule 1; still Pack 1
§1.4's box — keep citing that), the "prefer `.lottie` over `.json`" rule
(old rule 3), and the "destroy native handles" rule (old rule 8, partly
covered by new rule 7).

### Undo: check the merge shape first

History already contains both merge shapes. Merges #1–#7 are true
two-parent merge commits; every merge after #7 is a single-parent squash
commit. Before reverting PR #N, check which shape it was:

- Squash commit: `git revert <sha>`.
- Merge commit (PRs #1–#7): undo needs `git revert -m 1 <sha>` — which
  then blocks re-merging the branch unless the revert is itself reverted —
  or one revert per commit on the merged branch (PR #1 carries 8 commits
  on its second parent, so it cannot be reverted as one).

`git revert` is the only sanctioned undo for pushed `main`. Never
force-push `main`. `--force-with-lease` is for rebased PR branches only.
