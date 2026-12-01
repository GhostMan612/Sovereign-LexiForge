# Security & Privacy Policy — Sovereign LexiForge

Sovereign LexiForge is designed from the ground up as a **local-first, zero-telemetry** application.

## Privacy Guarantees

- **Offline by Default**: Core dictionary lookups, phonetic rhyming, semantic ontology, etymology tracing, poem/song mind maps, voice fast-path commands, and on-device GGUF AI run 100% locally with zero network traffic.
- **Optional TLS-Only Hybrid Mode**: External AI endpoints (`OpenAiCompatibleLlmProvider`) are disabled by default and opt-in through Settings. Production/hybrid cloud calls require HTTPS/TLS; cleartext traffic is blocked globally in `res/xml/network_security_config.xml` — there are no loopback or LAN exceptions.
- **No Backup Leakage**: `AndroidManifest.xml` enforces `android:allowBackup="false"` so private creative drafts (`studio.db`), API keys, and local settings are not silently uploaded to third-party cloud backup services.
- **Minimal Permissions**: Only `RECORD_AUDIO` (requested at runtime when using the Voice Orb) and `INTERNET` (used only when the user explicitly triggers DB/model downloads or enables optional cloud hybrid mode).

## Database & Input Hardening

- **Read-Only Lexicon**: `lexicon.db` is opened strictly `OPEN_READONLY` with synchronized atomic temp-file copy on initialization.
- **Query Injection Prevention**: All `LexiconRepository` queries use parameterized SQLite bindings, explicit `LIKE` wildcard escaping, and FTS5 token quoting with exception guards so malformed user input cannot crash or inject SQL.
- **Atomic File Swaps**: Both `LexiconDownloadManager` and `ModelDownloadManager` stream downloads to `.tmp` files and perform atomic rename/move swaps only after completion, preventing corrupted partial databases or GGUF weights.
- **Bounded Agentic Execution**: `AiOrchestrator` caps tool-calling loops at 2 hops for on-device GGUF and 4 hops for cloud (max 4 tool calls per hop), and restricts tools strictly to the 8 allowlisted functions in `LexiconToolRegistry`.
