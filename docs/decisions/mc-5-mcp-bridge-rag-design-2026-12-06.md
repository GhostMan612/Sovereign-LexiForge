# MC-5 — MCP / Bridge + RAG-Tool Design

**Plan:** MC-5 (audit #7, MCP Servers & Agent Orchestration, `mcp-audit-2026-12-04.md`).
**Status: DESIGN-ONLY — no code.** Approve-or-reject of the bridge itself is Glenn's call
(audit #7). This document designs the shape so the decision can be made; it commits
to building nothing. If Glenn rejects the bridge, the in-app tool layer stays as-is
and this doc is the record of the rejected option.

**Closes (design):** MC-M7 (bridge half), MC-M8. **Assumes:** MC-1 (schema hardening,
landed #36) and MC-2 (uniform ok/fail envelope, landed #87) — the bridge and the
evals both assume the hardened ToolSpecs. **Sequencing:** MC-5 after MC-1/MC-2;
MC-6 (contract tests + golden evals) pins the ToolSpecs this design assumes.

## 1. What exists today (verified on main)

- **No MCP surface exists in this repo.** No JSON-RPC, no stdio server, no MCP SDK,
  no `mcp.json`. What exists is the in-app tool layer: the 11 `ToolSpec`s in
  `LexiconToolRegistry.kt`, the `FastPathRouter`, and the `AiOrchestrator`
  (OpenAI function-calling format on cloud; 1-line signatures on GGUF).
- **RAG is FTS5-only.** `reverse_search` runs FTS5 over definitions; sqlite-vec is
  not in the repo. `reverse_search` takes no limit/cursor parameter, and result
  caps differ by path: registry 15, fast path 5 spoken / 12 chips.
- `pie_roots` is validation-counts only, never queried by any tool.
- On-device generation is interruptible in code (MC-7, #58: keyed JNI cancel flag)
  but the native `.so` is not compile-verified by CI — device/assemble leg owed
  (laptop spec §2.1). Any bridge that fronts the GGUF engine inherits that caveat.
- Precedent elsewhere in Glenn's apps: hand-rolled stdlib MCP servers (vault +
  overlay) on protocol `2024-11-05`, pre-Streamable-HTTP. The book's FastMCP
  templates do **not** apply verbatim to those servers — migration target, not
  current code (audit #7, Handbook corrections).

## 2. The bridge question (decision 1: approve or reject)

### Option A — No bridge (keep in-app tools only)

The 11 tools stay reachable only from inside the app (fast path + ReAct loop).
No new surface, no new attack surface, no protocol to maintain. The orb keeps
answering from the local lexicon; nothing outside the app can call a tool.
Cost: any future multi-agent use (another app, a desktop agent, the vault)
re-implements or shells out to the same logic instead of calling it.

### Option B — Ollama-compatible HTTP bridge (recommended shape *if* a bridge is wanted)

A small local HTTP endpoint, Ollama-compatible (`/api/chat` shape), fronting the
same `LexiconToolRegistry` + `AiOrchestrator` the app already runs:

- Transport: HTTP on localhost only (never 0.0.0.0), no auth token in v1 — the
  localhost binding is the trust boundary; a token is a v2 decision if the
  bridge ever leaves the device.
- The bridge serves the 11 hardened ToolSpecs verbatim (MC-1/MC-2 shapes); it
  does not invent a second tool surface. The GGUF path serves the same 1-line
  signatures the on-device provider already uses.
- Generation stays behind the existing `generationMutex` + JNI cancel flag
  (MC-7); a bridge call is one more caller of `AiOrchestrator`, not a second
  engine. The 30 s generation deadline and 192-token cap apply unchanged.
- Out of scope for v1: a stdio MCP server, Streamable HTTP, and the Pack 9
  in-memory protocol tests / Inspector / stdout-purity gate — those have no
  subject in this repo (no server exists) and stay out until a server does.

**Recommendation on the shape (not on the build):** if Glenn ever wants a
bridge, Option B — Ollama-compatible HTTP on localhost, same 11 tools, same
orchestrator. It reuses the tested paths instead of adding a protocol server
the app would have to maintain alongside them.

**Non-commitment:** recommending the shape is not recommending the build.
The build/no-build call is Glenn's, and no code lands before it.

## 3. The RAG-tool question (decision 2: vector vs FTS5 — KG D1)

The Pack 8 shape is FTS5 + sqlite-vec with RRF fusion. The repo has only the
FTS5 half.

### Option A — FTS5-only, hardened (recommended for now)

Keep `reverse_search` on FTS5; fix the shape gaps without a vector store:

- Add `limit` (and a `cursor` for paging) parameters to `reverse_search`;
  unify the caps across paths (one documented default, one max).
- Document that `pie_roots` stays validation-counts only.
- Cost: no semantic (embedding) recall; definition-keyword search only.

### Option B — Add sqlite-vec + RRF fusion

Add sqlite-vec, embed definitions (embedding model + storage + update path
on lexicon swap), fuse FTS5 + vector with RRF. This is a second, larger
decision inside MC-5 (KG D1): it needs a model choice, a storage budget on
the 138–323 MB lexicon, and a re-embedding story every time the lexicon
tier swaps. **Do not build Option B on the back of MC-5** — it needs its
own plan, its own sizing, and Glenn's call on the embedding model.

**Recommendation:** Option A now; Option B only if a real recall gap is
demonstrated on device (a reverse-search miss the FTS5 path cannot fix by
keyword choice). The vector-vs-FTS5 call (KG D1) stays open as a decision,
not settled here.

## 4. Paging contract (decision 3, applies to either RAG option)

Whichever RAG shape is chosen, the tool contract is:

- Every list-returning tool takes an explicit `limit` (documented default +
  documented max) and returns a `truncated` note when more rows exist — the
  MC-2 envelope already carries the truncation marker; the paging contract
  makes the limit a parameter instead of a hardcoded constant.
- A `cursor` parameter is added only when a caller needs page 2 — the fast
  path and the orb speak the top N, so cursor support waits for a real
  paging caller. Do not add cursor plumbing with no caller.
- Caps are documented in one place (the ToolSpec description + the MC-6
  contract test), not per call site.

## 5. Open decisions (Glenn's calls)

| # | Decision | Options | Recommendation |
|---|----------|---------|----------------|
| D1 | Build a bridge at all? | (a) No bridge — in-app tools only. (b) Ollama-compatible HTTP bridge on localhost. | Shape (b) *if* built; build/no-build is Glenn's, no default. |
| D2 | Vector search (KG D1)? | (a) FTS5-only, hardened. (b) sqlite-vec + RRF. | (a) now; (b) only on a demonstrated recall gap. |
| D3 | RRF fusion? | Only meaningful under D2(b). | Defer with D2(b). |
| D4 | Paging defaults (limit default/max, cursor)? | Set when the RAG shape lands. | Limit as a parameter; cursor only with a real caller. |

## 6. What this design does not do

- No code, no new dependencies, no manifest change, no CI change.
- Does not settle the native-verification caveat (MC-7 device leg, laptop spec).
- Does not change the 11 ToolSpecs, the fast path, or the orchestrator.
- Does not propose a stdio MCP server or a FastMCP migration for this app.

## 7. Verification

- Docs-only: hosted CI green (ETL + unit-test jobs unaffected).
- The design is checkable against audit #7 §MC-M7/MC-M8 and the code facts in §1
  (11 ToolSpecs; FTS5-only; caps 15 vs 5/12; `pie_roots` counts-only).
- If Glenn approves D1(b), the build plan is a new MC-5-build plan (bridge
  server + tests), not a continuation of this doc.
