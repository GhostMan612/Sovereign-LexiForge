# On-device Mind, Body & Soul

## Private creative state

The app owns three plain UTF-8 Markdown files under its private
`files/persona/` directory:

- **`soul.md`** — a concise seeded wordsmith/etymologist persona, editable by the writer.
- **`intent.md`** — an optional current theme, mood, or creative goal.
- **`memory.md`** — up to 30 creative preference bullets, oldest first. New explicit
  preferences append at the end; case-insensitive duplicates are not added.

Saving Memory in the editor normalizes nonblank lines to `- ...`, deduplicates
case-insensitively while retaining the newest occurrence, and keeps the last 30.
Markdown headings are ignored as memory entries. Prompt limits never truncate
the files on disk. Each file is limited to 64 KiB, with a visible save error
instead of silently dropping oversized content.

Writes are serialized through the app-owned store, written to a same-directory
`.tmp`, flushed and synced, then atomically renamed over the target. A failed
save leaves both the previous file and the published UI snapshot unchanged.
Startup seeds only missing files; it never replaces an existing Soul or Intent.
Interrupted temporary writes are not treated as committed content.

No Room schema or migrations are involved. No credentials belong in these files.

## Prompt placement and budgeting

| State | Placement | Limit |
| --- | --- | --- |
| Soul | Static GGUF system prefix; optional cloud system message | 320 characters |
| Live active word, BPM, Flow pattern | Dynamic creative context | Shared 480-character slice |
| Intent | Dynamic creative context | Up to 120 characters within that slice |
| Relevant Memory | Dynamic creative context | Top four, sharing remaining slice space |

Retrieval scores distinct keyword overlap against the utterance and active word.
Ties favor newer memories; with no matches, the four newest entries win.
Telemetry comes from the current Dossier word, shared metronome BPM, and saved
Flow pattern, not text cached inside `intent.md`.

The orchestrator includes creative context on every ReAct hop under the same
`ToolContextBudget` as grounded tool results. JSON values are shortened and old
steps removed as needed; serialized JSON is never sliced into malformed text.
The optional cloud provider receives the same saved Soul and creative context
**only when the writer explicitly selects Cloud AI**, using the existing TLS-only
Settings flow. Nothing in this feature enables networking automatically.

Character limits alone cannot prevent token overflow. Before native generation,
the GGUF provider uses the **actual loaded model's tokenizer**, including the same
BOS and ChatML policy as generation. It fits the complete prefix and suffix below
`nCtx - maxTokens - 16`. Output remains reserved at 192 tokens, including on LITE
`nCtx = 1024`. Oversized tool/context JSON is reduced first, then unusually long
requests. Soul fitting depends only on Soul, allowed tools, and context size,
never on dynamic turn content.

Token counting neither decodes nor clears KV state. The existing native prefix
cache remains keyed by the static prefix string: Intent, memories, telemetry,
and editor keystrokes cannot invalidate it. A changed saved Soul slice is
encoded on the next turn **without unloading or reloading the model**. A no-op
save does not write or publish a changed snapshot. Allowed-tool changes still
change the prefix as before.

The suffix places context before the current request. When the leading suffix
tokens are exactly equal to the prior prompt, native generation retains those
KV cells too, trims the old request/generated tail, and decodes only the changed
tail. It always decodes at least the last token to refresh next-token logits.
Changed Intent, memories, word, BPM, or Flow state naturally diverge at the
changed token; their old differing cells are not reused. This extra reuse avoids
paying the full dynamic-context prefill cost on every creative follow-up.
Warm prefill timings depend on how much context actually changed and on model
size; generation latency is separate.

## Learning and editing

- `Remember I love Bone Thugs triplet flows`
- `Remember that I hate cliché moon rhymes`

These commands run before dictionary/rhyme/root detection, write directly to the
store, and briefly confirm the result without invoking an LLM. Fast-Path mode
therefore supports learning with no GGUF installed and no network. This
determinism concerns command routing/persistence; Android speech recognition
availability and offline language-pack behavior are unchanged.

ReAct models can also call `remember_preference(fact)` for explicitly stated
creative style preferences. The tool rejects blank facts and reports duplicate
or saved status.

**Settings → Mind & Soul** has Soul, Intent, and Memory tabs with live saved
content. Drafts are buffered independently per tab. Only **Save** writes them;
editing never calls `configureAi()` or closes a GGUF provider. **Reset Default**
asks for confirmation and resets only the selected file, leaving the other two
alone. Closing Settings discards unsaved drafts. Preferences learned while the
editor is open appear live unless that tab has an unsaved draft.

## Verification

See the [device verification notes](benchmarks/persona_device_verification.md)
for build/test counts, native token-budget/cache logs, screenshots, and any
device-specific limitations.
