# Moto G: Compact Prompt & System-Prefix KV Benchmark

## Configuration

- Captured: 2026-12-01 02:51:59 UTC (2026-11-30 on the device).
- Device: Moto G 2025, USB ADB serial `ZT4222BMWN`.
- Engine: CPU-only llama.cpp, `qwen2.5-0.5b-instruct-q4_k_m.gguf` (491,400,032 bytes).
- `nCtx=1024`, `nThreads=4`, `maxTokens=128`, optimized native Debug build (`-O3`).
  > **Note (audit #15 H-LA-13 / LA-P1):** `nThreads=4` was the wrong thread
  > count for this phone — the Dimensity 6300 has exactly 2 performance
  > cores (2× A76 + 6× A55), so the figures below were measured with
  > 2× P-core oversubscription (LA-M1). They may not reproduce at `-t 2`;
  > the re-run at the corrected count is LA-P8 / LA-D10 (Glenn-side).
- APK SHA-256: `7a5874ac9f03a6d18762e50b7530363f760500f97380b4549ffdf92ba944ae33`.
- Both turns used PID **17820**; no engine switch or force-stop between turns.

## Measured Results

| Metric | Turn 1: cold prefix | Turn 2: cached prefix |
| :--- | ---: | ---: |
| Prefix cache hit | 0 | 1 |
| Prefix tokens retained | 122 | 122 |
| Suffix tokens | 24 | 23 |
| Tokens decoded during prefill | 146 | 23 |
| Prefix decode | 3,791 ms | 0 ms |
| Suffix decode | 802 ms | 945 ms |
| **Total prefill** | **4,595 ms** | **945 ms** |
| Generated tokens | 36 | 39 |
| Generation time | 2,891 ms | 3,119 ms |
| **Generation throughput** | **12.5 tok/s** | **12.5 tok/s** |

Model loading was logged separately at **1,669 ms**. Cold prefill includes prefix encoding; warm prefill includes only suffix encoding plus cache maintenance. Completed decode work is synchronized before timing.

Warm total prefill was **79.4% lower (4.86x faster)** in this pair. This is a single on-device observation with slightly different suffix lengths, not an averaged or controlled thermal benchmark. "Cold" describes prefix KV, not an empty OS file cache. The previous verbose-schema version recorded 495 prefill tokens / 14,221 ms for the first prompt; that is a historical comparison, not a same-run control.

## Prompts & UI Replies

**Turn 1:** `Write a single vivid sentence about petrichor and rain.`

> Petrichor, the rich, earthy scent of rain, fills the air with a sense of tranquility and renewal, making the world seem more alive and full of life.

**Turn 2:** `Write a single vivid sentence about moonlight and snow.`

> Moonlight, with its soft, silver glow, casts a gentle, white blanket of snow upon the landscape, creating a serene and peaceful scene that both captivates and soothes the senses.

Both full transcripts and replies were verified from fresh UI hierarchies. The process remained alive after Turn 2, and its error logs contained no detected `FATAL`, `SIGABRT`, `GGML_ASSERT` or `UnsatisfiedLinkError`.

[Warm-turn screenshot](../screenshots/gguf_prefix_warm_moto.png)

## Native Log

```text
11-30 20:51:38.677 17820 17884 I LexiForgeLlama: loaded model in 1669 ms (n_ctx=1024, n_threads=4)
11-30 20:51:43.273 17820 17884 I LexiForgeLlama: prefill cache_hit=0 prefix_tokens=122 suffix_tokens=24 decoded_tokens=146 prefix_ms=3791 suffix_ms=802 total_ms=4595
11-30 20:51:46.164 17820 17884 I LexiForgeLlama: generated 36 tokens in 2891 ms (12.5 tok/s)
11-30 20:51:51.681 17820 17886 I LexiForgeLlama: prefill cache_hit=1 prefix_tokens=122 suffix_tokens=23 decoded_tokens=23 prefix_ms=0 suffix_ms=945 total_ms=945
11-30 20:51:54.801 17820 17886 I LexiForgeLlama: generated 39 tokens in 3119 ms (12.5 tok/s)
```

See the [QA runbook](../05_DEVICE_QA_AND_RUNBOOK.md#gguf-coldwarm-system-prefix-benchmark-debug-apk) for reproduction commands.
