# Lexicon `cache_size` A/B runbook (PF-2 / PF-m10)

> **No size is picked here.** The default SQLite page cache (~2 MB) serves a
> 700+ MB full / ~140 MB slim lexicon, and whether the hot queries
> page-thrash on device is unverifiable from the repo. This runbook is the
> procedure that measures it; the measured winner — not a value from the
> book — is what gets set. Until the A/B runs, `cache_size` stays at the
> SQLite default everywhere.

## Setup

- Device: Moto G (2025), 4 GB RAM — the memory-constrained target, and the
  phone the GGUF heap also competes for.
- Build: release APK (minified, `<profileable>` on) with the shipped slim
  lexicon installed, not the starter seed.
- The lexicon opens read-only with no `PRAGMA cache_size` in the shipped
  path, so the A/B varies it with a **temporary local patch only**: in
  `BundledLexiconDatabase.openReadOnly`, after `open(...)`, execute
  `PRAGMA cache_size = <n>` on the connection (negative `n` = KiB, so
  `-2000` ≈ 2 MB, `-5000` ≈ 5 MB, `-10000` ≈ 10 MB, `-20000` ≈ 20 MB).
  Revert the patch before committing anything — the runbook records the
  winner; the patch itself never ships.
- Kill the app between legs so each leg starts cold (fresh page cache, no
  warm OS cache carried over). Do not compare a warm leg against a cold one.

## Legs

| Leg | `cache_size` | Meaning |
| --- | --- | --- |
| A (baseline) | default (no PRAGMA) | What ships today |
| B | `-5000` | ~5 MB |
| C | `-10000` | ~10 MB |
| D | `-20000` | ~20 MB |

## What to measure per leg

1. **Hot-query latency, on-device.** Drive the same 20 queries per leg
   (10 `findRhymes` taps on varied lemmas, 10 reverse searches) and take
   the slow-query log lines PF-2 added (`LexiconRepository` warns on any hot
   query over 100 ms) plus the `LexiForge.lexicon.*` Perfetto slices from
   PF-1. Record median and max per query, not a single run.
2. **RSS.** `adb shell dumpsys meminfo com.sovereign.lexiforge` after the
   query set, idle and after backgrounding: PSS/RSS and the native heap.
   The cache lives in native memory; a 20 MB cache that makes rhymes
   5 ms faster but pushes the GGUF engine into trim is a loss, not a win.
3. **Cold-start cost.** Time to first dossier for the same word, per leg —
   the cache is cold at startup, so a bigger cache must not be charged for
   a warm-query win it did not produce.

## Results (fill in on device)

| Leg | `cache_size` | findRhymes median / max (ms) | reverseSearch median / max (ms) | PSS after queries (MB) | Cold dossier (ms) |
| --- | --- | --- | --- | --- | --- |
| A | default | | | | |
| B | `-5000` | | | | |
| C | `-10000` | | | | |
| D | `-20000` | | | | |

## Decision rule

Adopt the smallest leg whose median hot-query latency is within 10% of the
best leg's median **and** whose PSS increase over baseline is under 25 MB.
If no leg beats baseline by more than 10% on medians, keep the default and
record that — "no change" is a measured outcome, not a missing one. The
winning value lands as a constant in `LexiconRepository` with this runbook
linked from the comment, and the numbers above are filled in with the run
that chose it.
