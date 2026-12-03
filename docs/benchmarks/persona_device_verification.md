# Mind, Body & Soul — Device Verification

## Build and devices

- Captured: 2026-12-03.
- Branch: `feat/mind-body-soul-persona`, based on `main` `d228096`.
- APK: debug `arm64-v8a`, installed with `adb install -r`; model files preserved.
- Moto G 2025 (`ZT4222BMWN`, 4 GB class device): LITE nCtx `1024`, `qwen2.5-0.5b-instruct-q4_k_m.gguf` and `qwen2.5-1.5b-instruct-q4_k_m.gguf` installed.
- BLU B160V (`7040016025040287`): seed lexicon and `dummy-test.gguf` only; no usable on-device generation model.

## Automated checks

- `python -m pytest etl -q`: **33 passed**.
- `:app:testDebugUnitTest`: **141 tests, 0 failures, 0 errors, 1 skipped** (the skip is the gated cloud-provider test).
- `:app:assembleDebug`: successful.
- Added coverage: `PersonaMemoryStoreTest`, remember-preference routing in `FastPathRouterTest`, the registry contract in `LexiconToolRegistryTest`, Soul-in-prefix and exact LITE budget cases in `LocalGgufLlmProviderTest`, creative-context hops in `AiOrchestratorTest`, and cloud body assembly in `OpenAiCompatibleLlmProviderTest`.

## Persona persistence

The transcript QA route sent:

> Remember I love dark Greek roots and 2-1-4-2 chopper flow

On both devices the offline Fast-Path route saved exactly one bullet in
`files/persona/memory.md`:

```text
- I love dark Greek roots and 2-1-4-2 chopper flow
```

**Settings → Mind & Soul → Memory** displayed that bullet on both devices.
Evidence: [Moto Memory tab](../screenshots/persona_memory_moto.png) and
[BLU Memory tab](../screenshots/persona_memory_blu.png).

BLU's Intent editor was also used to verify buffered saves: a typed draft did
not change `intent.md` on disk until **Save**; after Save the on-disk file
contained the draft, and **Reset Default** restored the empty default. No GGUF
provider was loaded on BLU.

## Moto on-device turns

All observed turns used the LITE model, `nCtx=1024`, `nThreads=4`, and the
default 192-token output reservation. The native tokenizer reported the exact
input size; no turn logged `context full`, and every logged turn completed.

### Cold and warm prefix

| Prompt | Input tokens | Prefix cache | Prefix tokens | Suffix tokens | Suffix reused | Decoded | Prefix ms | Suffix ms | Total prefill |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `Write one line: dark Greek chopper flow.` (cold, after install) | 281 | 0 | 205 | 76 | 0 | 281 | 6,244 | 2,285 | 8,532 ms |
| `Offer one short lyric line.` (warm) | 277 | 1 | 205 | 72 | 61 | 11 | 0 | 1,270 | 1,274 ms |
| `More` (warm) | 272 | 1 | 205 | 67 | 61 | 6 | 0 | 370 | 371 ms |

The static prefix was reused with **0 ms** prefix work on both warm turns. The
short follow-up prefill was **371 ms**. A longer request that changed more of
the suffix still spent 1.27 s because the changed tail had to be decoded; only
the unchanged leading 61 suffix tokens were retained. These are single
observations, not averaged thermal benchmarks.

The earlier 1.5B model also completed turns within the same budget, but its
cold prefix and suffix work was much slower (39.0 s cold prefill; 8.8 s warm
suffix prefill). LITE is the meaningful configuration for this device class.

### Soul save does not unload the model

On Moto, Soul was replaced through **Settings → Mind & Soul → Soul → Save**
with a shorter test persona. The saved file changed on disk. After a clean app
restart (used to clear an unrelated stuck Fast-Path lookup), the first turn
reported `prefix_tokens=169` instead of the default 205, proving the new Soul
entered the static prefix.

Soul was then reset with **Reset Default** while process **19563** stayed alive.
The next turn, in the same process, logged:

```text
D LexiForgeAI: prompt_budget input_tokens=277 reserved_output=192 n_ctx=1024 shortened=false
I LexiForgeLlama: prefill cache_hit=0 prefix_tokens=205 suffix_tokens=72 suffix_reused_tokens=0 decoded_tokens=277 prefix_ms=7140 suffix_ms=2350 total_ms=9516
I LexiForgeLlama: generated 13 tokens in 1051 ms (12.4 tok/s)
```

There was **no `loaded model` line** and no PID change between the reset and the
turn. The cache correctly missed and re-encoded the restored static prefix,
while the model stayed loaded. A following `More` turn reused it again:
`cache_hit=1 prefix_tokens=205 suffix_reused_tokens=61 prefix_ms=0 total_ms=325`.

The earlier warm runs above show the converse: while Soul stayed unchanged,
turns reused the prefix even as the live request/context suffix changed. Unit
tests also assert that Intent and Memory changes only alter the dynamic context.

### Oversized input stays under the context limit

A request containing 120 repeated sentences (well beyond the LITE request cap)
was submitted to the same running process. The native tokenizer reported
`shortened=true`; the prompt budget stayed below `nCtx - 192`, and no
`context full` line appeared. The turn completed normally.

| Result | Value |
| :--- | ---: |
| Input tokens accepted | 464 (`shortened=true`) |
| Output reservation | 192 |
| `nCtx` | 1024 |
| `context full` warnings | 0 |

The log recorded `prefill cache_hit=1 prefix_tokens=205 suffix_tokens=259
suffix_reused_tokens=61 decoded_tokens=198 total_ms=6012`, followed by a
completed generation. The reply itself was a refusal, not a creative answer,
but the budget path and native guard behaved correctly.

## Limitations

- Microphone capture was not tested; command routing and persistence were
  verified through the shared transcript route. Android speech-recognition
  availability and offline language packs are separate from this feature.
- BLU has no usable GGUF model, so a live BLU generation turn was not possible.
  Its persona files, Settings editor, and offline remember route were verified.
- Prefill timings vary with model, suffix changes, and device thermals. The
  KV-prefix benefit is the measured zero-prefix-work result, not a promise that
  every warm turn finishes in a fixed time.
