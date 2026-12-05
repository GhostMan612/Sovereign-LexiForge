# MCP Servers, Local Tool Bridges & Multi-Agent Orchestration Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 5 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `mcp_tool_bridges_multiagent_complete_masterbook_3_5mtm.pdf` — MCP Servers, Local Tool Bridges & Multi-Agent Orchestration — Complete 10-Pack Masterbook, all 10 packs, 12 pp. Packs: 1 MCP Transports (2026); 2 Tools, Resources & Schemas; 3 Localhost Security; 4 Studio REST/MCP Bridges; 5 Multi-Agent Orchestration; 6 Context & Compaction; 7 Timeouts & Process Groups; 8 Injection & Sandboxing; 9 Inspector & Contract CI; 10 Gallery, Decoder & Index (4 blueprints, 22-row decoder, 4 agent prompts, Ten Golden Rules).

Fit here: Pack 6 — Ollama bridge + GGUF model calls behind an MCP tool — a proposal, not current code (zero `mcp` hits in the repo). Pack 2: lexicon/voice tool schemas. Pack 9: protocol + stdout-purity tests. MC-1 draft PR #36 (head `mcp/mc1-schema-hardening`) is OPEN, draft, checks etl-tests + android-unit-tests COMPLETED — merge is Glenn's call. Note: this is the SECOND MCP book in the program (set #21 was MCP Servers & Agent Orchestration); the 22-row decoder here is NOT a strict superset of set #21's 15-row decoder (dropped: Node/esbuild fast-boot, JSON Schema enum, tool consolidation 8–15, FTS5 + sqlite-vec RRF, stdout-purity CI test) — keep both decoders.

Corrections: 12.6 — the book's retry budget (3–5) contradicts Glenn's rule (2); Glenn's rule wins. 12.8 — the book is silent on SDK v2 (uses the v1-era `from mcp.server.fastmcp import FastMCP` spelling); set #21's §11.2 correction still stands. 12.13 — Golden Rule "0." is a typesetting bug for Rule 10. 12.5 — Pack 3's middleware has an IPv6 bug as printed (bracketed `[::1]` host splits wrong) — do not paste verbatim. 12.11 — the TS MCP server still has no spec in either book (this book is Python-only).

Decisions for Glenn: D9 stage.js timeout — add `AbortSignal.timeout()` to the `/map/generate` POST (hub-side, carried from the HTML book's C4); D10 retry budget — confirm Glenn's 2 stands over this book's 3–5 (recommend yes); D6 SDK v2 pin (TCS pins `mcp>=1.2.0,<2` — lift or stay on v1); D7 killpg adoption (`start_new_session` + `os.killpg()`); D8 council pilot operating rules (Pack 5 worktree rule + Pack 6 disk handoffs as written pilot rules).

Working notes (tuned to this repo): `~/workspace/research_notes/mcp-tool-bridges-multiagent-master-handbook-notes.md` on Phoenix's side.
