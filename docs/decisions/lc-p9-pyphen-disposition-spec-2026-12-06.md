# LC-P9 — `pyphen` disposition spec (LC-D2)

**ELECTION RECORD (landed with this PR, 2026-12-06):** Option A adopted —
`pyphen` 0.19.0 elects **LGPL-2.1-or-later**. Source: the recommendation in
§"Options / A" of this spec, adopted under Glenn's full auto-accept /
auto-merge authorisation (6 Dec ~18:30 CST). The election is recorded in
`etl/requirements.txt` (comment beside the pin), `etl/LICENSES.md`,
`THIRD_PARTY_LICENSES.md`, and the in-app notices asset
(`android/app/src/main/assets/licenses/third-party-notices.txt`). The
"SPEC-ONLY / no election is made" status below is the spec's pre-decision
state, retained verbatim for the record.


**Status: SPEC-ONLY. No election is made in this document. The decision is
Glenn's (LC-D2).** This spec exists so the decision can be taken on evidence,
not in a PR body, and so LC-P9 can be built the moment it is answered.

## The fact to decide

`pyphen` 0.19.0 (`etl/requirements.txt`, pinned) is tri-licensed — PyPI
`license_expression: 'GPL-2.0-or-later OR LGPL-2.1-or-later OR MPL-1.1'`
(re-verified live 2026-12-06) — and no election is recorded anywhere in the
repo (audit #19 LC-M8). Under the Pack 9 tiers an unelected tri-license
reads as UNKNOWN, which the fail-closed gate (LC-P5 / LV-P1) hard-blocks.
LC-P9, and therefore the gate's landing, waits on this election.

Scope-limiting facts (verified, audit #19 §6 / LC-M8):

- `pyphen` is **build-time only**: lazy import at `etl/build_lexicon.py:421`,
  Tier-3 syllable backfill. It is never linked into the APK and its output
  is data (syllable strings), not code.
- The election is a **record-keeping fix, not a rewrite**: whichever branch
  Glenn picks, the code change is a comment in `requirements.txt` plus the
  license line in `THIRD_PARTY_LICENSES.md` and `etl/LICENSES.md`.
- No AGPL anywhere; no GPL/AGPL in the shipped app. This decision does not
  touch the app's license posture.

## Options

### A. Elect LGPL-2.1-or-later — RECOMMENDED

Record the election in `requirements.txt` (comment beside the pin),
`etl/LICENSES.md`, and `THIRD_PARTY_LICENSES.md`. No code change.

Why this branch:

- LGPL-2.1-or-later is the better-understood of the two surviving
  licenses: `pip-licenses` and Trivy both classify it deterministically,
  and it lands in Pack 9's "Review Required" tier, not "Hard Block".
- MPL-1.1 (option B) is a legacy license (superseded by MPL-2.0 in 2012);
  scanner and policy tooling around the 1.1 text is thinner, and citing a
  superseded license for a new election is the weaker record.
- Build-time-only use means the election carries no distribution
  obligation into the APK: the library is never shipped, so the LGPL's
  linking/notice duties do not attach to any distributed artifact. The
  election exists so the dependency is classifiable, not because the app
  distributes LGPL code.

Cost: one comment + two doc lines. Risk: none identified — the election is
explicitly permitted by the tri-license.

### B. Elect MPL-1.1

Same shape as A (record the election in the same three places), different
license. Also keeps `pyphen`, also lands in "Review Required".

Why it is second: MPL-1.1 is file-level copyleft and, like LGPL-2.1, is
satisfied trivially by build-time-only use — but it is a superseded
license version with thinner tooling support, and there is no advantage
over LGPL-2.1-or-later on this fact pattern (no MPL-licensed code is
modified or distributed). Pick B only if Glenn prefers the MPL family on
principle.

### C. Swap the Tier-3 backfill to a permissive hyphenator and drop `pyphen`

Remove `pyphen` from `requirements.txt` and replace the Tier-3 backfill
with one of:

- **C1 — HyperHyphen (Apache-2.0).** PyPI package, C implementation,
  "hyper fast word hyphenation", multiple languages. Caveats, verified
  from its own PyPI page: the author states it is "not a feature complete
  implementation" and "will only suggest hyphenation points, without
  consideration of word modification or language-specific rules", and
  recommends Pyphen/PyHyphen for completeness. Output parity against
  `pyphen`'s Tier-3 backfill is **unverified** — the ETL suite
  (`test_parse_arpabet.py`, `test_pipeline.py`) would need a parity run
  before this branch could land, and a parity gap would mean re-deriving
  syllables for the affected words.
- **C2 — Small in-repo rule-based fallback.** The Tier-3 backfill only
  fires where Tier-1 (CMUdict ARPAbet) and Tier-2 fail, so the fallback
  covers a minority of words. A vendored rule set is real work with real
  regression risk on the same parity question as C1, for a dependency
  whose license problem is already solvable by a one-line election.

Why C is third: it trades a one-line record-keeping fix for a code change
plus a parity measurement, to remove a dependency that is build-time only,
never distributed, and already electable into a permissive-compatible
posture. C is the right branch only if Glenn wants zero copyleft-family
licenses anywhere in the tree on principle — including build-time tooling.

## What LC-P9 builds once Glenn answers

Whichever branch is picked, LC-P9 is:

1. The election (A/B) or the swap (C) in `etl/requirements.txt`.
2. The license line updated in `etl/LICENSES.md` and
   `THIRD_PARTY_LICENSES.md` (and the in-app notices asset if the
   dependency changes).
3. The `wn` license recorded in the same pass (already done — `wn` 1.1.1
   is MIT, closed by LC-P7 / LC-m13; nothing to do here).
4. A `pip-licenses` run classifying `pyphen` deterministically — the
   acceptance proof that the gate (LC-P5) will not fail on it.

## Sequencing

LC-P9 gates LC-P5 / LV-P1 landing (an unelected tri-license reads UNKNOWN
and fails the gate on first run). It does not gate LC-P7 or LC-P1, which
record the unelected state honestly and land first.
