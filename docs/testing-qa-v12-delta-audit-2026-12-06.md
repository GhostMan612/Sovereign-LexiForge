# Audit #29 — Testing / QA v1.2 DELTA Re-audit

- **Repo:** GhostMan612/Sovereign-LexiForge, local clone `~/workspace/sovereign-lexiforge-docs/voice-build/repo`
- **Head audited:** remote `main` @ `e3191d8` (verified by `git ls-remote origin main` = `e3191d83a03b5334925004008ae8af73222e14a0`; local clone current and clean at `e3191d8`; no `git fetch` / `git pull` / `git clone` run)
- **Lens:** Testing / QA 10-Pack Master Handbook v1.2, notes `~/workspace/research_notes/qa-master-handbook-notes.md` (2,061 lines; v1.2 changelog C1–C10 at :267–390; decisions D15–D17 at :2034–2061). Book placed as draft PR #42 (head `bc34472`, branch `docs/handbooks-testing-qa-10pack-2026-12-04`, MERGEABLE/CLEAN, retitled "v1.2 Patched" — verified by the coordinator via `gh pr view 42` and live by QVV-T3). Source PDFs: `~/workspace/user/files/testing_qa_complete_masterbook_v1_1.pdf` (v1.1) and `~/workspace/user/files/testing_qa_master_complete_masterbook_v1_2_25_jlae.pdf` (v1.2). Raw extraction diff: `~/workspace/research_notes/qa-v12-diff/v11-v12.diff` (26 lines, unified) / `v11-v12-fresh.diff` (20 lines, default), with `v11.txt` / `v12.txt` / `v12-fresh.txt` in `~/workspace/research_notes/qa-v11-diff/` and `~/workspace/research_notes/qa-v12-diff/`.
- **Scope:** a DELTA track on top of audit #28, NOT a full re-audit. Read-only. No code changes, no pushes, no PRs, no gradle, no workflow edits. No dedicated build/hygiene/security track (standing exclusion). PR #23's rebase/worktree and the PF-1/MC-1 build branches (#36/#37) and the deep sweep's work (reports, PRs #57–#67) untouched — the sweep is cited where relevant, never modified.
- **Per-track reports (same directory):** `track-qvv1.md` (QVV-T1, book diff), `track-qvv2.md` (QVV-T2, M15 reconciliation + C4/C5/C6/C7), `track-qvv3.md` (QVV-T3, repo impact + decisions + plans)
- **Prior reports consulted (do-not-re-derive):** `testing-qa-v11-delta-audit-2026-12-05.md` (audit #28 — the baseline for this delta; NOT RECONCILED, 0 blockers, 0 new Majors, 1 new Minor), `testing-qa-10pack-audit-2026-12-04.md` (audit #13), `qa-audit-2026-12-04.md` (audit #5 — the numbering source), `track-sweep-c-qa.md` (deep sweep, QA re-verification at `e3191d8`)
- **Labels:** **verified** = read in code / in the book text at the cited line, or measured via read-only runs; **inferred** = judgement from code shape or documented behaviour; **unverifiable-from-repo** = needs a build, a device, or an external source.

## Verdict

**NOT RECONCILED — delta verdict. 0 new Blockers, 0 new Majors, 1 new Minor (QVV-m1).**

No prior TQ verdict moves to closed and none changes severity. The v1.2 patch is exactly what the notes said it was, with one qualification the notes missed: one content change site (the book QA-M15 callout on Pack 9 p.1), one typographic re-flow, and nothing else. The revised callout closes the book-side format gaps audit #28 filed as QV-C4 — storage path, timestamp, suite name, and a `status` field are now printed — but it does not match audit #28's QV-D1 recommendation exactly, so notes C2's "FIXED" is overstated: the correct filing is **"fixed with qualifications"** (QVV-C1). The one new Minor is a book-side regression in specificity the notes did not flag: v1.2 drops the cadence phrase, so cadence is now *less* specified than in v1.1 (QVV-m1). TQ-M18 stands as a Major — the repo still has no log location, no new records, and no PR-template checkbox. The decoder gains no rows (still 20, byte-identical). C4 is partially restored (24h back for flakes only); C5 is still dropped; C6/C7 are still wrong; C10 (title overstates the patch) is a fair new correction.

## 1. Numbering precision — read this before anything else (QV-C1, carried from audit #28)

The mapping from audit #28 §1 stands unchanged and is restated here so this report is self-contained:

| Label | What it denotes | Source |
|---|---|---|
| **Book QA-M14** (v1.1/v1.2 callout) | Rotation & config-change resilience | `v12.txt:749` |
| **Book QA-M15** (v1.2 callout, revised) | Physical-device result format (24h Flake SLA) | `v12.txt:749` |
| **Audit #5 QA-M14** | No device/emulator E2E leg exists anywhere | `qa-audit-2026-12-04.md:74` |
| **Audit #5 QA-M15** | No recorded device result for 24 of 31 merged PRs | `qa-audit-2026-12-04.md:77` |
| **Audit #5 QA-M16** | Rotation is the highest-value device leg and has zero coverage while K3/K4 guarantee failure | `qa-audit-2026-12-04.md:80` |
| **Audit #13 TQ-M7** | QA-M16 re-verified: rotation / config-change zero coverage | `testing-qa-10pack-audit-2026-12-04.md:66` |
| **Audit #13 TQ-M18** | QA-M15 persists: zero new device records since PR #7, still no log location or PR-template checkbox | `testing-qa-10pack-audit-2026-12-04.md:110` |
| **Audit #13 TQ-M14** | Zero property-based tests, zero fuzzing | `testing-qa-10pack-audit-2026-12-04.md:94` |
| **Audit #13 TQ-M15** | No coverage measurement anywhere | `testing-qa-10pack-audit-2026-12-04.md:98` |

**Rule for this report and all later ones:** always qualify — "book QA-M14 (rotation; = TQ-M7 / audit-#5 QA-M16)" and "book QA-M15 (device-result format; = TQ-M18 / audit-#5 QA-M15)". Never write bare "QA-M14" or "QA-M15" in the reconciliation. v1.2's title ("Full QA-M14/QA-M15") is the second revision in a row whose title invites exactly this misreading (see QVV-C3).

## 2. What changed book-side (verified)

QVV-T1 re-ran `pdftotext -layout` on the v1.2 PDF (md5 `da831def…`, byte-identical to both stored v1.2 texts) and re-ran both diffs (`diff -u` 26 lines / 1 hunk, `diff` 20 lines / 2 groups — both matching the stored diffs except header timestamps). All three extractions are 770 lines. The unified diff has exactly **one hunk** (`@@ -746,15 +746,15 @@`, lines 749–757) containing exactly two change sites. No second content site exists.

| Change | Verdict | Evidence |
|---|---|---|
| C1 — book QA-M14 Rotation callout | **UNCHANGED in v1.2** | Left-column text identical lines 749–754 including padding; line 755 text `collectors.` identical with trailing-space padding only (layout padding from the right column's new 7th line). Content-identical, not strictly byte-identical on the full 55-char field (QVV-C4). All v1.1 caveats stand (callout not a section, no example test body, no CI placement, no named screens, Pack 9 not Pack 3, no decoder row). |
| C2 — book QA-M15 Physical-Device Result Format callout REVISED | **FIXED WITH QUALIFICATIONS, not "FIXED" as the notes state (QVV-C1)** | `v12.txt:749–755`, verbatim below. Storage path, timestamp, and suite name are now specified and the field list is printed as a JSON object — but `suite_name` narrows QV-D1's `test_or_suite_name`, the storage shape is a single accumulating file (cutting against QV-D1/QV-P2's one-file-per-run), and the `status` enum, value types, and timestamp format are unstated. See §2.1 for the field-by-field reconciliation. |
| C3 — Pack 9 p.1 footer re-flow | **Typographic only** | Line 757 gains exactly one space (109 → 110 chars). Re-typeset around the revised right callout. |
| C4 — 24-hour quarantine SLA | **PARTIALLY RESTORED** | "24 h" appears exactly once in v1.2 (`v12.txt:755`, last line of the revised callout); "24 hours" 0 hits; "Zero Broken Windows" 0 hits; "Quarantine Policy" 0 hits. Pack 3 §3.2 flaky-test rule unchanged (`v12.txt:326–329`, "quarantine with an issue link and SLA", no number). The standalone callout is NOT restored. D13 remains the authority for red builds generally (D16). |
| C5 — Test-Data Builders callout | **STILL DROPPED — regression stands** | Zero hits for "Test-Data Builders" / "test-data builders" / `make_user` / `factory` in v12. D14 stands as practice. |
| C6 — Pack 3 §4 YAML starter `@v4` pins | **STILL WRONG — unchanged** | `actions/checkout@v4` (`v12.txt:359`) and `actions/upload-artifact@v4` (`:364`), byte-identical to v1.1. Internal contradiction with Pack 9 §2's SHA-pinned template (`:736,744`) stands, resolved in favour of Pack 9. Two patch revisions in a row have now left it untouched. |
| C7 — `--cov-fail-under=80` hard gate | **STILL WRONG — unchanged, all three places** | Pack 3 §3.3 (`v12.txt:341–342`), Pack 3 §4 (`:360–361`), Pack 9 §2 (`:740–741`) — all line-wrapped by `pdftotext -layout` (naive `grep "cov-fail-under=80"` returns zero; fragment greps required — QVV-C5). All three byte-identical to v1.1. §9.3 75–85% meaningful-branch nuance survives unchanged (`:758–763`). |
| C8 — Everything else | **UNCHANGED** | Single-hunk diff proves it: Pack 9 §2 SHA pins, Pack 9 §3 sanity check, 20-row decoder, four-pillar architecture, index "21 Pages Total", Packs 1–8 entire, Golden Rules / Templates A–C retained. |
| C9 — No other v1 correction touched | **UNCHANGED** | TQ-M1 / TQ-M12 / TQ-M13 / TQ-M15 content reproduced verbatim. |
| C10 — Title overstates the patch | **NEW, fair (QVV-C3)** | Title `…(v1.2 Patched: Full QA-M14/QA-M15)`; only the book QA-M15 callout changed. See §5. |
| Metadata | **VERIFIED** | `pdfinfo` (QVV-T1): v1.2 Title as quoted, Author `Sovereign Engineering Masterbook Series`, 21 pp, A4, Producer `pypdf`, 1,601,566 bytes (v1.1: 1,602,350 bytes). No Subject, no CreationDate/ModDate. "v1.2" / "Patched" appear nowhere in the body text (0 hits) — the version marker exists only in metadata, same defect audit #28 recorded for v1.1 (QV-P5). |

### Revised book QA-M15 callout, verbatim (v12.txt:749–755, de-wrapped)

> **"QA-M15: Physical-Device Result Format (24h Flake SLA) — Store runs in `docs/qa/device_results.json`: {`timestamp_utc`, `suite_name`, `device_model`, `android_api`, `git_sha`, `cold_start_ms`, `peak_rss_mb`, `status`}. Fix or quarantine flakes within 24 h."**

Replaces the v1.1 version (`v11.txt:749–754`): "Record every hardware smoke run in a versioned table/JSON: `device_model`, `android_api`, `git_sha`, `cold_start_ms`, `peak_rss_mb`, and pass/fail evidence so device QA stays auditable." Six fields → eight fields (adds `timestamp_utc`, `suite_name`, `status`; drops the prose "pass/fail evidence" in favour of the `"status"` field, with no enum stated).

### 2.1 M15 field-list reconciliation (QVV-T2 — the core of this delta)

| # | v1.1 (six fields) | v1.2 (eight JSON fields) | Audit #28 QV-D1 (recommended 8) | Reconciliation |
|---|---|---|---|---|
| 1 | — | `timestamp_utc` | `timestamp` (UTC, run start) | **Match in substance, name tightened (verified).** v1.2 adds the UTC qualifier QV-D1 left implicit — a strict improvement. Matches existing repo practice (`moto_gguf_prefix.md:5` "2026-12-01 02:51:59 UTC", `lexicon_queries.md:5` ISO) — adopting it loses nothing. |
| 2 | — | `suite_name` | `test_or_suite_name` | **Narrower (verified).** QV-D1 allowed naming a test *or* a suite; v1.2 requires a suite only. No suite taxonomy exists anywhere in v1.2 (the only `suite_name` hit in the whole file is the callout itself). A single-test run has no natural suite name. Recommend a workspace gloss ("suite name, or test name where a run is a single test") or renaming to `test_or_suite_name` when the log is created. |
| 3 | `device_model` | `device_model` | `device_model` | **Identical (verified).** |
| 4 | `android_api` | `android_api` | `android_api` | **Identical (verified).** No existing repo record carries an API level at all — new capture for every record. |
| 5 | `git_sha` | `git_sha` | `git_sha` | **Identical (verified).** Existing records carry SHAs in other shapes — a relabelling, not a new capture. |
| 6 | `cold_start_ms` | `cold_start_ms` | `cold_start_ms` | **Identical (verified).** No existing record carries a numeric cold-start value — new capture. |
| 7 | `peak_rss_mb` | `peak_rss_mb` | `peak_rss_mb` | **Identical (verified).** Zero `peak_rss`/`RSS`/`VmHWM` hits in any existing record — new capture. |
| 8 | pass/fail evidence (prose) | `status` | pass/fail evidence (prose) | **Renamed and restructured, enum unstated (verified).** Notes D15 recommends `pass \| fail \| flaky \| quarantined` — sound (covers exactly the book's own vocabulary) and should be adopted as the workspace enum. Gloss (QVV-C6): `quarantined` records a test's disposition, not a run outcome — a `quarantined` status means "the run's failure is a known-quarantined test, not a fresh failure". |

**Storage path and shape (verified against the text; assessment inferred):** v1.2 names `docs/qa/device_results.json` — one file, accumulating ("Store runs in …", plural runs, one path). Neither `docs/qa/` nor `docs/device-results/` exists in the repo. This conflicts with QV-P2's planned `docs/device-results/` + one-file-per-run on directory, filename, and accumulation model — but not on field content. The single-file shape's load-bearing drawback is merge behaviour (two PRs appending to one JSON array conflict; one-file-per-run avoids it entirely and matches the repo's existing one-file-per-run practice under `docs/benchmarks/`); its mitigating factor is cadence (one device, few runs — six records in roughly a month). **Coordinator decision (D15, §7):** adopt the book's path and shape as printed for LexiForge — conformance beats convention where the book names an exact path — with the append-only discipline written down when the file is created, and one-file-per-run reserved for the hub/vault. QVV-T2's dissent (recommend one-file-per-run) is recorded: if a second concurrent runner ever appears, revisit the shape. Two further frictions for QVV-P1: (a) all four two-device records need one JSON object per device (one object has one `device_model`; the book specifies neither a list nor a split); (b) "versioned table/JSON" is gone — JSON only, a harmless narrowing.

**What v1.2 still omits (each verified by grep):** no cadence at all (QVV-m1 — the v1.1 phrase "every hardware smoke run" is dropped, not carried over); no operator/runner field; no per-leg breakdown (existing records' per-check tables carry strictly more information than one record-level `status` — the format is a run header, not a replacement for the check tables); no required-vs-optional marking; no example values/types (`timestamp_utc` format, `android_api` type, `status` values all unstated).

**Verdict on notes C2:** "FIXED" overstates the closure (QVV-C1). The four named v1.1 gaps are closed in substance, but the closure narrows `test_or_suite_name` → `suite_name`, changes the recommended storage shape and path, and leaves the `status` enum, value types, and timestamp format unstated. Correct filing: **"fixed with qualifications"**, with three open decisions carried forward (file shape, storage path, `status` enum — all D15).

## 3. What did not move — per-finding disposition at `e3191d8`

| Prior finding | v1.2 change | Repo state at `e3191d8` (verified) | Verdict moves? |
|---|---|---|---|
| TQ-M18 device-result recording | C2 (format now complete in the book) | `docs/device-results/` still absent; `docs/qa/` (the book's new path) still absent; PR template still absent (`.github/` holds only `workflows/ci.yml`); `docs/benchmarks/` still exactly 6 files; **no record for PR #46, #54, or any sweep PR #57–#67** — `git log -- docs/benchmarks/` since `43982d3` has exactly one record-adding commit, `c7c3104` (PR #45, already counted in audit #28). Recorded stays **4 of 34**, unrecorded **30 of 34**. Zero `*device-result*` / `*device_result*` files repo-wide. | **No — stands Major** |
| TQ-M7 rotation zero coverage | C1 (unchanged) | Unchanged by the delta; book QA-M14 callout byte-identical. Repo-side standing per audit #28 + deep sweep track C (cited, not re-derived). | **No — stands Major** |
| TQ-M17 flake inventory | C4 (24h back for flakes only) | Unchanged by the delta except the citation split: the flake leg is now book-backed (D16), the general leg still D13-only. Repo-side inventory per audit #28 + sweep track C (cited). | **No — stands Major; QV-D3's premise improves** |
| TQ-M15 coverage measurement | C6/C7 unchanged | Premise re-verified by QVV-T2: zero `jacoco`/`kover`/`cov` hits in build files, CI, or requirements (cited from audit #28; the book side is unchanged). | **No — stands Major** |
| (none — builders) | C5 (still dropped) | D14 stands as practice; no prior TQ finding touches builders. | **No — no finding touched** |
| — | — | **Recount: 273 `@Test` across 32 files** — QVV-T3 re-counted exactly by grep (not merely cited), matching the deep sweep and audit #28. Count only, no verdict; suite not re-audited. | Count only |

**Existing device records vs the v1.2 format (QVV-T2, all six files read in full): no existing record matches the format.** None is JSON, none carries all eight fields, none names `android_api`, none records a numeric `cold_start_ms` or `peak_rss_mb`. Closest is `moto_gguf_prefix.md` — its timestamp already matches `timestamp_utc` semantics exactly, so audit #28's "adopting a timestamp-less format would be a step backward" observation now resolves favourably. Per-record: the four two-device records (visual asset pack, accordion, flow phase 1, persona) would be a step **forward** (structure + three new captures) with the one-object-per-device friction; `moto_gguf_prefix.md` is **sideways** (a benchmark, not a smoke run — its prefill pairs don't fit the 8 fields); `lexicon_queries.md` is **not applicable** (desktop ETL capture).

## 4. New findings

### QVV-m1 — MINOR — v1.2 drops the cadence phrase: cadence is now less specified than in v1.1 (new, book-side)

**Evidence (verified, QVV-T1 + QVV-T2):** v1.1's callout said "Record *every hardware smoke run* in a versioned table/JSON"; v1.2's says only "Store runs in `docs/qa/device_results.json`". The "every hardware smoke run" phrase appears nowhere in v1.2. The notes' C2 wording ("No cadence beyond 'every hardware smoke run' is added") reads as if the v1.1 phrase survives — it does not (QVV-C1's sibling wording point, folded here). **Consequence:** the log's cadence rule (which runs get recorded) is now entirely a workspace decision; QVV-P1/TQ-P10 must state it explicitly rather than inheriting it from the book. **Severity rationale (Minor):** book-side wording regression in specificity, one-line fix in the log plan — no repo defect, no record lost. The notes did not flag this; both tracks found it independently.

Zero new Majors. No other new repo-side or book-side findings.

## 5. Handbook corrections

### Corrections carried from audit #28 (disposition against v1.2)

| # | Correction | Disposition |
|---|---|---|
| QV-C1 | Numbering collision (book QA-M14 ≠ audit-#5 QA-M14) | **STANDS** — see §1. v1.2's title repeats the invitation to misread. |
| QV-C2 | Pack 10 decoder has no QA-M14/QA-M15 rows (triage-sheet gap) | **STANDS** — decoder still 20 rows, no rows added (§6). Carried as QVV-P5. |
| QV-C3 | C1's rotation callout sits on Pack 9, not Pack 3 (placement) | **STANDS** — callout unchanged, still Pack 9 p.1. |
| QV-C4 | C2's six-field format has no timestamp and no test/suite name | **CLOSED by v1.2** — timestamp (`timestamp_utc`) and suite name (`suite_name`) are now printed, and storage is specified. Superseded by QVV-C1's qualifications (narrowed `suite_name`, single-file shape, unstated enum/types). |
| QV-C5 | C1's grammar conflates `StateRestorationTester` with the rotation survivor | **STANDS** — callout text unchanged. |
| H-TQ-13 | Rotation pattern was audit proposal, not handbook content | **STANDS as updated by audit #28** (book-named since v1.1; callout unchanged in v1.2). |
| H-TQ-1 / H-TQ-3 | `@v4` pins; `--cov-fail-under=80` hard gate | **STANDS — unchanged** (C6/C7 still wrong). |

### New book-side / notes corrections (QVV-C numbers)

| # | Correction | Source |
|---|---|---|
| QVV-C1 | **Notes C2 "FIXED" overstates the v1.2 closure — correct filing is "fixed with qualifications".** The four named v1.1 gaps are closed in substance, but `suite_name` narrows QV-D1's `test_or_suite_name`, the storage shape changes QV-D1/QV-P2's recommendation (single file vs one-file-per-run) and the path (`docs/qa/` vs `docs/device-results/`), and the `status` enum, value types, and timestamp format are unstated. Three open decisions carry forward (file shape, storage path, `status` enum — all D15). | QVV-T2 T2-C2 |
| QVV-C2 | **Notes C2 wording point (folded into QVV-m1).** "No cadence beyond 'every hardware smoke run' is added" — the v1.1 phrase is dropped by v1.2, not carried over. Filed as the Minor QVV-m1 (§4), not repeated here as a separate correction. | QVV-T1 T1-C1 / QVV-T2 T2-C1 |
| QVV-C3 | **C10 — the v1.2 title overstates the patch scope (fair, book-side).** Title `…(v1.2 Patched: Full QA-M14/QA-M15)` implies both callouts were revised; only the book QA-M15 callout changed, the book QA-M14 callout is content-identical. "Full" upgrades the implication relative to v1.1's title ("QA-M14 & QA-M15", accurate then because both callouts were added). Nobody should cite the title as evidence that book QA-M14 was revised. Accurate title would have been "…(v1.2 Patched: Full QA-M15)". Minor, documentation-class. | QVV-T1 §4.2 / notes C10 |
| QVV-C4 | **Precision on C1 "byte-identical" (minor wording).** The book QA-M14 callout *text* is identical, but the full 55-char left-column field on line 755 is not byte-identical: v12 pads `collectors.` with trailing spaces to reach the right column's new seventh line. Cosmetic layout padding, not a content change — "byte-identical" should be qualified as "content-identical; line 755 gains trailing whitespace only". | QVV-T1 T1-C3 |
| QVV-C5 | **Method note, not a notes error (for future greps).** A naive `grep "cov-fail-under=80"` returns **zero** hits in both extractions because all three printings are line-wrapped in the `pdftotext -layout` output (`--cov-fail-` / `under=80`, `--cov-` / `fail-under=80`). Fragment greps (`fail-under=80`, `cov-fail-`) are required. The notes' single-line quotation of the Pack 9 §2 template is a correct de-wrapping of `v12.txt:740–741`, not a misquote. | QVV-T1 T1-C2 |
| QVV-C6 | **Notes D15's `status` enum recommendation is sound — adopt as the workspace enum, with one gloss.** `pass \| fail \| flaky \| quarantined` covers exactly the book's own vocabulary. Gloss: `quarantined` records a test's disposition, not a run outcome — document that a `quarantined` status means "the run's failure is a known-quarantined test, not a fresh failure", or the value will be misread. Not a book error (the book states no enum); the enum decision should be recorded with the log's creation, not left to the first writer. | QVV-T2 T2-C3 |
| QVV-C7 | **Audit #28's QV-P5 PR #42 head is superseded (status update, not an error).** Audit #28 §8 cited head `7465ff7` (correct when cited). The head is now `bc34472`, retitled "v1.2 Patched", MERGEABLE/CLEAN (verified live by the coordinator and QVV-T3). The reconciled QVV-P2 (§8) uses the current head. | QVV-T3 T3-C1 |
| QVV-C8 | **Notes line citation correction (coordinator).** The task brief and audit #28 cite notes D11–D14 at :1834–1863. In the current 2,061-line notes file D11–D14 sit at **:2001–2033** (the v1.2 section was inserted above them). D15–D17 are at :2034–2061 as cited. Future citations must use the new lines. | Coordinator (verified against QVV-T2 §9) |

**Coordinator correction on a track claim (C-QVV-1):** QVV-T1's §5 header and §8 state the extractions are "771-line" files. They are **770 lines** (coordinator re-ran `wc -l`: 770 on `v11.txt`, `v12.txt`, `v12-fresh.txt`, and `v12-t1fresh.txt`; md5 `da831def…` identical across all three v1.2 extractions). The trailing form feed after the final newline likely caused the miscount. No finding depends on it.

## 6. Decoder verification — NO REGRESSION, none present

| Check | Result | Evidence |
|---|---|---|
| Decoder row count, v1.2 | **20 rows** | `v12.txt:39`, section title "(All 20 Symptoms)" |
| Decoder section v1.1 vs v1.2 | **Byte-identical** | QVV-T1: MD5 of `v12.txt:39–100` and `v12.txt:44–114` identical to v11; QVV-T3 re-ran the section diff — empty, exit 0 |
| Rows dropped / renamed / added | **None / none / none** | Same diff; zero `QA-M1`, `rotation`, `device_model`, `cold_start`, `peak_rss` hits in `v12.txt:39–100`; the only `QA-M1` hit in the whole file is line 749 |
| Notes §10.3 table | **Same 20 rows** | Cited from audit #28 (not re-derived); the single-hunk book diff touches nothing outside lines 749–757 |

**GX-M9-style regression ruling: NONE PRESENT** (not merely "none assessable") — the comparison was performed on both extractions by two tracks and there is nothing to assess away. The gap is QV-C2, unchanged: the two gaps the book now names have no decoder row, so the decoder is still not the complete triage sheet for this book. Carried as QVV-P5 (§8).

## 7. Decisions

### Audit #13's D1–D8, disposition against v1.2

| # | Audit #13 decision | Disposition vs v1.2 | Reasoning |
|---|---|---|---|
| D1 | Property-test framework (TQ-P6) | **STANDS — unchanged** | v1.2 touches nothing in Pack 4. |
| D2 | Golden-set corpus (TQ-P5) | **STANDS — unchanged** | Pack 7 reproduced verbatim. |
| D3 | Coverage floors (TQ-P9) | **STANDS — unchanged** | §9.3 ratchet verbatim (C7). No baseline exists yet. |
| D4 | Flake quarantine SLA owner (TQ-P8) | **STANDS — premise improved (see QV-D3)** | The book now backs the flake leg (D16); the general leg is still D13-only. Owner still undecided. |
| D5 | Device-result log location/format (TQ-P10) | **MOVED — format half settled by the book; location half settled by the book path** | v1.2 prints the 8-field format *and* names `docs/qa/device_results.json`. What remains is the file-shape decision (D15) and the log's creation (QVV-P1). |
| D6 | Rotation-test API (TQ-P12) | **STANDS — unchanged** | Book QA-M14 callout byte-identical. |
| D7 | Live-query accuracy eval (TQ-P7) | **STANDS — unchanged** | Pack 7 §7.2 untouched. |
| D8 | Merge gates: MC-1 (#36) before TQ-P7; PF-1 (#37) before TQ-P14 | **STANDS — unchanged** | Sequencing facts about PRs #36/#37, unaffected by a handbook patch. Not re-checked by this audit. |

### New decisions

**D15 — Adopt the v1.2 device-result format exactly as printed, or keep D11's one-file-per-run shape?**
Adopt the **v1.2 field list verbatim AND the book's single-file path as printed** — `docs/qa/device_results.json`, one accumulating JSON array, 8 fields in the book's order; `status` enum `pass | fail | flaky | quarantined` (book leaves the enum unstated; QVV-C6 gloss applies); one-file-per-run reserved for the hub/vault if they adopt device-result recording. Rationale: the book now names an exact path — conformance beats convention, and a future audit can check conformance by reading one file. The merge hazard is negligible at LexiForge's one-device, few-runs cadence, and the append-only discipline is written down when the file is created (QVV-P1). Recorded dissent: QVV-T2 recommended one-file-per-run (matches existing `docs/benchmarks/` practice, avoids merge conflicts outright); if a second concurrent runner ever appears, revisit the shape. Also decide with the file's creation: one JSON object per device for two-device runs, and the cadence rule (QVV-m1 — which runs get recorded). Glenn's call.

**D16 — Can the book now be cited for the 24h number?**
Cite the book for the 24h **flake** SLA only; keep D13 as the authority for the general rule. v1.2 restores the 24h number solely as the last line of the revised book QA-M15 callout ("Fix or quarantine flakes within 24 h") — for flakes, in the device-result context. The standalone Quarantine Policy callout is still gone, and D13 (workspace rule) remains the authority for red builds generally, including the rerun cap the book never states. Do not claim the book restored the Quarantine Policy — it did not. Glenn's call (citation practice, not code).

**D17 — Delta track for the v1.2 lens (not a full re-audit).**
Adopted as this audit's scope statement: one content change site (the book QA-M15 callout); everything else byte-identical to v1.1; verify the revised format against the device-result gap, record C4 as partially restored, carry C5 forward as standing practice, note C10, let v1/v1.1 findings stand as filed. Executed by this report; no further decision needed.

### Standing decisions — disposition against v1.2

| Decision | Disposition | What survives, precisely |
|---|---|---|
| **QV-D1** — Device-result format: adopt the book's 6 fields EXTENDED with timestamp + test/suite name (8 fields) | **NARROWED — format half absorbed by the book; does not close outright** | The format half is now book content (v1.2 prints 8 fields), so "extend with timestamp + suite name" is closed as a decision. What survives: (a) the `status` enum — folded into D15; (b) the file-shape half — now D15, decided in §7 above; (c) the existing-record cross-link — the 6 prose `docs/benchmarks/*.md` records are not migrated; linking them is still open plan content (QVV-P1). ~70% book content, ~30% surviving workspace choice. |
| **QV-D2** — Rotation-test API: adopt BOTH; `recreate()` first | **STANDS — unchanged** | Book QA-M14 callout byte-identical. |
| **QV-D3** — Quarantine SLA owner under D13 | **STANDS — premise improved** | Owner still undecided, still Glenn's call. The rule the owner would run is now book-backed for flakes (D16) and workspace-only for the general leg; audit #28's "no book authority to appeal to" phrasing is now true only for the general leg. Folds into QVV-P3 / TQ-P8. |
| **D13** — 24h fix-or-quarantine SLA as a standing workspace rule | **STANDS — now corroborated for flakes** | Still the sole authority for the general red-build rule (24h, tracked issue, rerun cap, no re-run-until-green). The book now corroborates the number for flakes. Owner still TBD per QV-D3. |
| **D14** — Test-data builders as standing practice | **STANDS — unchanged** | C5 still dropped in v1.2. Folds into QVV-P4 (unchanged). |

## 8. Ranked implementation-PR plans (draft plans only — Glenn is sole merge authority, no building)

**Applies to all plans:** same standing rules as audit #13 §7 / audit #28 §8 — draft PRs marked ready for review before API merge; merge only on CI verified green on the PR head **and** MERGEABLE/CLEAN; squash-merge; confirm the merge succeeded, *then* prune the branch as a separate step (never chained). Any plan touching `.github/workflows/*` cannot be opened from this VM (token lacks workflow scope) — Glenn applies it from his browser/laptop. Do not touch PR #23's rebase/worktree or PRs #36/#37 branches.

### QVV-P1 — Device-result log per v1.2 (folds into TQ-P10 / QV-P2 — does NOT duplicate their scope)

- **Scope:** the creation half of TQ-P10/QV-P2 only. TQ-P10's backfill rule ("no retroactive claims — #10/#26 stay 'unrecorded' unless re-run", now extended to #46/#54) and the PR-template checkbox stay in TQ-P10. This plan adds: (1) create `docs/qa/device_results.json` as a JSON array at the book's exact path (8 printed fields in the book's order, `status` enum `pass | fail | flaky | quarantined`); (2) a short header/README note in `docs/qa/` stating the append-only rule (a corrected entry is a new entry, never an edit), the enum, the honest-absence rule (`cold_start_ms` / `peak_rss_mb` are `0` or `null` when unmeasured — never faked), the cadence rule (QVV-m1: which runs get recorded), and the one-object-per-device rule for two-device runs; (3) cross-link the 6 existing `docs/benchmarks/*.md` prose records (no migration, no rewrite); (4) the PR-template checkbox pointing at the file (TQ-P10's item, path supplied by this plan). The file starts as an empty array `[]` plus the README note — **no backfilled entries**: the PR #45 record is prose in `docs/benchmarks/` and stays there; the first JSON entry is the next real device run.
- **Acceptance:** the file exists at the book's exact path; a merged PR after this lands has a JSON entry carrying all 8 fields, or an explicit `"status": "fail"` entry recording that the run was attempted and failed (an unrun leg is recorded as absent, not as a pass); the template checkbox exists. **Verification:** docs-only; committable from this VM.
- **Sequencing:** first. Docs-only, no dependency on any other plan. The cheapest close of the v1.2 gap and the direct repo-side answer to the book's one content change.

### QVV-P2 — PR #42 body note (folds into QV-P5)

- **Scope:** record the v1.2 delta in the body of draft PR #42 (head now `bc34472`, retitled "v1.2 Patched", MERGEABLE/CLEAN — QVV-C7). Content of the note: C2 fixed with qualifications (format complete — path + timestamp + suite name + status; file shape / path / enum per D15); C4 partially restored (24h back for flakes only; Quarantine Policy still gone — D13 remains authority generally); C5 still dropped (D14 stands); C10 title overstates ("Full QA-M14/QA-M15" with only M15 changed); decoder still 20 rows (QV-C2 triage gap stands); the version marker still exists only in PDF metadata. Reason: a reader holding printed pages cannot tell this is a revision.
- **Acceptance:** the PR body states the v1.2 delta in one place findable without `pdfinfo`. **Verification:** docs-only; no code, no CI gate.
- **Sequencing:** first, alongside QVV-P1. Glenn applies (it touches the open draft PR #42's body). Do not touch PR #42's branch content beyond the body/note.

### QVV-P3 — Quarantine process per D13 + partial C4 restoration (folds into QV-P3 / TQ-P8)

- **Scope:** the process half of TQ-P8 only — TQ-P8's code fixes are untouched and stay in TQ-P8. This plan adds: (1) a quarantine policy doc stating D13 verbatim (24h fix-or-quarantine, tracked issue, rerun cap, no re-run-until-green); (2) the citation split per D16 — book-cited for the flake leg, D13-cited for the general leg; (3) the owner named per QV-D3; (4) the record the process creates going forward, including a `status: "quarantined"` entry in `docs/qa/device_results.json` when a device-run flake is quarantined (the one place the D15 enum meets the process).
- **Acceptance:** a quarantine policy with a named owner exists; a first genuinely flaky test has a marker, an issue, and a clock. **Verification:** docs + process; no code gate.
- **Sequencing:** after QV-D3 (owner) is decided; the doc can be drafted before, but it is unenforced until the owner is named. Folds into QV-P3/TQ-P8's slot.

### QVV-P4 — Test-data builders per D14 (folds into QV-P4 — unchanged by v1.2)

- **Scope:** as audit #28 QV-P4 (introduce `make_word` / `make_entry` / `make_lexicon_db` factories in `LexiconDownloadManagerTest.kt` and `etl/test_pipeline.py`, extend `buildRepo` in `LexiconRepositoryDedupeTest.kt`; do not touch `SEED_WORDS`). C5 still dropped in v1.2, so nothing about this plan's premise changed.
- **Acceptance / verification / sequencing:** as audit #28 QV-P4 (suite green; independent test refactor; after QVV-P1/QVV-P2, before or alongside TQ-P6 so property generators reuse the factories).

### QVV-P5 — Decoder triage rows (book-side ask — no repo work)

- **Scope:** propose two decoder rows for the next book patch, recording QV-C2's gap in actionable form: (a) a rotation symptom row ("download dies on rotation" / "state lost on config change" → book QA-M14 pattern, `ActivityScenario.recreate()` / `StateRestorationTester`); (b) a device-result row ("no recorded device result for this PR" → book QA-M15 format, `docs/qa/device_results.json`). A placement note for the PR #42 body (QVV-P2), not a repo change and not a new audit finding.
- **Acceptance:** the two rows are proposed in the PR #42 body note or the next patch's changelog. **Sequencing:** with QVV-P2; lands only when the book is next patched.

**Suggested build order:** **QVV-P1 (device-result log) + QVV-P2 (PR #42 body note) first → QVV-P4 (test-data builders) → QVV-P3 (quarantine process, after QV-D3 names the owner) → QVV-P5 (book-side rows, with the next patch).**

Rationale: QVV-P1 and QVV-P2 are docs-only, committable from this VM, and close the two most visible v1.2 gaps (no log at the book's named path; invisible revision) with zero dependencies. QVV-P4 is an independent test refactor TQ-P6 will reuse. QVV-P3 waits on Glenn naming the owner — a doc without an owner is unenforced. QVV-P5 is book-side only. Against audit #28's order (QV-P2 + QV-P5 first → QV-P4 → QV-P1 → QV-P3): QVV-P1 rides QV-P2/TQ-P10's first slot (now with the book's path instead of the planned directory); QVV-P2 rides QV-P5's first slot; QVV-P4 keeps QV-P4's slot; QVV-P3 keeps QV-P3/TQ-P8's slot.

## 9. Claims ledger

- **Verified (read in the book text at the cited line, in repo files, or measured via read-only runs, by the tracks and re-checked by the coordinator where noted):** head `e3191d8` (ls-remote, coordinator + all tracks); local clone current and clean at `e3191d8`; PR #42 head `bc34472`, MERGEABLE/CLEAN, retitled "v1.2 Patched" (coordinator `gh pr view 42` + QVV-T3 live); fresh v1.2 extraction md5 `da831def…` byte-identical to both stored v1.2 texts (QVV-T1 independent re-extraction); unified diff 26 lines / 1 hunk, default diff 20 lines / 2 groups, both matching stored diffs except header timestamps (QVV-T1); extractions 770 lines each (coordinator `wc -l` — QVV-T1's "771" corrected, QVV-C8/C-QVV-1); single content site lines 749–755 + one-space footer re-flow line 757 (109 → 110 chars); book QA-M14 callout content-identical (lines 749–754 incl. padding; line 755 text identical, trailing-space padding only); revised book QA-M15 callout verbatim at `v12.txt:749–755` and v1.1 version at `v11.txt:749–754`; both PDFs' `pdfinfo` (titles, Author, 21 pp, A4, `pypdf`, 1,602,350 / 1,601,566 bytes, no Subject/dates); "v1.2"/"Patched" nowhere in body text; decoder 20 rows, section MD5-identical (QVV-T1) and section diff empty, exit 0 (QVV-T3); "24 h" exactly 1 hit (`v12.txt:755`), "24 hours" 0, "Zero Broken Windows" 0, "Quarantine Policy" 0; Pack 3 §3.2 flaky-test rule unchanged (`v12.txt:326–329`); zero "Test-Data Builders"/`make_user`/`factory` hits in v12; `actions/checkout@v4` (`:359`) and `actions/upload-artifact@v4` (`:364`) byte-identical to v1.1; `--cov-fail-under=80` in all three places (`:341–342`, `:360–361`, `:740–741`, all line-wrapped), byte-identical to v1.1; §9.3 75–85% nuance identical (`:758–763`); Pack 9 §2 SHA pins present (`:736,744`); `docs/device-results/` absent; `docs/qa/` absent; `.github/` holds only `workflows/ci.yml`; `docs/benchmarks/` = 6 files, all read in full (QVV-T2 §6 table); zero `*device-result*`/`*device_result*` files repo-wide; no record for PR #46/#54/sweep PRs (git log since `43982d3` has one record-adding commit, `c7c3104`); **273 `@Test` across 32 files, re-counted exactly by QVV-T3**; notes C1–C10 at :267–390, D15–D17 at :2034–2061, D11–D14 at :2001–2033.
- **Verified from prior audits (cited, not re-derived):** TQ-M1–M18, TQ-m1–m12, TQ-P1–P14, D1–D8, H-TQ-1–H-TQ-14 (audit #13); QA-M14/M15/M16 definitions (audit #5); QV-C1–QV-C5, QV-D1–QV-D3, D13/D14, QV-P1–QV-P5 (audit #28); TQ-M18 CHANGED (narrowed), TQ-P10 CHANGED (narrowed), TQ-P8 CHANGED (narrowed), recorded 4 of 34 / unrecorded 30 of 34 (deep sweep track C).
- **Inferred:** that "Store runs in `docs/qa/device_results.json`" means a single accumulating file (natural reading of plural runs + one path; the book never writes "accumulating"); that the single-file merge hazard is negligible at LexiForge's one-device, few-runs cadence (follows from the recorded-run history: at most one record per merged PR, no concurrent runners observed); that one-file-per-run matches the repo's existing practice (six one-file-per-run Markdown records under `docs/benchmarks/`); that D15's `status` enum is sound (covers the book's own vocabulary); that two-device runs need one JSON object per device (one `device_model` per object, unstated in the book); that the decoder's missing rows will misdirect the next triage (follows from the decoder being the triage sheet per audit #13 §5).
- **Unverifiable-from-repo:** PRs #36/#37 status (not re-checked); whether Glenn has run any unrecorded device check (process record, not in the repo); whether the Moto G rotation behaviour matches a JVM `recreate()` test (needs the device leg); CI retry history / actual flake occurrence (no retry data in the tree); whether the v1.2 PDF's printed layout matches the extraction (extraction only — no PDF re-render done).
- **Environment notes:** no gradle / NDK / device on this VM (all claims are code/text evidence or read-only local runs); no `git fetch` / `git pull` / `git clone` run per task instruction (head `e3191d8` taken as given, confirmed by `git ls-remote origin main` by the coordinator and all three tracks; local clone current at `e3191d8`, used directly); PR #23 worktree and PF-1/MC-1 branches (#36/#37) untouched; deep-sweep reports and PRs #57–#67 untouched; no code modified, nothing pushed, no PRs opened; read-only `gh` calls: one (`gh pr view 42`) by the coordinator, one by QVV-T3; none by QVV-T1 or QVV-T2.
- **Coordinator corrections to track claims:**
  - **C-QVV-1 — Extraction line count.** QVV-T1 states "771-line" extractions in §1/§5/§8. The files are **770 lines** (coordinator `wc -l` on all four extraction files; md5 `da831def…` identical across the three v1.2 extractions). The trailing form feed after the final newline likely caused the miscount. No finding depends on it.
  - **C-QVV-2 — Correction renumbering.** The tracks filed corrections under colliding provisional numbers (QVV-T1's T1-C1–C3, QVV-T2's T2-C1–C3, QVV-T3's T3-C1). The reconciled numbering in §5 is authoritative: QVV-C1 (C2 overstatement, T2-C2), QVV-C2 (cadence wording, folded into QVV-m1 — T1-C1/T2-C1), QVV-C3 (C10 title, notes C10 / T1 §4.2), QVV-C4 (byte-identical precision, T1-C3), QVV-C5 (grep method note, T1-C2), QVV-C6 (status-enum gloss, T2-C3), QVV-C7 (PR #42 head moved, T3-C1), QVV-C8 (notes D11–D14 line correction, coordinator). QVV-m1 (§4) is the cadence-drop finding, promoted from T1-C1/T2-C1 — it is filed once as a Minor, not also as a correction.
  - **C-QVV-3 — File-shape recommendation decided, dissent recorded.** QVV-T2 recommended one-file-per-run; QVV-T3 (and notes D15) recommended adopting the book's single-file path as printed. The coordinator adopts the book path (D15, §7) for the reasons stated there and records QVV-T2's dissent verbatim: one-file-per-run matches existing practice and avoids merge conflicts outright; revisit if a second concurrent runner appears.
  - **C-QVV-4 — QV-C4 disposition.** QVV-T2's §8 says QV-D1 is "narrowed, not closed" and treats QV-C4 as folded into the format discussion; the reconciled filing in §5 states it explicitly: **QV-C4 is CLOSED by v1.2** (timestamp + suite name now printed), superseded by QVV-C1's qualifications. No content lost.
