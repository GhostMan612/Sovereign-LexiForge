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

## 2. Native code (built into the APK)

| Component | Pin | License | Source |
|---|---|---|---|
| llama.cpp | FetchContent `GIT_TAG b1b770d90d94cad9e9ea5b993bdbc383a522fb28` (`android/app/src/main/cpp/CMakeLists.txt`) — full commit SHA, resolves tag `v1.0.0-b12359-b1b770d` (verified live via the GitHub API at apply time; closes the LC-M3 pin half) | MIT — © 2023-2024 The ggml authors | https://github.com/ggml-org/llama.cpp |
| Bundled SQLite (via `androidx.sqlite:sqlite-bundled:2.6.2`) | SQLite **3.50.1** (verified from the published AAR; not 3.46.0) | Public Domain | https://sqlite.org |

The llama.cpp LICENSE lives only in the Gradle build directory at
configure time; this file is the in-repo record of its MIT terms and
copyright line. The fetch is pinned by full commit SHA (see the row above),
so the fetched source is bit-identical by construction.

## 3. Android / Kotlin dependencies (Gradle, `android/app/build.gradle.kts`)

All Apache-2.0 unless stated. Build plugins (AGP 8.7.3, Kotlin 2.2.10,
KSP 2.2.10-2.0.2) are Apache-2.0.

| Dependency | Version | License |
|---|---|---|
| `androidx.compose:compose-bom` | 2025.01.00 | Apache-2.0 — the five BOM-resolved artifacts (`ui`, `ui-graphics`, `ui-tooling-preview`, `material3`, `material-icons-extended`) carry no version in-repo; their exact versions are tool-resolved (LC-m7) |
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
| `org.json:json` | 20240303 | Public Domain (per the 20240303 POM; the historical JSON License — "Good, not Evil" — does not appear in it). Test-classpath only: main-source `org.json` imports resolve against `android.jar`. The jar-embedded LICENSE text was not inspected — one read closes LC-m2. |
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
| `imageio-ffmpeg` | 0.8.2 | BSD-2-Clause (package) + LGPL FFmpeg binary, build-host only (dev) |

The QLoRA training set (`torch`, `transformers`, `peft`, `trl`,
`datasets`, `bitsandbytes`, `accelerate`) is unversioned and unrecorded —
LC-m6 / LC-P11 owns the pinning. No AGPL anywhere. No CC-BY-NC anywhere.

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
`record_input_provenance` since C2-B02) — source identity and version now
reach the artifact; per-source license terms still do not (LC-P4 owns
that half; LC-M5's provenance half is closed by the B02 rows).

## 6. Fonts (bundled, in-APK attribution already landed)

| Family | License | Notes |
|---|---|---|
| Inter 3.019 (Regular, Medium, SemiBold, Bold) | SIL Open Font License 1.1 | © 2016-2020 The Inter Project Authors. Full text packaged at `android/app/src/main/assets/licenses/fonts-OFL-1.1.txt`, readable in-app via Settings → Appearance → "Font licenses". |
| Noto Serif, Noto Sans Mono (© 2015 Google LLC) | SIL Open Font License 1.1 | Same packaged notice. Noto version numbers unstated in the notice; no Reserved Font Name declared for either family (LC-m1 / LC-P12 owns the hardening). |

## 7. Visual + audio assets

- **Supplied bitmaps** (splash / loading / backgrounds / emblem / launcher
  PNGs, Play Store graphics) and the **six SFX cues** in `res/raw/`
  (`sfx_word_open`, `sfx_node_bloom`, `sfx_pin_snap`,
  `sfx_syllable_tick`, `sfx_voice_wake`, `sfx_voice_done`): supplied in
  the Sovereign LexiForge visual asset pack; **no source, author, or
  license is recorded in-repo** (LC-m3 — open). The vectors and SFX
  generation scripts are procedural and hand-authored
  (`etl/generate_visual_assets.py`, `etl/generate_audio_assets.py`).
  If the pack was authored in-house the record is a one-line statement
  away; if any bitmap is third-party, the exposure is unquantified.
- **Era crests** (`res/drawable/crest_*.xml`): Android vector resources
  authored for this app.

## 8. What this file does not cover

- **SBOM** — none exists; generation is LC-P8 (after a release job exists,
  GC-P8). This inventory is human-readable, not a CycloneDX document.
- **Upstream NOTICE files** — see the root `NOTICE` file. No Apache-2.0
  dependency redistributed here was found to carry an upstream NOTICE file
  of its own; if one appears, its contents belong in `NOTICE`.
- **Trademarks** — "LexiForge" brand/name/logo rights are unreserved
  in-repo (decoder row 20); no `TRADEMARKS.md` exists.

