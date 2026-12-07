# BG-P2 step-1 evaluation: WorkManager vs User-Initiated Data Transfer

Status: **evaluation only — vehicle NOT picked. Glenn's call (BG-D1).**
No code in this PR; no download is wrapped in either vehicle until Glenn
picks one.

## The workload

A user-tapped GGUF download (up to 2.1 GB) and, by the same shape, the
lexicon tiers. LA-P2 has landed (#95: resumable `.part` + `Range`), so the
vehicle no longer has to supply resume itself — it has to supply
process-death survival, cooperative cancellation, progress, and a
metered-network constraint (LA-D7), on top of the resumable downloader,
with the SHA-256 gate per SE-P1/SE-M2 and the free-space rule
`max(1.5x, sizeMb + 250)` per LA-M3.

Hard constraint (T3-m5, cited by audit #22): do **not** route these through
a `dataSync` ForegroundService — the 6-hour quota + `onTimeout()` +
5-second rule would apply. Expedited WorkManager avoids all three; UDT
never had them.

## Option A — WorkManager 2.12.0 (`CoroutineWorker`)

- Shape: `enqueueUniqueWork` (unique work per tier, `Policy.KEEP`),
  checkpoint on the `.part` anchor, cooperative cancellation via
  `isStopped` / `ensureActive()`, progress via `setProgress` (Data ≤ 10 KB
  — tier + bytes only), constraints for metered networks. Cancellation
  becomes `cancelUniqueWork` (also closes BG-m5 for the lexicon path).
- Pros: API 26+ (the app's whole range, no floor change); mature test
  tooling (`WorkManagerTestInitHelper` + `TestDriver` unit tests);
  app-observable progress and state; `dumpsys jobscheduler` inspection.
- Cons: a new dependency and a Worker + constraints + notification
  surface to own; expedited work shows a foreground notification and is
  subject to the expedited quota (avoided, not absent); the download is
  user-initiated but WorkManager does not know that — the app must encode
  it via constraints and unique-work policy.
- Testability: kill-and-resume device check (Glenn-side) +
  `dumpsys jobscheduler` inspection.

## Option B — User-Initiated Data Transfer (API 34+, recommended)

- Shape: UDT is JobScheduler-backed and user-initiated by construction —
  the system owns the notification and the transfer's priority, and the
  job survives process death. Same `.part` checkpoint, same cooperative
  cancellation (JobScheduler cancel), same SHA-256 and free-space gates.
- Pros: the vehicle matches the UX (the user tapped a 2.1 GB download) by
  construction, with no expedited-work quota dance and no notification for
  the app to own; the smallest amount of app-owned scheduling machinery.
- Cons: API 34+ only — the app's `minSdk` is 26, so pre-34 devices need a
  fallback (the current app-scoped downloader, kept as the fallback path)
  or an explicit decision to scope BG-P2 to API 34+; app-side progress
  observation is weaker than WorkManager's `setProgress` (the system owns
  the transfer UI); the least-tested vehicle in this codebase (no UDT
  anywhere in the repo today).
- Testability: same kill-and-resume device check (Glenn-side) +
  `dumpsys jobscheduler` inspection; the API-34 floor itself is a
  build-time fact, not a device question.

## Recommendation

**Option B (UDT), pending Glenn's pick** — the queue's lean, for the
reason the audit's step 1 states: UDT is JobScheduler-backed and
user-initiated by construction, and it may be the better vehicle for a
user-tapped 2.1 GB download. The API-34 floor is the one cost, handled by
keeping the current downloader as the pre-34 fallback (no second vehicle
is built unless Glenn asks for one). If Glenn rejects UDT, the fallback is
Option A (WorkManager), with no re-evaluation needed — the criteria above
are the record either way.

## What happens after the pick

Step 2 of BG-P2 (only after the pick): wrap the resumable downloader in
the chosen vehicle, with the checkpoint / cancellation / progress /
metered-constraint / SHA-256 / free-space shape above, plus
`WorkManagerTestInitHelper` + `TestDriver` unit tests (WorkManager) or
their JobScheduler equivalent (UDT), the kill-and-resume device check, and
`dumpsys jobscheduler` inspection. BG-P4 (lexicon Cancel) closes without
code if BG-P2 lands first (`cancelUniqueWork` / JobScheduler cancel).
BG-D1's "first adopter" half — whether LexiForge's downloads are the
first WorkManager/UDT adoption across Glenn's apps — is a separate call;
this evaluation is about the vehicle, not about who goes first.
