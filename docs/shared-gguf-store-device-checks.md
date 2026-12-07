# Shared GGUF Store — device checks (laptop / phone)

These checks CANNOT run on the build VM or in CI (no Android SDK here,
`testDebugUnitTest` never builds the native `.so` and never touches SAF).
Run them on the laptop + Moto G 5G 2025 (serial `ZT4222BMWN`, Android 16,
4 GB RAM) after the PR merges, or on the PR branch before merging if the
laptop is handy. Never claim a result that was not run.

Setup: `./gradlew:app:assembleDebug`, install on the Moto G, grant no
permissions up front. The shared folder is picked in Settings → Device &
On-Device AI → Shared Model Folder (Documents is the recommended parent).

## D1 — First-run onboarding + shared download (LITE)

1. Fresh install (clear app data). Open Settings → Device & On-Device AI.
2. The Shared Model Folder section offers "Choose Shared Folder" and no
   download starts on its own.
3. Tap it, pick Documents. Accept: the section now reads
   `Folder: Documents / .Sovereign_GGUFs` and offers Change folder / Rescan.
4. Verify in a file manager (or `adb shell` + SAF dump): a folder named
   exactly `.Sovereign_GGUFs` exists under Documents, containing
   `models.json`.
5. Tap "Download Recommended Model" (LITE, 491 MB). Watch progress, then
   let it finish.
6. Accept: `models.json` has one entry for
   `qwen2.5-0.5b-instruct-q4_k_m.gguf` with the catalog SHA-256
   `74a4da8c…` and a `verified_at`; the file is in `.Sovereign_GGUFs`;
   nothing landed in the app's private `files/models` dir; Settings shows
   the model as verified and suggests it.

## D2 — fd load on device (the load path CI cannot cover)

1. With LITE in the shared folder, start a chat turn in ONBOARD_GGUF mode.
2. Accept: the first turn loads and answers (no `GGUF_CANCELLED`, no
   "model failed verification"); a second turn answers faster (model warm —
   the fd is held across turns).
3. `adb logcat`: no copy of the model into app cache, no
   `FileNotFoundException` on `/proc/self/fd/`.
4. Background the app for 5 minutes, foreground, ask again. Accept: the
   turn still answers (the held fd survived; if the OS reclaimed it, the
   failure must be a clean "model could not be prepared" error, never a
   crash or a stale reply).

## D3 — Migration of a legacy private model (one-time)

1. On the pre-PR build, download LITE the old way (private dir) — or push
   the file into `files/models` via `adb push` and restart the app.
2. Update to this build. Open Settings.
3. Accept: a prompt "Move qwen2.5-0.5b-instruct-q4_k_m.gguf (491 MB) to
   the shared folder?" appears once, with Move / Not now.
4. Tap Move. Accept: the file appears in `.Sovereign_GGUFs` with a
   matching SHA-256 in `models.json`, the private copy is gone, and the
   prompt never returns on later launches.
5. Repeat with a second legacy model, tap Not now. Accept: it keeps working
   from the private dir; the prompt does not return on the next launch;
   it returns only after the next app update (versionCode bump).

## D4 — Grant loss re-prompts, never silently falls back

1. With a shared folder set up, revoke the grant: Android Settings →
   Apps → LexiForge → Permissions → Files and media → remove access
   (or pick a different folder in-app, then delete the old one).
2. Open Settings → Device & On-Device AI.
3. Accept: the Shared Model Folder section is back to "Choose Shared
   Folder"; the Download button opens the picker; no model downloads
   privately and no turn loads a model from a private fallback.

## D5 — Download resume + cancel leaves no partial in the folder

1. Start the BALANCED download (1,117 MB) on a slow connection; cancel
   mid-way.
2. Accept: `.Sovereign_GGUFs` contains no partial `.gguf` and no `.tmp`;
   Settings shows Cancelled.
3. Start the same download again. Accept: it resumes (progress jumps past
   the cancelled point) and completes; the final SHA-256 matches the
   catalog pin `6a1a2eb6…`.

## D6 — SHA mismatch is refused, never loaded

1. Put a file named `qwen2.5-0.5b-instruct-q4_k_m.gguf` with wrong bytes
   (e.g. a truncated copy) into `.Sovereign_GGUFs` from another app.
2. Open Settings → Rescan, then start a chat turn.
3. Accept: the turn replies "Model failed verification: … does not match
   the expected SHA-256. It will not be loaded." — no crash, no fallback
   to another model, no load of the bad file.

## D7 — Unknown (non-catalog) model needs explicit confirmation

1. Drop a real GGUF that is not in the catalog (any small model) into
   `.Sovereign_GGUFs` from another app. Rescan.
2. Accept: Settings lists it as unverified with a Confirm button; a chat
   turn refuses with "not a known catalog model" and names its SHA-256.
3. Tap Confirm in the dialog (file + SHA-256 shown). Accept: the next
   turn loads it; the dialog never reappears for that hash.

## D8 — Suggester on the Moto G (4 GB)

1. With no model present, open Settings.
2. Accept: the suggestion is LITE (smallest fitting download) and PRO is
   never suggested; the text states size + expected RAM + reason.
3. Download BALANCED, rescan. Accept: the suggestion switches to the
   verified BALANCED already present.
4. (8 GB+ device, if available): with nothing present the suggestion may
   be LITE still (smallest fitting download); with PRO present and
   verified, PRO is suggested. PRO is never suggested on the 4 GB Moto G.

## D9 — Change folder / second app

1. Tap Change folder, pick Download. Accept: a new `.Sovereign_GGUFs`
   is created/adopted there; the old folder's models are not re-downloaded
   automatically (they stay in the old folder until moved by hand).
2. (When a second Sovereign app ships the store) Install it, pick the
   same Documents parent. Accept: it adopts the same `.Sovereign_GGUFs`,
   sees LexiForge's models in its scan, and does not re-download them.

## D10 — Move models from a storage-root install (revert safety net)

1. On a build where the shared folder was set up at the internal-storage
   root (the 6 Dec root call, reverted the same day), put a GGUF in the
   root `.Sovereign_GGUFs` folder.
2. Update to this build. In Settings → Device & On-Device AI, with the
   Documents shared folder set up, tap "Move models from storage-root
   folder" and pick the root `.Sovereign_GGUFs` folder itself.
3. Accept: the model appears in the Documents `.Sovereign_GGUFs` with a
   matching SHA-256 in `models.json`, the root copy is gone, and the
   result line reports it as moved. Tapping it again reports 0 moved
   (already-moved files are skipped, never re-migrated).
