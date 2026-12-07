# BG-P6 spec: fast-path pin durability — what is live, what is specced

Status: **failure-feedback half VERIFIED live; durable half SPEC-ONLY.**
No code in this PR. The durable half is gated on the K6 migration
infrastructure and on Glenn's call — see Options.

## What the audit asked for (BG-P6, closes BG-m6)

"Persist the pin intent (or at minimum surface the `runCatching` failure
to the user / a log) instead of silent fire-and-forget. Smallest fix: keep
the `appScope` launch, add failure feedback; larger fix: write-then-execute
via the Studio DB so a process death replays it. Do not promote to
WorkManager without a BG-D1-adjacent call."

## Verified live on main (6 Dec 2026): the smallest fix is already delivered

The `appScope.launch { runCatching { … } }` fire-and-forget path the audit
cited (at `20a91db`) no longer exists on main:

- Voice path: `FastPathRouter.handlePin` runs the pin synchronously in the
  turn and converts failure into a user-facing turn —
  "I couldn't pin $word to your mind map. Please try again." — with a
  `pin_to_mindmap_failed($word)` tool event. Success is confirmed only
  after the Room write has committed. Proven by
  `FastPathRouterTest`, "pin failure is reported instead of falsely
  confirming success" (failure injected as `Result.failure`, asserted
  spoken reply + tool event).
- LLM-tool path: `LexiconToolRegistry.execute("pin_to_mindmap")` returns a
  typed `ToolResult.error` (MC-2 envelope) for a missing word or an unknown
  `branch_type`; a `StudioDao.pinWord` throw propagates out of `execute()`
  (no catch inside `execute()`) to the orchestrator's tool-error handling
  rather than being swallowed. The re-verification queue's "no
  user-visible signal" evidence is therefore stale — the signal exists on
  both pin paths.
- The pin still goes through exactly one path (M9): the fast-path delegate
  and the LLM tool both execute `LexiconToolRegistry.execute` →
  `StudioDao.pinWord`.

BG-P6's smallest fix is closed as already-delivered; no code is needed
for it and none is in this PR.

## The remaining gap (spec-only): process death between tap and write

If the process dies between the pin tap and the `StudioDao.pinWord` write,
the pin is lost with no trace — the turn dies with it, so the user gets
neither a confirmation nor a failure. The window is narrow (the work is
small and fast) and the user can re-pin by voice, which is why this is a
spec, not an emergency build.

### Option A — Studio-DB write-then-execute (recommended)

Persist the pin intent in the Studio DB before executing it; replay
pending pins on startup; delete on success. This is the audit's larger
fix, and it is the only option that makes the pin durable in the same
store that owns the pin. **Gated on:** the K6 / SQ-P5 Room migration
infrastructure (a pending-pins table needs a Room version bump +
migration; `exportSchema` is on but `schemas/1.json` is still uncommitted
and no migration scaffold exists). Also needs Glenn's call on whether pin
survival across reboots is wanted at all — the audit's own constraint
("do not promote to WorkManager without a BG-D1-adjacent call") applies
to any durability shape that survives a reboot, not just WorkManager.

### Option B — File-backed pending-pin outbox (not recommended)

A `pending_pins` file in `filesDir`, replayed on startup. Rejected: a
second source of truth next to the Studio DB, duplicating exactly the
durability Room already owns, and it would have to be migrated into Room
anyway when K6 lands. Do not build this as a shortcut around the K6 gate.

### Option C — Accept the window (fallback)

Record the sub-second loss window as accepted: a pin lost to a process
death is re-pinned by voice, and the failure-feedback half above already
covers every failure the user can act on. This is the correct outcome if
Glenn declines Option A.

## Recommendation

Option A, after K6 lands and Glenn confirms pin survival across reboots
is wanted; Option C if he declines. Do not build Option B. No WorkManager
involvement in any option without a BG-D1-adjacent call.
