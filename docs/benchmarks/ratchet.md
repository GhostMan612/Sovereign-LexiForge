# Benchmark ratchet (PF-7)

## The rule (adopted)

PF-7 adopts the §9.3 ratchet from the testing-qa-10pack audit (TQ-P9 note):
**measure first, floor at measured, raise per PR — never a global 80% gate
day one.** A benchmark or coverage number becomes a gate only after a
measured floor exists, and the floor moves only when a PR measures better
and updates it in the same PR. This doc is the floor's home.

## What PF-7 built

- **`:microbenchmark` module** — the Android Studio "Benchmark >
  Microbenchmark" wizard shape (`androidx.benchmark:benchmark-junit4:1.2.4`,
  `AndroidBenchmarkRunner`, `debug { isDebuggable = false }`). Benchmarks
  live in `src/androidTest` and measure code in **`:benchmarkable`**, the
  library module holding the pure-Kotlin hot paths (first resident:
  `LyricSyllableCounter`, moved byte-identical from `:app`, same Kotlin
  package, so no call site changed). Only code with no Android, Room, or
  network dependency belongs in `:benchmarkable`; `FastPathRouter` (582
  lines, depends on `LexiconRepository` + `VoiceOutputEngine`) was
  deliberately NOT moved — moving it would be a refactor, not a benchmark.
- **ETL benchmarks** (`etl/test_benchmarks.py`, pytest-benchmark 5.3.1):
  `parse_arpabet`, `split_syllables_orthographic`, and the PF-8
  `ingest_oewn` executemany path (200 synsets, ~11k edges, fake `wn`
  module, `pedantic` with a per-round table reset so each round measures
  the ingest, not leftover rows). Fixed fixtures, no network, no
  randomness — the same input every run.
- **This doc** — the ratchet record.

## ETL baselines (measured, not yet a floor)

Measured on this VM (Linux, AMD EPYC 9D25, Python 3.12.3, pytest-benchmark
5.3.1, `pytest etl/test_benchmarks.py --benchmark-only -q`, 2026-12-07).
These numbers are **indicative, not the floor**: CI runs Python 3.11 on a
different machine, and this shared host is noisy — the same benchmark's
median moved ~10% between back-to-back runs here (parse_arpabet 2.51 ms,
then 2.21 ms, then 2.20 ms). The floor is the **first green CI run** of
`etl/test_benchmarks.py`; the median from that run, per benchmark, is the
floor until a PR measures better and updates it.

| Benchmark (per round) | Work | Median | IQR | Rounds |
| --- | --- | --- | --- | --- |
| `test_bench_parse_arpabet` | 200 ARPAbet lists | ~2.2 ms | ~0.6–1.2 ms | ~300 |
| `test_bench_split_syllables_orthographic` | 200 (lemma, count) pairs | ~0.70 ms | ~0.06–0.39 ms | ~1200 |
| `test_bench_ingest_oewn_executemany` | 200 synsets, ~11k SYN edges | ~17.1 ms | ~5.0 ms | 5 |

## Microbenchmark baselines (no floor yet)

No device number exists yet — the benchmarks only run on a physical device
(the library refuses emulators). First Moto G run sets the floor:

```sh
./gradlew :microbenchmark:connectedCheck
# JSON reports: android/microbenchmark/build/outputs/
#   connected_android_test_additional_output/debugAndroidTest/connected/<device>/
```

Record the medians from that run in the table below (same shape as the ETL
table) in the same PR that runs it. Until then there is no microbenchmark
gate at all — only the existence of the module and its three benchmarks
(`countBulk` dictionary-backed, `countBulk` estimated-fallback,
`count` per-word lookup, all over one fixed 96-word lyric, expected total
144).

## The open threshold (Glenn's call)

PF-m8 leaves the single-threshold value unreconciled: **15% / 20% / 20–25%**
spread across the audit sources. Options:

- **15%** — catches small regressions, but the ETL medians above moved
  ~10% run-to-run on a noisy host, so 15% will flake-fail on CI unless the
  comparison also requires the regression to exceed the IQR.
- **20% (recommended)** — the middle of the spread, above the observed
  run-to-run noise, below the level where a real 1.25x regression would
  slip through. Conventional for small benchmarks on shared runners.
- **25%** — quietest, but a genuine 20% regression in `ingest_oewn` (the
  PF-8 path) would pass unnoticed.

Recommendation: **20% on the median**, compared against the floor in this
doc. Not built here — the value is Glenn's call, and there is no CI floor
to compare against until the first green CI run anyway.

## CI half (Glenn-applies — workflow file, not built here)

Extends the M18 patch in `.github/workflows/ci.yml` (this VM's token 403s
on workflow files). Proposed job shape, for Glenn to approve:

