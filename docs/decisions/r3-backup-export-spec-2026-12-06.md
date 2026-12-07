# R3 — Backup / Export Path + SAF Import for User Data (SPEC)

**Plan:** R3 (audit #6, kotlin-10pack, §R3). **Closes:** X-M1, X-m11, X-m12.
**Status: SPEC-ONLY — decision-grade. No code in this PR.** The build lands only
after Glenn picks an option below. This document is the decision spec the
audit asked for: options, a recommendation, and the build shape for the
chosen option.

## 1. The hole (verified on main)

- `android:allowBackup="false"` (`AndroidManifest.xml`) and there is no export
  UI in `SettingsSheet`: uninstalling, or switching devices, silently destroys
  all user data — persona `.md` files, the Studio DB (mind maps, pins, lyrics),
  and settings.
- `backup_rules.xml` + `data_extraction_rules.xml` exist (PR #76, BU-P1) but
  they closed the device-to-device hole only — they do not give the user any
  export or import path.
- There is no import path for user-supplied files: zero `OpenDocument` /
  `takePersistableUriPermission` / `ACTION_OPEN_DOCUMENT` / `GetContent` hits
  on main; GGUF/lexicon live in `filesDir`, not `getExternalFilesDir` (X-m12).
- Whether `allowBackup=false` is deliberate or inertia is unverifiable from
  the repo — that intent question is decision 1 below.

## 2. Decisions (Glenn's calls)

### D1 — Intent of `allowBackup=false`

- (a) Deliberate: the no-auto-backup posture is intentional (user data stays
  on-device; no cloud copy ever). Then the fix must be user-initiated export,
  never silent backup.
- (b) Inertia: it was a default that was never revisited. Then (b) below
  becomes viable.

### D2 — Which mechanism

| Option | Shape | Effect |
|--------|-------|--------|
| **(a) SAF export (recommended)** | `CreateDocument` export of persona `.md` files + Studio DB (+ settings dump) via `FileProvider` share; `OpenDocument` import for `*.gguf`, lexicon `.db`, persona `.md`. | Preserves the no-auto-backup posture while closing the data-loss hole. No manifest change. |
| (b) `allowBackup=true` with rules | Flip the flag; backup-rules file excludes the 138–323 MB lexicon + GGUF models (they re-download). | Automatic backup, but a cloud copy of user data exists by default; needs Glenn to want cloud backup. |
| (c) Both | SAF export + `allowBackup=true` with rules. | Belt and braces; inherits (b)'s cloud-copy implication. |

**Recommendation: (a) SAF export of persona + `studio.db` (+ settings dump),
lexicon/models excluded.** The lexicon and GGUF models are re-derivable,
re-downloadable assets, not user data — they must never be backed up or
exported (they would bloat every backup by hundreds of MB). Option (b) only
if Glenn wants cloud backup; (c) only if he wants both.

## 3. Build shape for option (a) (for the builder, after Glenn picks)

- **Files:** `AndroidManifest.xml` (no flag change under (a); `FileProvider`
  already present for share — verify at build time), new export UI in
  `SettingsSheet.kt`, `PersonaMemoryStore.kt` / `StudioDatabase.kt` (read
  paths already exist), `ModelDownloadManager.kt` (import entry reusing the
  atomic-install tail), `LexiconRepository.kt` (reuse `replaceDatabase`).
- **Export:** `ActivityResultContracts.CreateDocument()` for persona `.md`
  files + Studio DB (+ settings dump) to a user-chosen folder.
- **Import:** `ActivityResultContracts.OpenDocument()` picker for `*.gguf`
  (+ `application/octet-stream`), `takePersistableUriPermission`, stream via
  `contentResolver.openInputStream(uri)` on `Dispatchers.IO` into
  `filesDir/models/` through the existing temp + `ATOMIC_MOVE` +
  `validateGguf` path (never `File(uri.path)`); same shape for a lexicon
  `.db` through `validateDatabaseFile` + `replaceDatabase()`; persona `.md`
  import into `PersonaMemoryStore`.
- **Hard rules:** do **not** back up or export the lexicon/GGUF blobs; no
  `File(uri.path)` anywhere; an imported lexicon passes the same validation
  gate as a downloaded one.

## 4. Acceptance (from the audit)

- User can export persona + studio data to a user-chosen folder and re-import
  it after reinstall; uninstall no longer silently destroys irreplaceable data.
- Lexicon/models explicitly excluded from backup and re-download cleanly.
- A `.gguf` already on the device appears in installed models without
  re-download.
- An imported lexicon passes the same validation gate as a downloaded one.
- No `File(uri.path)` anywhere.

## 5. Verification (after the build)

- Hosted CI green.
- Device test: export → uninstall → reinstall → import → persona + studio
  data intact; confirm lexicon re-download still works. Glenn-side run.

## 6. What this spec does not do

- No code, no manifest change, no UI change, no CI change.
- Does not settle D1/D2 — those are Glenn's calls, recorded here for him.
- Does not touch the BU-P1 backup-rules files or the D2D posture.
