# Laptop Reconciliation Spec — Sovereign-LexiForge Deep Sweep (2026-12-05)

- **For:** the local model on Glenn's laptop (Android toolchain, Gradle, adb, devices available).
- **Source:** `adversarial-deep-audit-2026-12-05.md` (the reconciled deep-sweep report) + 12 sweep track files `track-sweep-*.md`, all in `~/workspace/sovereign-lexiforge-docs/audit-2026-12-04/`.
- **Head at sweep time:** remote `main` @ `e3191d8` (PR #54 merged). All sweep PRs below are based on `e3191d8`. If main has moved since, rebase each PR onto the new head before merging (never merge a stale draft without a fresh green CI run on its head).
- **Rules that still apply:** Glenn is sole merge authority. Merge rule: PR-head CI verified green AND MERGEABLE/CLEAN → mark ready (`gh pr ready`) → SQUASH-merge → confirm the merge commit landed on main → ONLY THEN prune the branch as a separate step, never chained. Draft PRs cannot be merged via the API — mark ready first. Main CI is informational only; do not gate merges on it.

## 0. What the sweep already did (do not redo)

- Pass 1 re-verified every finding/plan in audits #2–#23 against `e3191d8` (tracks A–I).
- Pass 2 found 7 new Majors + 30 new Minors (SW-* set, report §4–§5).
- Pass 3 opened 11 new draft PRs (#57–#67, all CI-green, MERGEABLE/CLEAN) and rebased #37 (PF-1 → `79e5414`, green) and #23 (→ `07c010b`, green after a test-side CI fix). Nothing merged.

## 1. Merge order (Glenn's call; suggested)

Merge in numerical order; several PRs touch the same files, so expect small conflicts between them and resolve at merge time (do NOT rebase a later PR onto an earlier unmerged one — rebase only onto main after each merge lands, with a fresh CI run).

1. **#57 SW-P4** (ETL honesty) — first: it fixes the red ETL test on main (SW-L1) and the requirements pins every later ETL run needs.
2. **#58 SW-P1** (JNI cancel) — then run §2.1 (JNI verification) before calling it verified.
3. **#59 SW-P3** (fingerprint subset) — then **#60 SW-P2** (quarantine) — then **#62 SW-P6** (download control) — then **#63 SW-P7+SW-P9** (dossier/small batch). All four touch `LexiconRepository.kt` / `DossierViewModel.kt` / `SettingsSheet.kt` / `SplashOverlay.kt` in overlapping places; merge in this order.
4. **#61 SW-P5** (push_model) — independent; any time.
5. **#64 SW-P8** (streaming hash) — after #58 (both touch `ModelDownloadManager.kt`).
6. **#65 SW-P10** (ETL drops) — after #57.
7. **#66 SW-P11** (Studio/UI) — independent; any time.
8. **#67 LA-P1** (n_threads=2) — after #37 merges (both touch `LocalGgufLlmProvider.kt`/`LexiForgeApp.kt`; #67's base is `e3191d8`).
9. **#37 PF-1** (rebased, green) — merge when Glenn calls it; unblocks LA-P8 thresholds + TQ-P14.
10. **#23** (rebased, green) — merge when Glenn calls it; unblocks AU-P10–P12, MM-P3.
11. **#36 MC-1** (untouched, CLEAN at `ea0d255`) — merge when Glenn calls it; unblocks MB-P8–P12, LA-P3/LA-P4, TQ-P7.

**Judgement calls flagged inside the PRs — confirm at merge time:**
- #57: `words.freq_rank` default changed 999999 → 80000 (the old default was identical to the wordfreq-missing fallback sentinel, making an exact gate impossible). If Glenn prefers the old default with a share-threshold gate, it is an easy swap — decide before merging #57.
- #59: subset fingerprint check (SW-D3 — subset vs versioned). This PR implements subset; versioned remains an option.
- #58: known limitation — the native engine is still process-global; a retired provider's `nativeClose` still unloads the model a swapped-in provider is using. Cancel race fixed; engine-sharing limitation not fixed.
- #60: SW-D2 quarantine policy (notice + re-download + cleanup implemented; no in-app delete affordance for a leftover `.bad`).
- #63: `deleteAlias` failure now propagates as "alias unrecoverable", but `AiSettings.loadApiKey` still maps it to its generic re-enter message — surfacing the distinct text is a follow-up.
- #66: mode-chip choice is "preserve the draft" (typed-but-unapplied URL/model/key stay in the fields with a visible note).

## 2. Device verification (Moto G 5G 2025 `ZT4222BMWN`, Android 16; BLU B160V, Android 14)

Run these on-device; record results in `docs/device-results/<PR>-<slug>.md` (TQ-M18 shape) — unrecorded PRs are 30 of 34.

### 2.1 SW-P1 JNI leg (PR #58) — REQUIRED before calling #58 verified
CI's `testDebugUnitTest` does not build the `.so`. On the laptop: `./gradlew :app:assembleDebug`, install on the Moto G, and verify (a) a turn-cancel during generation stops decode promptly (no 30 s wait, no stale reply), (b) switching engine/tier mid-generation does not spuriously cancel the new turn (SW-K1 race), (c) `logcat` shows no `GGUF_CANCELLED` on a turn nobody cancelled. If the native code fails to compile, fix `jni.cpp` in place and report the exact error.

### 2.2 LA-P1 device leg (PR #67)
`llama-bench -t 2` vs `-t 4` on the Moto G (LA-P8); check `cpuinfo_max_freq` readability under the Moto G's SELinux policy (if unreadable, the detector falls back to 2 — correct, but record it). Record tok/s for both.

### 2.3 PF-1 runbook (PR #37)
Follow the Perfetto runbook in the PR (`docs/benchmarks/` + `PerfTrace` slices): capture a Perfetto trace on the Moto G across the five hot paths (startup, GGUF prepare/generate, lexicon open, dossier lookup) and confirm slices appear with sane durations. Record the trace file location.

### 2.4 PR #23 audio behaviours
On-device pass of each flow: focus pause/resume, ducking (notification/alarm duck → re-speak remainder), STT reconnecting state, Sound It Out pacing with the scaled gaps (m35: `(120 + 45×len).coerceIn(160, 420)`), metronome timing. Note: the CI fix changed test expectations only; the behaviours themselves were never device-checked.

### 2.5 Sweep UI rendering (Compose-only, JVM-untestable)
- #60 quarantine notice on splash + dossier banner + Settings Lexicon Status card (trigger: install a corrupt `lexicon.db`, or use the test path the PR documents).
- #62 Cancel button in Settings + splash while downloading.
- #63 companion note on a dossier with failing rhymes/ontology; `+N more` chip (SW-l13); error styling (SW-l11).
- #66 "Unapplied edits kept" note; seed-promotion after seed delete; drag-failure rollback.

### 2.6 Standing device checklist (from wave-2 specs, still open)
Full device checklist in `reconciliation-wave-2-specs.md` §device-verification-checklist — run it for each merged PR that changes user-visible behaviour.

## 3. Workflow edits (Glenn-applies — this VM's token cannot touch `.github/workflows/*`)

Apply from the laptop/browser, in this order. Every `uses:` line must be SHA-pinned (full 40-char SHA, GC-M1 / Glenn's rule); resolve every SHA at apply time, never guess. The `ci-workflow.patch` in `audit-2026-12-04/` (wave-2, applies cleanly) is the starting point for the M18 shape.

1. **GC-P1 (GC-M7 trigger fix, highest priority):** `ci.yml` `pull_request: branches: [main]` silently gives NO CI to non-main-base PRs. Fix the trigger (remove the `branches:` filter or widen it) FIRST — until it lands, every PR-time gate below silently misses non-main-base PRs.
2. **GC-P2 (concurrency + paths filters):** add a `concurrency` block (cancel-in-progress) and `paths:` filters per job (GC-M8/M9).
3. **M18 / GD-P2 (release-variant gate):** `lintVitalRelease` does NOT run R8 — the gate needs BOTH `lintVitalRelease` AND `assembleRelease` (QA-M11). This is the K2 fix leg.
4. **LC-P5 (Pack 9 PR gate, SHA-pinned):** syft CycloneDX 1.7 + Trivy license scan, fail-closed per the book's tiers (Auto-Allow MIT/BSD/Apache-2.0/CC0/OFL-1.1; Review Required MPL/LGPL/EPL/CC-BY-4.0; Hard Block GPL/AGPL/SSPL/CC-BY-NC/NOASSERTION/UNKNOWN). **No `severity:` filter on the license step** (LC-C7 — the filter drops UNKNOWN/NOASSERTION, the exact tier the book claims it blocks). SHA-re-pin per notes C2 (the book's `anchore/sbom-action@v0` + `aquasecurity/trivy-action@master` violate the SHA-pin rule; corrected sketch in `track-lc3-decoder-decisions.md` §5). Confirm UNKNOWN/NOASSERTION behaviour against trivy.dev docs (or a dry run) before landing. Depends on LC-P1 (inventory) + LC-P9 (pyphen election) + D3 order call + GC-P1.
5. **GC-P4 / Q7 (CONTRIBUTING merge-shape doc):** record the revert-shape rule including #45/#46/#54 (all true merges — `git revert -m 1` each) and the ready → verify-merge-commit → prune-separately lifecycle (Rule 11).
6. **SE-P2 (16 KB `readelf` gate) + SW-P12 (SW-k4 ASan/UBSan gate):** add the per-`PT_LOAD` Python parser gate (track-pb1 has the full corrected shape; NDK placeholder `ndk;28.2.13676358` must be confirmed via `sdkmanager --list` at apply time). ASan needs device-side setup (`wrap.sh`, `adb`) — debug/CI gate, not a shipped fix.
7. **GC-P6 (SHA pinning + Dependabot):** pin all 6 `uses:` lines to SHAs; add `dependabot.yml`. Note: the setup-gradle SHA was still unresolved (404'd) — re-resolve at apply time, never guess.
8. **GC-P8 / PB-P2 (release.yml):** the release job (Git book Pack 6 pattern; runner pin `ubuntu-24.04`, NOT the blueprint's `windows-2022`). LC-P8 (SBOM-per-release) adds its steps inside this job — no competing release job.

## 4. Release / signing / billing (Glenn's decisions + laptop work)

- **PB-P6 (signing shape + versionCode scheme)** — Glenn's decision D2 (signing route: Azure Trusted Signing vs SignPath vs unsigned) gates it. `.gitignore` guards verified present (`*.keystore`, `*.jks`, `keystore.properties`, `*.p12`).
- **PB-P3 (targetSdk 36 cascade)** — after PB-P1 (Kotlin bump); AGP 8.7.2 → ≥8.9.1, Gradle 8.9 → ≥8.11.1. The API 36 gate is already live (Aug 31, 2026 passed); targetSdk 35 is already blocked from Play updates.
- **PB-P1 (Kotlin 2.2 bump)** — KGP → 2.2.10 or 2.2.21, compose plugin same version, KSP → 2.2.10-2.0.2 or 2.2.21-2.0.5; AGP/Gradle/JDK stay put. One unproven coupling: Room 2.6.1 under KSP 2.2.x — prove in CI, bump Room only if CI fails.
- **PB-P4 (K1 completion)** — after PB-P2; NDK r27 vs r28 decision (PB-D1, recommend r28 + prove via gate).
- **PB-P7 (crash reporting)** — after PF-1 #37 merges; reporter choice is PB-D2.
- **D11 (monetization shape)** — still genuinely open; gates PB-P9/PB-P10. Note LC-D1 (PRO tier) interacts: PRO is Qwen Research License (non-commercial) — a commercial Pro edition cannot ship the 3B tier as-is.
- **Version drift:** `versionName` still `0.1.0-alpha` in code vs `v0.2.0-alpha` data releases (LC-m8) — one-line fix, fold into any `build.gradle.kts` PR.

## 5. Decisions awaiting Glenn (flag once, then wait — do not re-nudge)

**New from this sweep:** SW-D1 (`cancelGeneration` shape — dedicated abort entry vs epoch flag vs close-before-swap; gates SW-P1 follow-ups), SW-D2 (quarantine policy — notice + re-download implemented; in-app `.bad` delete affordance?; gates SW-P2 follow-ups), SW-D3 (fingerprint subset vs versioned; #59 implements subset), OE-M3 severity (downgrade Major → Minor? track H recommends).
**Most consequential, still open:** LC-D1 (PRO tier disposition — keep research-only / drop / swap to an Apache-2.0 3B-class model / seek a commercial Qwen license; gates LC-P2 and any commercial distribution). LC-D2 (pyphen election: LGPL-2.1+ vs MPL-1.1 vs swap hyphenator; gates LC-P9 + LC-P5). D3 (gate order + SHA re-pin), D5 (CC-BY-SA attribution + share-alike boundary — (ii) needs qualified review), D8 (AboutLibraries order + toolchain bumps), D10 (SBOM-per-release order). SE-T2 D7 (commission a fresh SE-T2 track or explicitly defer — audit #14 does not cover Packs 1/2/8). PR #23 rebase (done — merge is Glenn's call). #36/#37 merges. M23 first-run prompt; m27 Room Option A vs B (spec recommends A); M19 FTS5 external-content (recommend no); P13 Hilt / P15 ForegroundService; Q5 SHA-vs-tag; orb renderer (Filament/Lottie/neither — recommend neither); branch-protection scope (PR-head jobs only; audit #12 D3); backup/export intent (X-M1); GGUF release-on-background (R2); KG D1 sqlite-vec+RRF; SQL D1/D2/D3; Git/CI-CD D1–D7; QA D1–D8; Local AI LA-D1–D10 (LA-D7 partially advanced by #54's SHA landing); Doc Publishing DP-D1–D6; Play Billing PB-D1–D4; OSINT OE-D1–D9 (OE-D5 gates the OE-P1 rebuild — rebuild changes the released asset SHA); OV-D1–D4; BG-D1–D3 (BG-D2 now unblocked — thermal ladder buildable, decision is whether to queue it); MB-D1–D2; MM-D1–D9 (D1: 2x vs 1.5x — recommend `max(2x, sizeMb + 250)`, GGUF-scoped only).

## 6. Remaining plan sets (not built in this sweep — build as draft PRs in this order)

All definitions live in their audit reports; all are draft-PR builds off current main with the same merge rule. Sequencing constraints from track K §3 apply.

1. **LA-P2** (Range resume + free-space `max(1.5x, +250)` + Wi-Fi-only option; SHA half done by #54; SW-P8's streaming hash folds in). **SQ-P1** (Studio DB Callback + 5 PRAGMAs + `exportSchema=true`). **KG-P1** (cycle guard + LIMIT on both CTEs; dedupe half done by #54).
2. **LC-P7** (SPDX headers + ETL license audit — cheapest, no decision needed) → **LC-P1** (THIRD_PARTY_LICENSES.md + root NOTICE + Settings licenses screen, docs-only).
3. **MB-P1 + MB-P2 + MB-P3** (hop-loop budget 2; MockWebServer redirect tests feeding OE-M3 — must cover the HF → CDN hop per SW-k5; ETL subprocess hardening folding into MC-8). **MM-P1** (FFmpeg build-policy decision doc — record now) → **MM-P4** (SFX load-failure logging + test) → **MM-P5** (handbook decoder repair in PR #51 — restore the four dropped rows; before #51 merges).
4. **DP-P1** (verify-before-gzip + atomic build outputs; folds KG-P3/DP-M1/DP-M2; note SW-l2 world-readable staged copy folds in here). **GC-P1+P2+P4** (see §3 — Glenn-applies for the workflow halves; the non-workflow halves are buildable from the VM). **TQ-P1 + TQ-P10** (JVM in-memory Room spike first — gates S1's costing; device-result log docs-only).
5. **SE-P2 + SE-P3 + SE-P4** (16 KB gate + GGUF download hardening + Studio DB hardening; SE-P1 closed by #54). **PB-P1** (Kotlin bump; §4). **OE-P1 + OE-P5** (phonetics dedupe + reconstruction flag; OE-P1 merges into KG-P13 schema-v3; rebuild gated on OE-D5).
6. **BG-P4 + BG-P6** (lexicon Cancel is done by #62 — BG-P4's remaining half is the WorkManager vehicle decision BG-D1; BG-P6 pin durability done in part by #60/#62) → **BG-P3** (ADPF hints) → **BG-P2** (WorkManager for GGUF downloads, after LA-P2) → **BG-P1** (thermal ladder, after M4 + LA-P1 — both now landed; needs LA-P5 or SW-K2's `cancelGeneration`, which #58 built).
7. **Decision-gated (build as drafts with the decision stated in the PR body, or spec-only):** MC-5 (bridge+RAG, design-only), MC-7 (JNI stop flag — DONE by #58, verify §2.1), MC-9 (denylist), KG-P10 (D1 annex, design-first), KG-P13 (incremental ETL), GX-P10 (shared-element, design-first), SQ-P5 (D3-gated), SQ-P7 (D1-gated), SQ-P8 (X-M1-gated), TQ-P6 (D1 framework), TQ-P12 (D6 rotation API), SE-P8 (D2 pinning — AFTER OE-P8 per SW-k5), SE-P10 (SQLCipher, D1/X-M1), DP-P12/P13/P14 (DP-D6-gated), PB-P9/P10 (D11-gated), PB-P12 (D10-gated), OE-P6 (OE-D1-gated), OE-P4 (OE-D3-gated), MM-P9 (MM-P8-gated), MM-P10 (MM-P7+P8-gated), MB-P8/P9/P10/P11/P12 (MC-1-merge-gated), OV-P3 (IndiOSINT-clone-gated).
8. **SW-P12 (SW-k4 ASan/UBSan)** — after SE-P2/GD-P1; needs device-side setup (§3.6).
9. **SW-P13 (SW-k5)** — ordering only: OE-P8 (redirect allow-list) before SE-P8 (pins); no build until OE-P8 is scoped.

## 7. ETL / release rebuild notes

- The prescribed venv (`~/workspace/.venv-lexiforge-pytest`) now matches the pinned `requirements.txt` from PR #57 — rebuild the venv from the pinned files before any ETL rebuild.
- **SW-L3 gate:** any future lexicon rebuild MUST run with `wordfreq` installed; the build now fails closed without it. Do not use `--allow-no-wordfreq` for a release build (it lets ingest run but `finalize_db()` still refuses the degraded DB).
- **DP-M3 (no rebuild determinism):** published v0.2.0-alpha SHAs can never be re-derived (wall-clock `built_at` + gzip mtime). A rebuild will produce different SHAs — expected; do not treat a SHA mismatch as a failure. If Glenn wants reproducible releases, DP-P5 is the plan (determinism scope is DP-D1).
- **OE-P1 rebuild:** dedupe changes the released asset SHA — Glenn's call (OE-D5) before rebuilding.
- **Release assets to verify after any rebuild:** slim `.gz` SHA + expanded SHA + `quick_check` + word counts (slim 175,679 / full 933,629 at v0.2.0-alpha) against the pins in `LexiconDownloadManager.kt`.

## 8. Verification commands (laptop)

```bash
# Full test suites (hosted CI is the Kotlin gate; run locally when the toolchain exists)
./gradlew :app:testDebugUnitTest
~/workspace/.venv-lexiforge-pytest/bin/python -m pytest etl -q   # expect 60+ passed once #57 merges; 50 passed + 1 failed (SW-L1) on e3191d8
# 16 KB alignment gate (after SE-P2 lands)
llvm-readelf -lW app/build/intermediates/merged_native_libs/debug/out/lib/arm64-v8a/*.so | grep -E 'LOAD|Align'
# GGUF pins (never guess — resolve at build time from HF)
curl -s "https://huggingface.co/api/models/Qwen/Qwen2.5-3B-Instruct-GGUF" | python3 -c "import json,sys; d=json.load(sys.stdin); print(d.get('cardData',{}).get('license'))"
# PR state (economize calls; never poll in a loop)
gh pr list --repo GhostMan612/Sovereign-LexiForge --state open --json number,title,headRefOid,mergeable,mergeStateStatus,isDraft
gh pr checks <N> --repo GhostMan612/Sovereign-LexiForge
```

## 9. What remains Glenn's (not the laptop model's)

Merge calls for #23, #36, #37, #57–#67; all decisions in §5; Play Store graphic uploads (`docs/play-store/` — Glenn uploads himself); device checks only he can run (§2); the M18/`ci-workflow.patch` browser apply if he prefers the browser route over the laptop; the SE-T2 commission-or-defer call; whether the council pilot / any cross-repo work touches this thread (it must not — project threads stay separate).

## 10. Addendum — full recursive reconciliation, 7 Dec 2026 (main `1f78dccf`)

Glenn ordered a full recursive reconciliation 6 Dec ~18:30 CST ("fix as much as you can, merge green PRs, spec the rest; code work, not docs-only"), with auto-accept of audit-stated recommendations. Main moved `b567d13` → `1f78dccf` across PRs #83–#107, #108–#142, #143–#156 (all squash-merged green+CLEAN, branches pruned). This section records only what the VM could NOT do. Everything else from §1–§6 that was buildable is now merged — do not rebuild it; verify against main `1f78dccf` before touching anything below.

### 10.1 Device legs (Moto G 5G 2025 `ZT4222BMWN`, Android 16, 4 GB; BLU B160V as noted)
- **GGUF shared store D1–D9** (`docs/shared-gguf-store-device-checks.md` in-repo): fd load on Moto G, migration, grant loss, download resume, SHA-mismatch refusal, unknown-model confirmation, suggester on device. Canonical parent is Documents/.Sovereign_GGUFs (Glenn's reversal 6 Dec; #144 root re-point merged then #147 reverted it).
- **#58 §2.1 (M4):** `./gradlew :app:assembleDebug`, install on Moto G: (a) turn-cancel stops decode promptly, no 30 s wait, no stale reply; (b) engine/tier switch mid-generation does not spuriously cancel the new turn (SW-K1 race); (c) no `GGUF_CANCELLED` in logcat on an uncancelled turn. The C++ was never compile-verified by CI — this leg is the only thing standing between M4 and fully-verified.
- **K6:** commit the generated `android/app/schemas/1.json` (exportSchema=true is on; the file does not exist on main) + Moto G `PRAGMA journal_mode` / read for SQ-P1.
- **AU-P2 legs 1–4** (runbook in-repo): Moto G + BLU, actual serials to be recorded, never handbook placeholders. AU-P9 stays gated on the leg-3 tick-jitter measurement.
- **BG-P1 shedding ladder:** queued behind the LA-P8 threshold run (instrumentation-only half merged as #128).
- **BG-P3 device leg:** Moto G tok/s hint vs no-hint — whether ADPF measurably changes llama.cpp decode is unverifiable from the repo until that run.
- **SW-D2 device check:** quarantine → Settings delete → notice clears, seed keeps serving.
- **SW-l2 `adb push` check:** whether `adb push` preserves a pre-created file's 0600 mode (push_lexicon fix merged as #116). Same defect class at `etl/push_model.py:178` (`chmod 666`) — fix it, do not just note it.
- **S9:** first `tools/smoke.sh` run + first am-kill leg run (merged as #141; R4 half already landed as #115).
- **R4 device run** (process-death leg) + **S9 smoke-script leg** outstanding (Glenn-side).
- **R8 Compose infra follow-up:** Robolectric Compose rotation/splash tests were built and deleted (bare `RuntimeException` at `RoboMonitoringInstrumentation.java:102`, cause invisible from the VM) — laptop run with full exception format (`--info`/XML) or instrumented placement on the S9 leg; `@GraphicsMode(NATIVE)` lead recorded.
- **BG-P6 durable half:** gated on K6/SQ-P5 Room migration infra + Glenn's call on pin survival across reboots.

### 10.2 Laptop-only builds (no Android toolchain / no workflow scope on the VM)
- **P9 DataStore migration half:** specced in PR #155 body (option A: Preferences DataStore + SharedPreferencesMigration, recommended) — first half (apply() + DeviceSpecInspector on IO) merged.
- **P12 Baseline Profile half:** blocked on P2 (minified release unbuilt; release job is a Glenn-applies workflow edit). Turbine half merged as #156.
- **P2 (minified release):** deferred items — blanket-keep trim (P2-gated) + CI workflow NDK/CMake pin dual-maintenance (Glenn-applies).
- **Workflow applies (token 403s on `.github/workflows/*` — Glenn's browser or a workflow-scoped token):** LV-P1 `license-audit.yml` (PR #100, draft, gated on D3 — re-check releases/latest for sbom-action/trivy-action, re-resolve SHAs); PB-P2 `release.yml` + corrected Pack 9 gate (spec merged as #101); GC-P1/GD-P2 twin trigger fix (spec merged as #82); SE-P2 16 KB ELF gate (spec merged as #75); LC-P5 license gate (after GC-P1); M18/`ci-workflow.patch` (still unapplied); S10 branch protection (Glenn browser click — required checks scoped to PR-head jobs only, no required review; main still unprotected, 404 re-verified 7 Dec 2026); S11 coverage-gate workflow (folded into Q4/M18; ratchet rule: measure first, floor at measured, never `--cov-fail-under=80` day one).
- **SW-k4 (ASan/UBSan):** spec-only; needs device-side setup (§3.6).
- **JVM coverage measurement:** unmeasurable from this VM; an ETL-only number would go stale on the next merge (S11).
- **JVM shuffle spec:** JUnit 4 has no random `MethodSorters`; needs a workflow step or JUnit 5 migration (S12 doc).

### 10.3 Glenn's decisions (no recommendation on record — do not guess)
LC-D1 PRO tier disposition (most consequential — gates LC-P2 and any commercial distribution); D3 LV-P1 adoption order (Atlas #10 vs LexiForge K2 vs HuntingDog); OE-D5 phonetics-dedupe rebuild/re-release (Option A recommended); R2 onStop-release of the GGUF engine (Option A recommended); BG-D1 vehicle pick (evaluation recommends UDT); BG-P6 durable half (K6 gate + reboot-survival call); SE-T2 D7 (commission a fresh SE-T2 track or explicitly defer — never re-create the removed track); MM-P1 + AU-P1 ratification; MC-5/R3/P13 decisions (bridge D1, RAG D2/KG D1, R3 D1/D2, P13 (a)/(b)); SW-D1/D2/D3 ratifications (dedicated abort entry, subset fingerprint, notice + re-download — all built, ratify and close); OE-M3 severity downgrade Major → Minor (track H recommends; GGUF leg fails closed); R6 turn deadline — #92 shipped 10 min (`600_000L`); the queue's 60 s proposal conflicts with the 180 s per-call timeout (recommend keeping 10 min, Glenn's call); P15 background-listening decision if ever wanted; S7 migration-harness decision (OE-P1 overlap).

### 10.4 Next wave's backlog (not a re-audit — read the queue file)
Re-verification queue: `~/workspace/lexiforge-p3/recon-2026-12-06/w4-reverification/REVERIFICATION-QUEUE.md` (624 lines, evidence on main `b567d13`): 345 open minors in scope C2 (standing findings #2–#23) + 66 open plans in §5. Audits #24–#30 were not individually re-verified in this run. `etl/test_query_plans.py` SQL snapshots omit KG-P1's `path`/`instr()` cycle guard (header says so; syncing is optional future work). #118 overlaps merged #114 (P15 note duplication — rebase to cite #114 or narrow to AU-P1).
