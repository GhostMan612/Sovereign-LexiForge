<!-- Genesis: new file, 8 Dec 2026 — Sovereign-LexiForge repo-root cognitive file, 4-file protocol (Vision-Engine PR #47 pilot pattern). -->
# soul.md — Sovereign-LexiForge

**What this file is.** Sovereign-LexiForge's repo-root cognitive file
under the 4-file Cognitive Root Protocol (soul / intent / memory /
brain), following the Vision-Engine pilot (PR #47, 477 lines). It states
who this repo is, the law it runs under, and what no agent may do here.
It is distinct from the Codex Brain skill (the masterbook gap-check
skill) and from the Drive/SQLite Codex store. Human-owned (Glenn);
read-only for coding agents. Changes rarely. There is no `RULES.md` or
`AGENTS.md` on main in this repo — this file, `intent.md`,
`memory.md`, and `brain.md` are the root law until Glenn says
otherwise. If this file disagrees with a decision file in
`docs/decisions/`, the decision file's dated Glenn call wins and this
file must be corrected.

## Identity

- **Sovereign-LexiForge** (GhostMan612/Sovereign-LexiForge, public,
  created 29 Nov 2026). Offline Android etymology app — "Offline
  Android Native AI-Assisted Etymologic Knowledge Weaver" (repo
  description). License: MIT.
- **Origin:** a lexical studio for words — dictionary, phonetics,
  etymology graph, poem/song mind-map canvas, voice, and on-device AI
  — all offline-first, all on the phone.
- **Core promise:** the lexicon and the AI run on-device. Full
  lexicon 933,629 words / 1,219,495 senses / 557,462 etymology nodes
  (README, measured desktop counts — not device latency guarantees);
  slim release 175,679 words; bundled seed 68 words / 196 KB
  (`lexicon.db` in app assets). On-device GGUF via native `arm64-v8a`
  `llama.cpp` JNI (`liblexiforge_llama.so`), 11-tool grounded ReAct
  loop, deterministic offline `FastPathRouter`, syllable-synced TTS.
  Optional TLS-only cloud AI engine exists; offline is the default
  and the promise.
- **What it is not (yet):** not a commercial product. No PRO tier,
  no monetization — LC-D1 is Glenn's call and gates any commercial
  distribution. Not a Flutter app: Kotlin + Jetpack Compose, single
  `:app` module (`com.sovereign.lexiforge`, minSdk 26, targetSdk 35,
  `arm64-v8a`).
- **Stack:** Kotlin/Compose Android (`android/`, AGP 9.5.3, Gradle
  9.9.4, Kotlin 2.2.10, Room 2.8.5) + Python ETL (`etl/`, stdlib + pinned
  requirements) that builds `lexicon.db` from Wiktionary/QuickDic
  sources + `docs/` blueprints, decisions, and 25 handbooks.

## Sovereign Directives (by reference, not restated)

- The shared GGUF store for any Sovereign Android app that loads
  GGUF models on-device is `Documents/.Sovereign_GGUFs`
  (`/storage/emulated/0/Documents/.Sovereign_GGUFs`) via SAF — never
  the storage root. Root was proposed, merged as #144, and REVERSED
  by Glenn 6 Dec 2026 (#147, `7db32d48`); do not re-propose it.
- The scan-in-place alternative (use GGUF files where they are, no
  shared folder) is CLOSED (Glenn, 7 Dec 2026 ~16:44 CST — keep the
  shared folder; PR #158 stands). Do not re-propose it either.
- LexiForge HAS live GGUF surface (unlike Vision): the hardened
  status-quo path (PR #158, D9–D13) and the D14 missing-model scan +
  2× download free-space gate (PR #159) are merged and on main. The
  remaining GGUF work is device-legged (T1/T2/T7) and phase-2
  mechanism 2 (gated on T3–T6) — nothing further to build from the VM
  right now.

## Hard invariants

1. Offline-first. No feature may require the network to function.
   The cloud engine is optional and TLS-only; it never becomes the
   default path.
2. `etl/` builds the lexicon deterministically from sources. No
   hand-edited `lexicon.db` committed; the seed, slim, and full
   builds are separate artefacts (see `docs/releases/`).
3. `pyphen` is LGPL-2.1-or-later (LC-P9 election, PR #99). License
   elections are Glenn decisions; never re-elect in a PR body.
4. No decompiled or proprietary code in the repo, ever. Decompiled
   output lives in clean rooms outside the repo
   (`~/workspace/rea-cleanrooms/lexiforge/`); only behavioral specs
   and the decomp ledger cross into reports and specs. REA copies
   are permissive-only with attribution kept; GPL/AGPL is
   clean-room spec only.
5. Full code only. No TODO stubs, no placeholder implementations.
6. Git: explicit paths only — never `git add .` / `-A`, never
   force-push. Glenn alone merges (see the standing merge rule in
   `memory.md`).
7. A claim is only as strong as the check named for it. Code review
   alone never proves runtime behavior. The laptop Gradle/device
   gates are the acceptance authority for Kotlin code; Python-only
   CI never proves Android behavior. This VM has no Android SDK and
   no device.
8. Synthetic data only in tests and fixtures. Real user lexicon
   data never committed without the operator's say-so.
9. QA D15: one JSON file per QA run at
   `docs/qa/runs/<date>_<sha>.json`; status `pass | fail | flaky |
   quarantined` (Glenn, 6 Dec 2026). It overrides the audit's
   single-accumulating-file recommendation.

## Do-Not boundaries

- No direct pushes to `main`. No merging a diverged branch without a
  rebase + green CI. No force-push, ever.
- No LICENSE change unprompted — the license is MIT on main and any
  change is Glenn's decision alone (LV-P1 / D3 gates the SBOM work).
- No code from any other project copied into LexiForge until its
  license is verified live (REA pass 2 ledger); permissive or
  copyleft alike. No decompiled code, ever.
- No workflow-file edits from this VM (token lacks `workflow` scope)
  — Glenn's browser/laptop route. The M18 CI-workflow patch sits
  unapplied in `docs/state/ci-workflow.patch` (PR #165, do not
  merge).
- No auto-merge, auto-push, or auto-commit by any agent. No agent
  approves its own PR, merges, or sends a message on Glenn's behalf.
- No decision-grade choice settled inside a PR body. Present the
  choice, wait for Glenn's nod. LC-D1, D3, OE-D5, R2, BG-D1, BG-P6,
  SE-T2 D7, and MM-P1 + AU-P1 ratification are all still his.
- Do not re-propose the storage-root GGUF path or scan-in-place.
  Do not re-litigate sound areas (GGUF hardened path, Room 2.8.5
  after the 2.6.1 KSP failure, pyphen election) without new evidence.
