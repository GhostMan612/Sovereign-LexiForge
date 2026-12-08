# ETL license audit (LC-P7)

Record of every Python package the ETL installs, with its license. Closes
LC-m13 (`wn` was UNVERIFIED — it is MIT) and LC-m12 (the imageio-ffmpeg
FFmpeg binary is recorded as GPL-3.0, build-host only — corrected
2026-12-08 from the earlier LGPL record, which was wrong: the 0.8.2
wheel's ffmpeg 9.0.2 is built with `--enable-gpl --enable-version3`,
verified live via `ffmpeg -buildconf`).

Method: licenses verified against PyPI metadata on 2026-12-06 for the exact
versions pinned in `etl/requirements.txt` / `etl/requirements-dev.txt`
(SW-l14 pins). Resolved versions of *transitive* dependencies are NOT pinned
in-repo — the licenses below are per PyPI metadata for the package, not per
resolved version; a lockfile / SBOM resolution (LC-P8, LC-P11) is what would
pin them. Nothing here is guessed: a package whose license could not be
verified is marked UNVERIFIED, not assigned one.

## Direct dependencies

| Package | Pinned | License | Notes |
|---|---|---|---|
| `wn` | 1.1.1 | MIT | Copyright (c) 2020 Michael Wayne Goodman. Closes LC-m13. Accesses Open English WordNet data (CC-BY 4.0 — see THIRD_PARTY_LICENSES.md). |
| `wordfreq` | 3.1.1 | Apache-2.0 (code) | Data (Zipf ranks) is CC BY-SA 4.0. Code Apache-2.0 per PyPI. |
| `pyphen` | 0.19.0 | **LGPL-2.1-or-later** (elected, LC-P9 / LC-D2, 2026-12-06) | Tri-license `GPL-2.0-or-later OR LGPL-2.1-or-later OR MPL-1.1` (LC-M8); LGPL-2.1-or-later elected per the LC-P9 spec recommendation (adopted under Glenn's 6 Dec auto-accept). Build-time only, Tier-3 syllable backfill (`build_lexicon.py:421`); output is data, not code. Classifies deterministically (Pack 9 "Review Required" tier, not UNKNOWN). |
| `pytest` | 9.2.0 | MIT | Dev only. |
| `Pillow` | 13.0.0 | MIT-CMU | Dev only (visual-asset generation). |
| `numpy` | 2.4.6 | BSD-3-Clause AND 0BSD AND MIT AND Zlib AND CC0-1.0 | Dev only. Pinned to 2.4.6, not the 2.5.x a 3.12 venv resolves — CI runs Python 3.11. |
| `soundfile` | 0.14.0 | BSD-3-Clause | Dev only (audio-asset generation). |
| `imageio-ffmpeg` | 0.8.2 | BSD-2-Clause (package) + **GPL-3.0 FFmpeg binary** | Dev only. The package itself is BSD-2-Clause. Its wheels ship a static FFmpeg executable (ffmpeg 9.0.2, `--enable-gpl --enable-version3`, verified via `ffmpeg -buildconf` 2026-12-08 — LC-m12). Pinned by a change-detector test in `etl/test_generate_audio_assets.py` (`test_bundled_ffmpeg_license_class_is_gpl`). The binary is **build-host only**: `etl/generate_audio_assets.py` shells out to it at asset-generation time; it is never shipped in the APK. A GPL tool's output is not a GPL derivative, so the class changes nothing about the shipped OGGs. |

## First-level transitive dependencies (install-time, default extras, Python 3.11)

Licenses per PyPI metadata 2026-12-06. Resolved versions are whatever pip
installs — not pinned in-repo (LC-m6 / LC-P11).

| Via | Package | License |
|---|---|---|
| `wn` | `httpx` | BSD-3-Clause |
| `wordfreq` | `msgpack` | Apache-2.0 |
| `wordfreq` | `langcodes` | MIT |
| `wordfreq` | `regex` | Apache-2.0 AND CNRI-Python |
| `wordfreq` | `ftfy` | Apache-2.0 |
| `wordfreq` | `locate` | MIT — PyPI carries a stale `License :: Other/Proprietary License` classifier; the upstream LICENSE file (AutoActuary/locate, Copyright (c) 2020 Locate) is the MIT text, confirmed via the GitHub license API. |
| `soundfile` | `cffi` | MIT-0 |
| `soundfile` | `typing-extensions` | PSF-2.0 |
| `pytest` | `iniconfig` | MIT |
| `pytest` | `packaging` | Apache-2.0 OR BSD-2-Clause |
| `pytest` | `pluggy` | MIT |
| `pytest` | `pygments` | BSD-2-Clause |

`numpy` and `imageio-ffmpeg` declare no runtime dependencies. `pyphen`
declares none outside doc/test extras.

## Not covered here

- **QLoRA training set** (`torch`, `transformers`, `peft`, `trl`,
  `datasets`, `bitsandbytes`, `accelerate`): pinned in
  `etl/requirements-train.txt` (LC-m6 / LC-P11): torch 2.15.0,
  transformers 5.27.0, peft 0.22.0, trl 1.19.0, datasets 5.2.0,
  bitsandbytes 0.50.2, accelerate 1.16.0 (latest on PyPI 2026-12-08,
  mutually compatible per the declared ranges; training-only, CUDA
  host — no CI job installs it, and the pins are PyPI-metadata
  resolution, NOT install-verified — see the file header). No
  licenses recorded per package here yet — a training run must confirm
  the install first; LC-P11 owns the license pass on the pinned set.
- **ETL data inputs** (Kaikki dump, CMUdict, Open English WordNet,
  wordfreq data): licensed data, not pip packages. Their licenses live in
  `THIRD_PARTY_LICENSES.md` (LC-P1); the provenance record is LC-P4.
- **No AGPL anywhere. No CC-BY-NC anywhere.** No GPL/AGPL in the shipped
  app — the only copyleft in the tree is build-time: `pyphen`, elected
  LGPL-2.1-or-later (LC-P9), plus the GPL-3.0 FFmpeg binary shipped in
  the imageio-ffmpeg wheel (build-host only, never in the APK — LC-m12),
  plus data-only CC BY-SA lexicon inputs.

## Gate status

The `pip-licenses --fail-on="GPL;AGPL;UNKNOWN"` CI step (LC-P7 acceptance)
is staged, not landed: it lives in
`docs/licensing/lc-p7-pip-licenses-gate-staging.md` for Glenn to apply,
because `.github/workflows/*` cannot be pushed from this VM (token scope).
LC-P9 has elected LGPL-2.1-or-later for `pyphen`, so the gate no longer
fails on it (previously it failed on the unelected tri-license, by design).

