# SE-M3 — SQLCipher key custody & export design

**Status:** IMPLEMENTED 12 Dec 2026 (grill decision 12 Dec 2026: design key
custody first, then build). The build is `StudioDatabaseKeyManager` (key
lifecycle), `StudioDatabaseCrypto` (plaintext→encrypted file
transformation) and the SQLCipher open path in `StudioDatabase`, proven
on-device by `StudioDatabaseEncryptionTest`. **Scope:**
encrypting `studio.db` (user maps, lyrics, pins) with SQLCipher, and the
key lifecycle around it. The lexicon stays a read-only shipped asset;
this is about the one Room database holding user-authored content.

## 1. What is being protected, and from what

`studio.db` holds user-authored maps, lyric lines, and pins. Today it is
plaintext in app-private storage (`/data/data/com.sovereign.lexiforge/databases/`),
already excluded from cloud backup and device transfer
(`data_extraction_rules.xml`, `backup_rules.xml`). The real threats a
lock addresses:

| Threat | Plaintext today | With SQLCipher |
|---|---|---|
| Another app reading the file | Blocked by the OS sandbox | Blocked twice |
| Rooted device / forensic image | Readable | Unreadable without the key |
| ADB backup / device transfer | Excluded by rules | Excluded + encrypted |
| Lost/stolen unlocked phone | Sandbox only | Sandbox + encryption |

The honest summary: on an unrooted device the gain is defence in depth;
the meaningful gain is on rooted/forensic/lost-device scenarios.

## 2. Key custody options

| Option | Mechanism | Survives app update | Survives Clear Data | Survives device restore | Notes |
|---|---|---|---|---|---|
| **A. Android Keystore-wrapped random key** (recommended) | Generate a 256-bit key once (`SecureRandom`), wrap it with a Keystore AES key (`setUserAuthenticationRequired(false)`), store the wrapped blob in app-private files | Yes (Keystore entry survives updates) | Keystore entry is deleted with the app | No (Keystore keys are non-exportable, never restored) | Standard Android practice. Key material never exists in plaintext on disk. |
| B. Passphrase-derived (PBKDF2/Argon2) | User sets a passphrase; key derived at unlock | Yes (prompt each unlock) | Only with passphrase | Yes, with passphrase | True portability, but a UX burden and an unrecoverable-loss footgun. |
| C. Both (Keystore default, passphrase export) | A by default; optional passphrase export for migration | Yes | No (unless exported) | Only if exported | Best long-term, largest build. |

**Decision for the build (when it happens): A now, C later.** A is
invisible to the user and closes the root/forensic hole. The passphrase
export (C) is the answer to device-restore, and it belongs with a
user-facing "export my data" feature (R3 backup/export spec), not this
one.

## 3. Lifecycle

1. **First open after the feature lands:** detect plaintext DB
   (`PRAGMA cipher_version` empty / file not encrypted). Generate key,
   wrap with Keystore, `ATTACH ... AS encrypted KEY ...; SELECT
   sqlcipher_export('encrypted'); DETACH;` then atomically replace the
   plaintext file (`Files.move` REPLACE_EXISTING, the #231 pattern) and
   keep a `.bak` until one successful open of the encrypted file.
2. **Normal open:** unwrap the key from Keystore → pass to
   `SupportOpenHelperFactory` → Room opens. Keystore failures (the
   invalidated-alias case KeystoreApiKeyStore already self-heals for API
   keys) must **fail closed with a clear message**, never silently
   recreate a key (that would create an empty DB beside the unreadable
   one).
3. **Key loss = data loss.** If the Keystore entry is gone (Clear Data,
   OS bug, some device migrations), the DB is unreadable. The app must
   offer "start fresh (delete old DB)" explicitly, and never crash-loop.
4. **Export/backup (future, C):** passphrase re-wrap of the same data
   key, plus a versioned container so a restore can migrate.

## 4. Migration & compatibility constraints

- Room versioning stays version 1 while encryption is introduced: the
  encryption change is a *file* transformation, not a schema change.
  `studio.db` v1 + `schemas/1.json` (committed in #231) remain the
  baseline.
- The `DownloadDatabase` and `offline_cache.db` are NOT in scope
  (regenerable caches/state); only user-authored content is.
- SQLCipher is a native library: it must pass the 16 KB ELF gate
  (`scripts/check_16kb.py`, wired in CI) before merge, and the
  arm64-v8a ABI must be proven on the Moto G.
- Backup/data-extraction rules already exclude the DB; with encryption
  the restore-must-not-lose-data question changes: a device transfer
  that excludes the DB is unchanged, but a Keystore-less restore opens
  to "key lost" (section 3.3).

## 5. Build order (when approved)

1. Key manager (Keystore wrap/unwrap + fail-closed states) with JVM
   tests for every state transition (wrapped key present/missing/
   invalidated).
2. Encrypted-open path + plaintext→encrypted migration with a real
   SQLCipher-backed Robolectric test and a `.bak` rollback test.
3. Device leg: Moto G with existing data → update → open (migration
   runs) → data intact → root-less read of the file fails to open in
   `sqlite3` without the key.
4. Export (C) deferred to the R3 export feature.

## 6. Decision record

Grill 12 Dec 2026: **design first, build deferred**. This document is the
design deliverable; the build is a future WO gated on it.