```yaml
benchmark-ratchet:
  runs-on: ubuntu-latest
  steps:
    - uses: actions/checkout@v4
    - uses: actions/setup-python@v5
      with: { python-version: "3.11" }
    - run: pip install -r etl/requirements.txt -r etl/requirements-dev.txt
    - run: python -m pytest etl/test_benchmarks.py --benchmark-only -q
             --benchmark-json=benchmarks.json
    # Compare each median in benchmarks.json against the floor recorded
    # above; fail if any median regresses by more than the threshold
    # Glenn picks. First green run: commit its medians as the floor.
    - uses: actions/upload-artifact@v4
      with: { name: etl-benchmarks, path: benchmarks.json }
```

No coverage gate is added here — S11/TQ-P9 uses the same ratchet shape for
a different metric and is tracked separately.

## What PF-7 did not do

- Macrobenchmark / cold-start (PF-5): blocked on Kotlin P2 (minified
  release to profile); PF-5 stays blocked.
- Any threshold enforcement in CI: needs the threshold decision + a CI
  floor first (both above).
- Device numbers: the `:microbenchmark` module has never run on a device;
  its first Moto G run is Glenn-side.

## Device-only measurements (PF-M10, PF-m7) — procedure, numbers pending

These two cannot be measured from the VM — both need a Moto G Perfetto
run. The measurement mechanism already exists; this section specifies
the run so the numbers land here in the same PR that measures them.

### PF-M10 — G1-1/G1-3 draw-cache quantification

- G1-1 is the `drawWithCache` invalidation in
  `MindMapStudioScreen.kt`: edge paths rebuild only when an input they
  read (nodes, edges, draggingId) changes; pan/zoom never rebuilds them
  (Q1 withTransform). The gesture path is sliced in Perfetto:
  `LexiForge.mindmap.gesture` (pan/zoom) and
  `LexiForge.mindmap.nodeDrag` (node drag).
- Run: open a map with ~20 nodes / ~30 edges on the Moto G, record a
  Perfetto trace while panning, zooming, and dragging one node for
  ~10 s each. Record per-slice **p50 / p95 frame time** and the
  **cache-rebuild count** (how often the `drawWithCache` block itself
  re-runs vs the per-frame `onDrawWithContent`).
- G1-3 is the live-drag edge rebuild (one hoisted `Path`, `rewind()`,
  no allocation) — same trace, `nodeDrag` slice.
- First measured medians become the floor in the table below (same
  ratchet rule as the ETL baselines above).

| Slice | Gesture | p50 | p95 | Cache rebuilds / 10 s |
| --- | --- | --- | --- | --- |
| `LexiForge.mindmap.gesture` | pan/zoom | — | — | — |
| `LexiForge.mindmap.nodeDrag` | node drag | — | — | — |

### PF-m7 — overdraw

- No overdraw figure exists. Measure on the Moto G with the system
  **Debug GPU overdraw** developer option (Settings → Developer
  options → Debug GPU overdraw → Show overdraw areas) on the Mind Map
  and Dossier screens, plus a Perfetto GPU slice for the same
  interaction as PF-M10 above.
- Record: the worst overdraw band per screen (blue 1x / green 2x /
  light-red 3x / dark-red 4x+) and which layer causes it (dot grid,
  card surfaces, overlapping chips). A band above 3x on a screen that
  scrolls or drags is the regression signal; record it here before
  fixing, per the ratchet rule.

### TQ-m8 — Pack 8 load shape (scope correction, 8 Dec 2026, C2-B13)

Pack 8's HTTP load shape has no in-repo target: the app exposes no HTTP
server (zero `k6` / `locust` hits repo-wide), so there is nothing to load
with an HTTP load generator. Do not file it as an HTTP load test — the
scope correction is that the applicable load shape for this app is
on-device, and it already lives in this doc:

- **Frame time p50 / p95:** PF-M10 above (Perfetto slices
  `LexiForge.mindmap.gesture` / `LexiForge.mindmap.nodeDrag`, table
  pending the first Moto G run).
- **Memory (RSS):** the `LexiForgeMemory` meminfo log line
  (`LexiForgeApp.onTrimMemory` + `MemoryPressureLog`, PF-4) — one line
  per trim event, so a before/after-backgrounding comparison is a
  `adb logcat -s LexiForgeMemory` grep instead of a fresh dumpsys run.
  Record RSS from the same Moto G session as the PF-M10 trace:

| Session | PSS / RSS after 10 s pan/zoom | RSS after background + trim | Notes |
| --- | --- | --- | --- |
| (first Moto G run) | — | — | — |

Until that run, TQ-m8's measurement half is procedure-only, same as
PF-M10 / PF-m7. The HTTP-load half is closed by this correction, not by
a measurement.
