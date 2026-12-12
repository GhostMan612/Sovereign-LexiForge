# Third-Party Licenses

Human-readable inventory of every third-party component Sovereign LexiForge
ships, downloads, or builds with — name, version/pin, license, source.
No component is NOASSERTION in this file: where a license is unelected or
unverified, the file says so instead of assigning one.

LexiForge's own code is MIT (`LICENSE`, Copyright (c) 2026 Glenn Lee Clark
IV / GhostMan612). That MIT license does **not** relicense any dataset,
model weight, or third-party component listed here — each retains its own
terms. This file is the record; the in-app surface is Settings → Appearance
→ "Open source licenses" (asset `android/app/src/main/assets/licenses/
third-party-notices.txt`, same content in plain text).

Status notes: this file is the LC-P1 notices pack (audit #19). Two items it
records are **open decisions, not settled here**:

- **LC-D1 — PRO tier disposition (Glenn's call).** The PRO model tier is
  under the Qwen Research License (non-commercial only). This file records
  those terms as they are; it does not resolve whether PRO stays, goes, or
  is re-licensed.
- **D5 — lexicon share-alike boundary (needs qualified review).** Whether
  the bundled lexicon database itself is share-alike under CC BY-SA 4.0 is
  an open legal question, flagged not decided.
- **LC-M2 — license governance, doc half closed (C2-B06).** The root
  `NOTICE` file and this inventory exist; SPDX headers are present
  repo-wide (206 files matched `SPDX-License-Identifier` in a repo-wide
  code search at main `978b5848`). Still open as code/workflow follow-ups,
  not docs: AboutLibraries is not wired; no CI license check exists (a
  workflow edit — Glenn's browser); no SBOM (LC-P8).

## 1. AI models (downloaded at runtime from Hugging Face, not shipped in the APK)

| Tier | Model | License | Source |
|---|---|---|---|
| LITE | Qwen2.5-0.5B-Instruct-GGUF, `qwen2.5-0.5b-instruct-q4_k_m.gguf` | Apache-2.0 | https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF |
| BALANCED | Qwen2.5-1.5B-Instruct-GGUF, `qwen2.5-1.5b-instruct-q4_k_m.gguf` | Apache-2.0 | https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF |
| PRO | Qwen2.5-3B-Instruct-GGUF, `qwen2.5-3b-instruct-q4_k_m.gguf` | **Qwen Research License (non-commercial only)** | https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF |

Per-tier SHA-256 pins live in code (`ModelCatalog.kt`, `expectedSha256`,
verified against the Hugging Face LFS oids by PR #54). The Qwen Research
License Agreement (19 Sep 2024) grants rights **for non-commercial purposes
only** (§2a; research or evaluation only), requires a separate license for
commercial use (§2b), and requires redistributors to ship a Notice file
with the following text (§3c):

> Qwen is licensed under the Qwen RESEARCH LICENSE AGREEMENT,
> Copyright (c) Alibaba Cloud. All Rights Reserved.

That notice text is also carried in the root `NOTICE` file. §4b ("Built
with Qwen" / "Improved using Qwen" display when outputs train or improve a
distributed model) has no counterpart in the app today — it binds only if
the app's outputs are used to train or improve a distributed model.

The tier licenses are also surfaced in-app at the model-download screen
(`GgufTier.license` in `ModelCatalog.kt`, shown in the "Recommended"
line — LC-M1), so the PRO restriction is visible at the point of
download, not only here.

## 2. Native code (built into the APK)

| Component | Pin | License | Source |
|---|---|---|---|
| llama.cpp | FetchContent `GIT_TAG b1b770d90d94cad9e9ea5b993bdbc383a522fb28` (`android/app/src/main/cpp/CMakeLists.txt`) — full commit SHA, resolves tag `v1.0.0-b12359-b1b770d` (verified live via the GitHub API at apply time; closes the LC-M3 pin half) | MIT — © 2023-2026 The ggml authors | https://github.com/ggml-org/llama.cpp |
| Bundled SQLite (via `androidx.sqlite:sqlite-bundled:2.6.2`) | SQLite **3.50.1** (verified from the published AAR; not 3.46.0) | Public Domain | https://sqlite.org |

The llama.cpp LICENSE lives only in the Gradle build directory at
configure time; this file is the in-repo record of its MIT terms and
copyright line. The full text is vendored at
`android/app/src/main/assets/licenses/llama.cpp-MIT.txt`, copied
verbatim from the LICENSE at the pinned commit (verified live via the
GitHub API 2026-12-08 — LC-M3 MIT half closed). The fetch is pinned by
full commit SHA (see the row above), so the fetched source is
bit-identical by construction.

## 3. Android / Kotlin dependencies (Gradle, `android/app/build.gradle.kts`)

All Apache-2.0 unless stated. Build plugins (AGP 8.7.3, Kotlin 2.2.10,
KSP 2.2.10-2.0.2) are Apache-2.0.

| Dependency | Version | License |
|---|---|---|
| `androidx.compose:compose-bom` | 2025.01.00 | Apache-2.0 — BOM-resolved versions, verified live from the Google Maven POM 2026-12-08 (LC-m7): `ui` 1.7.6, `ui-graphics` 1.7.6, `ui-tooling-preview` 1.7.6, `material3` 1.3.1, `material-icons-extended` 1.7.6, `ui-tooling` (debug only) 1.7.6 |
| `androidx.core:core-ktx` | 1.15.0 | Apache-2.0 |
| `androidx.core:core-splashscreen` | 1.0.1 | Apache-2.0 |
| `androidx.tracing:tracing-ktx` | 1.3.0 | Apache-2.0 |
| `androidx.activity:activity-compose` | 1.9.3 | Apache-2.0 |
| `androidx.documentfile:documentfile` | 1.0.1 | Apache-2.0 |
| `androidx.lifecycle:lifecycle-runtime-ktx`, `lifecycle-runtime-compose`, `lifecycle-viewmodel-compose` | 2.8.7 | Apache-2.0 |
| `androidx.room:room-runtime`, `room-ktx`, `room-compiler` (KSP) | 2.8.5 | Apache-2.0 |
| `androidx.sqlite:sqlite-bundled` | 2.6.2 | Public Domain (SQLite 3.50.1) — see §2 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.9.0 | Apache-2.0 |
| `com.squareup.okhttp3:okhttp` | 4.12.0 | Apache-2.0 |
| `androidx.compose.ui:ui-tooling` (debug only) | BOM-resolved | Apache-2.0 |

A version catalog exists (`android/gradle/libs.versions.toml`, the single
source of truth for direct versions since the P10 move); no Gradle
lockfile exists in-repo, so the transitive closure is still unverifiable
from the repo (LC-m4) and is a job for the SBOM generation (LC-P8), not
for this hand-written inventory.

### Test-only dependencies (not shipped in the APK)

| Dependency | Version | License |
|---|---|---|
| `junit:junit` | 4.13.2 | EPL-1.0 — test-only; no distribution obligation in the APK |
| `io.mockk:mockk` | 1.13.12 | Apache-2.0 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | 1.9.0 | Apache-2.0 |
| `org.json:json` | 20240303 | Public Domain (per the 20240303 POM; the historical JSON License — "Good, not Evil" — does not appear in it). Test-classpath only: main-source `org.json` imports resolve against `android.jar`. The jar itself (78,332 bytes, 42 files) contains no embedded LICENSE/NOTICE/COPYING file (inspected 2026-12-08 — LC-m2 closed); the POM declares Public Domain with the license URL https://github.com/stleary/JSON-java/blob/master/LICENSE, and the jar MANIFEST's `Bundle-License` points to the same URL. |
| `com.squareup.okhttp3:mockwebserver` | 4.12.0 | Apache-2.0 |
| `org.xerial:sqlite-jdbc` | 3.46.1.3 | Apache-2.0 |

## 4. ETL dependencies (Python, `etl/requirements*.txt`)

Full audit with first-level transitives: `etl/LICENSES.md` (LC-P7).
Summary of directs:

| Package | Pinned | License |
|---|---|---|
| `wn` | 1.1.1 | MIT (© 2020 Michael Wayne Goodman) |
| `wordfreq` | 3.1.1 | Apache-2.0 (code); data CC BY-SA 4.0 — see §5 |
| `pyphen` | 0.19.0 | **LGPL-2.1-or-later** (elected LC-P9 / LC-D2, 2026-12-06) — of `GPL-2.0-or-later OR LGPL-2.1-or-later OR MPL-1.1`. Build-time only. |
| `pytest` | 9.2.0 | MIT (dev) |
| `Pillow` | 13.0.0 | MIT-CMU (dev) |
| `numpy` | 2.4.6 | BSD-3-Clause AND 0BSD AND MIT AND Zlib AND CC0-1.0 (dev) |
| `soundfile` | 0.14.0 | BSD-3-Clause (dev) |
| `imageio-ffmpeg` | 0.8.2 | BSD-2-Clause (package) + **GPL-3.0 FFmpeg binary**, build-host only (dev) |

The imageio-ffmpeg binary's license class was corrected 2026-12-08
(LC-m12): the 0.8.2 wheel ships ffmpeg 9.0.2 built with
`--enable-gpl --enable-version3` (GPL-3.0), verified live via
`ffmpeg -buildconf` — the earlier "LGPL FFmpeg binary" record was
wrong. The binary is build-host only (it encodes the SFX OGGs in
`etl/generate_audio_assets.py`); it is never shipped in the APK, and
a GPL tool's output is not a GPL derivative, so the class changes
nothing about the shipped artifacts — it only has to be recorded
correctly. Pinned by a change-detector test in
`etl/test_generate_audio_assets.py` (`test_bundled_ffmpeg_license_class_is_gpl`),
which fails if a future imageio-ffmpeg version ships a
differently-licensed binary. (pip-licenses sees BSD-2-Clause for the
package itself; the GPL binary is a separate, manually verified
record.)

The QLoRA training set is pinned in `etl/requirements-train.txt`
(LC-m6 / LC-P11): torch 2.15.0, transformers 5.27.0, peft 0.22.0,
trl 1.19.0, datasets 5.2.0, bitsandbytes 0.50.2, accelerate 1.16.0
(latest on PyPI 2026-12-08, mutually compatible per the declared
ranges; training-only, CUDA host — no CI job installs it, and the pins
are PyPI-metadata resolution, NOT install-verified — see the file
header). No AGPL anywhere. No CC-BY-NC anywhere.

## 5. Lexicon data (ETL inputs → bundled `lexicon.db`)

| Source | License | Notes |
|---|---|---|
| English Wiktionary via Kaikki | CC BY-SA 4.0 + GFDL 1.3 | Attribution in `docs/releases/v0.2.0-alpha.md` ("Attribution & Licensing") and in-app via the licenses screen. Share-alike boundary for the bundled DB itself: open question (D5). |
| CMUdict | BSD-2-Clause | |
| Open English WordNet (OEWN, `oewn:2024`) | CC-BY 4.0 (+ Princeton WordNet notice) | |
| wordfreq data (Zipf ranks) | CC BY-SA 4.0 | Numeric ranks only; whether CC BY-SA attaches to derived numeric facts is a legal question, flagged not decided. |

The shipped lexicon's `db_meta` records `built_at`, `schema_version`,
`word_count`, plus `etl_source:*` provenance rows (input name, format,
SHA-256, entry count — written by `build_lexicon.py`
`record_input_provenance` since C2-B02) — and, since C2-B22,
`etl_license:<name>` rows carrying each source's license terms
(written by `record_source_licenses`, called from both the staged and
legacy provenance writers — LC-M4 / LC-P4 closed: source identity,
version, AND license terms now reach the artifact).

## 6. Fonts (bundled, in-APK attribution already landed)

| Family | License | Notes |
|---|---|---|
| Inter 3.019 (Regular, Medium, SemiBold, Bold) | SIL Open Font License 1.1 | © 2016-2020 The Inter Project Authors. Full text packaged at `android/app/src/main/assets/licenses/fonts-OFL-1.1.txt`, readable in-app via Settings → Appearance → "Font licenses". |
| Noto Serif 2.004, Noto Sans Mono 2.006 (© 2015 Google LLC) | SIL Open Font License 1.1 | Same packaged notice. Versions read from the bundled files' name tables (LC-m1, 2026-12-08); no Reserved Font Name declared for either family (verified against the upstream OFL texts — LC-m1 / LC-P12 closed). |

## 7. Visual + audio assets

- **Supplied bitmaps** (splash / loading / backgrounds / emblem / launcher
  PNGs, Play Store graphics) and the **era crests** (`res/drawable/crest_*.xml`,
  adaptive launcher): supplied in the Sovereign LexiForge visual asset
  pack (PR #45, master-owned); **no author or license is recorded
  in-repo** (LC-m3 — open for the bitmaps and crests). Per-class
  provenance is recorded in `docs/assets-pack-13-manifest.json`
  ("provenance"). Note the crests are NOT the output of
  `etl/generate_visual_assets.py` — that generator is archived and
  would overwrite them with legacy procedural art if forced.
- **Six SFX cues** in `res/raw/` (`sfx_word_open`, `sfx_node_bloom`,
  `sfx_pin_snap`, `sfx_syllable_tick`, `sfx_voice_wake`, `sfx_voice_done`):
  synthesized in-repo by `etl/generate_audio_assets.py` (numpy synthesis
  + ffmpeg libvorbis encode, MIT). Regeneration verified 2026-12-08:
  4/6 reproduce PCM-identically from the current script +
  imageio-ffmpeg 0.8.2 (ffmpeg 9.0.2); `sfx_word_open` and
  `sfx_pin_snap` differ in decoded PCM (both use the seeded noise
  click; numpy-version drift ruled out — identical PCM across numpy
  2.4.6/2.5.5 — so the synthesis changed since the shipped files were
  generated, or they were hand-tweaked). LC-m3 stays open for those
  two cues' exact provenance. The generator itself was fixed in the
  same pass: its ffmpeg temp file must end in `.ogg` (ffmpeg 9 cannot
  infer the muxer from a `.ogg.tmp` name), or regeneration fails
  outright.

## 8. Adapted third-party code (REA auto-copy, 7 Dec 2026)

In December 2026 the REA review (pass 2) identified reusable
permissively-licensed code in three projects; 13 items were adapted into
LexiForge in 13 PRs (#160–#164, #166–#173; merged 7 December 2026, main `d1490e27`).
Each adaptation is a Kotlin/Python re-implementation of the source's
design; small elements kept verbatim for traceability (e.g. Wikipedia's
reading-list status constants) are marked as such in the in-file
headers, which name the source project, license, and pinned HEAD. The
entries below are the file-level attribution record the MIT and
Apache-2.0 licenses require. Licenses re-verified live at the stated
HEADs 2026-12-11 (REA pass 3).

| Project | What was adapted (PRs) | License | Source |
|---|---|---|---|
| PocketPal AI (`a-ghorbani/pocketpal-ai`) | P4 resumable download engine — persistent resumable transport with range requests, retry/backoff, stall give-up (#169). LexiForge added SHA-256 verification of every downloaded file; PocketPal has none. | MIT — Copyright (c) 2024 Asghar Ghorbani | https://github.com/a-ghorbani/pocketpal-ai — HEAD `d6058acc` (v1.25.1, verified 2026-12-11) |
| QuickDic (`rdoeffinger/Dictionary`, design source `rdoeffinger/DictionaryPC`) | Q1 staged Wiktionary ETL pipeline design — dump → split by language → per-pair builder with pluggable input formats (#166); Q3 sorted-token index over FTS5 (#167); Q4 cheapest-token-first multi-word FTS5 search (#162); Q5 download hardening — zip-slip guard and stuck-download watchdog (#170) | Apache-2.0 — Copyright 2011 Google Inc.; some parts Copyright 2013 Dominik Köppl (per source-file headers at HEAD `0f837292`) | https://github.com/rdoeffinger/Dictionary — HEAD `0f837292`; design source https://github.com/rdoeffinger/DictionaryPC — HEAD `6f07b6de` (COPYING, Apache-2.0), verified 2026-12-11 |
| Wikipedia Android (`wikimedia/apps-android-wikipedia`) | W1 offline cache interceptor (#171); W2 refcounted offline blobs (#172); W3 reading-list status state machine adapted to Studio save-queue states (#161); W4 list ordering (#163); W5 article load state (#160); W6 dossier Section model (#164); W7 search cascade (#168); W8 offline-availability predicate (#173) | Apache-2.0 — © Wikimedia Foundation (the official Wikipedia Android app; its source files carry no per-file copyright header) | https://github.com/wikimedia/apps-android-wikipedia — HEAD `68ad3554`, verified 2026-12-11 |

The MIT license requires the copyright notice and permission notice to be
included in all copies or substantial portions of the software. PocketPal's
full MIT text is vendored verbatim at
`android/app/src/main/assets/licenses/pocketpal-MIT.txt`, copied from the
LICENSE at the pinned HEAD above (1,072 bytes); the in-file headers in the
adapted download files carry the same copyright line. The Apache-2.0
license requires the attribution notices in §4(a)–(b); the adaptations
are marked in-file with source, license, and pinned HEAD, and this file
plus the in-app notices carry the attribution. The full Apache-2.0 text
is at https://www.apache.org/licenses/LICENSE-2.0 (not vendored — no
Apache-2.0 text is vendored in this repo).

## 9. What this file does not cover

- **SBOM** — none exists; generation is LC-P8 (after a release job exists,
  GC-P8). This inventory is human-readable, not a CycloneDX document.
- **Upstream NOTICE files** — see the root `NOTICE` file. No Apache-2.0
  dependency redistributed here was found to carry an upstream NOTICE file
  of its own; if one appears, its contents belong in `NOTICE`.
- **Trademarks** — "LexiForge" brand/name/logo rights are unreserved
  in-repo (decoder row 20); no `TRADEMARKS.md` exists.

