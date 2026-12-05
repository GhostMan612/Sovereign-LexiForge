# Handbooks

## Offline Backup, Restore, Encrypted Portability & Schema Migration — Complete 10-Pack Masterbook

- **Set:** #59 (Wave 4, book 4 of 5) — the X-M1 book.
- **File:** `offline_backup_restore_encrypted_portability_complete_masterbook.pdf` (1,299,748 bytes, 12 pp, A4)
- **Notes:** `~/workspace/research_notes/offline-backup-restore-portability-master-handbook-notes.md`

Closes matrix gap #8: backup, restore & data portability (LexiForge X-M1). The
book names LexiForge in its worked example (Pack 4 suggests the filename
`lexiforge-backup-2026-12-05.sbk`) — it is written for Glenn's repos, not generically.

### Fit — LexiForge (strongest fit)

**X-M1 confirmed live.** LexiForge has zero export/backup/restore primitive of any
kind: zero SAF hits, zero Argon2 hits, zero EncryptedSharedPreferences hits, zero
backup hits in app code. Studio DB is plaintext (SE-M3, stands). **Prompt 1 is the
X-M1 work order, verbatim** — `BackupRestoreManager` snapshotting Room/SQLite WAL
via VACUUM INTO + `PRAGMA quick_check`, packing referenced relative media (STORED)
+ `manifest.json` (SHA-256 digests, `db_schema_version`) over SAF, restoring via
staged Zip-Slip / SHA-256 verification, stale `-wal`/`-shm` deletion, Room migration
upcasting, automatic rollback.

- **The `allowBackup="false"` D2D finding (C2, verified, new):** `allowBackup="false"`
  does NOT stop device-to-device transfer on API 31+ — that needs
  `data_extraction_rules.xml`. LexiForge (targetSdk 35) has `allowBackup="false"` and
  no `data_extraction_rules.xml` / no `backup_rules.xml`, so D2D still transfers app
  data. It accidentally softens X-M1 on phone-to-phone moves (the plaintext
  `studio.db` would transfer) — uncontrolled, unverified, and it does nothing for
  uninstall (which wipes everything). It must be decided deliberately, not left
  accidental (D3). MemoirForge has the complete "back up nothing" setup and is the
  model for Prompt 3.
- **Room v1 / `exportSchema=false` (C5):** `StudioDatabase.kt` is Room, version = 1,
  `exportSchema = false`, no migrations, no `fallbackToDestructiveMigration`. There
  is no migration history at all, so the first schema bump crashes unless a
  Migration is added, and `exportSchema = false` means Pack 9's golden-fixture
  discipline has no schema JSON to anchor to. The only rollback-shaped code in the
  app protects the bundled lexicon download (`lexicon.db.bak` atomic-move rollback),
  not user data — mind maps, nodes, edges, lyrics in `studio.db` have no equivalent.

### Corrections to the book (do not quote its numbers)

- **C1:** the book's size numbers are template values. LexiForge's bundled
  `lexicon.db` is 200,704 bytes (0.19 MB), not 137 MB; its GGUF models are
  491 / 1,117 / 2,105 MB, not "141 MB Whisper weights" (LexiForge has zero
  `whisper` hits). The advice direction (rebuildable assets in
  `noBackupFilesDir`, never in backups) is right; the numbers are invented.
