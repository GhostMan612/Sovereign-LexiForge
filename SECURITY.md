# Security & Privacy Policy — Sovereign LexiForge

Sovereign LexiForge is designed from the ground up as a **local-first, zero-telemetry** application.

## Privacy Guarantees

- **Offline by Default**: Core dictionary lookups, phonetic rhyming, semantic ontology, etymology tracing, poem/song mind maps, voice fast-path commands, and on-device GGUF AI run 100% locally with zero network traffic.
- **Optional TLS-Only Hybrid Mode**: External AI endpoints (`OpenAiCompatibleLlmProvider`) are disabled by default and opt-in through Settings. Production/hybrid cloud calls require HTTPS/TLS; cleartext traffic is blocked globally in `res/xml/network_security_config.xml` — there are no loopback or LAN exceptions.
- **No Backup Leakage**: `AndroidManifest.xml` enforces `android:allowBackup="false"` so private creative drafts (`studio.db`), API keys, and local settings are not silently uploaded to third-party cloud backup services.
- **Minimal Permissions**: Only `RECORD_AUDIO` (requested at runtime when using the Voice Orb) and `INTERNET` (used only when the user explicitly triggers DB/model downloads or enables optional cloud hybrid mode).
- **Platform Speech Caveat**: Android's `EXTRA_PREFER_OFFLINE` is a hint, not a guarantee. Speech recognition may use the platform provider's network if an offline language pack is unavailable. Typed commands and local GGUF inference do not require it.
- **Cloud Keys at Rest**: AES-GCM ciphertext and IV are stored separately from ordinary settings; the non-exportable AES key is held in Android Keystore. Legacy plaintext is removed only after successful encryption. Failed migration is reported and may leave the legacy value pending recovery; applying unrelated settings with a blank recovery draft does not delete it. Hardware-backed protection is device-dependent.

## Database & Input Hardening

- **Read-Only Lexicon**: `lexicon.db` is opened strictly `OPEN_READONLY` with synchronized atomic temp-file copy on initialization.
- **Query Injection Prevention**: All `LexiconRepository` queries use parameterized SQLite bindings, explicit `LIKE` wildcard escaping, and FTS5 token quoting with exception guards so malformed user input cannot crash or inject SQL.
- **Validated File Swaps**: Lexicon `.download` files pass gzip CRC, declared compressed length, SQLite `quick_check` and `db_meta.schema_version` checks before replacement. GGUF `.tmp` files must match declared length and the `GGUF` magic header. Both use atomic moves where supported. These structural checks are not cryptographic authenticity verification.
- **GGUF Trust Gate**: A model file is only loaded after its SHA-256 is checked. Catalog tiers are pinned to published hashes (shared folder and legacy `filesDir/models` alike); in the shared folder a file no catalog knows loads only after the user confirms its exact hash in Settings → Models, and the legacy path refuses unknown files outright (a pinned file that fails its hash is refused everywhere, never silently replaced). Verification results are cached per file `name:size:mtime` for the process, and the decision + digest are logged for diagnostics.
- **Encrypted User Database (SE-M3)**: `studio.db` (mind maps, lyrics, pins) is a SQLCipher database. The 256-bit key is generated randomly per install and wrapped by a non-exportable Android Keystore AES-256-GCM key; only the wrapped blob is stored app-privately. On the first launch after upgrading, an existing plaintext database is exported into an encrypted one (same Room schema version), verified, and atomically swapped; the plaintext original is kept as `studio.db.plain.bak` until one successful encrypted open, then deleted. If the key cannot be recovered the database is never deleted or regenerated: the app runs on a non-persistent in-memory database and logs the condition. The database is excluded from cloud backup and device transfer.
- **Bounded Agentic Execution**: `AiOrchestrator` caps tool-calling loops at 2 hops for on-device GGUF and 4 hops for cloud (max 4 tool calls per hop), and restricts tools strictly to the 8 allowlisted functions in `LexiconToolRegistry`.
