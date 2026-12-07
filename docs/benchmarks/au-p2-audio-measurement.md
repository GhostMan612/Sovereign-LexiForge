# AU-P2 audio measurement record (au-m11, au-m12; gates AU-P9)

One row per leg per device. Procedure: `docs/05_DEVICE_QA_AND_RUNBOOK.md`,
"AU-P2 — Audio latency + RSS + tick-jitter measurement pack". Devices:
Moto G (`ZT4222BMWN`) + BLU B160V (record Glenn's actual serial at run
time — never a handbook placeholder). Do not quote the handbook's
"15–50 ms scheduler jitter" (Pack 8 §8.1) as an app figure — it is
unsourced; the measured bound from leg 3 is the only jitter figure the
repo may cite.

## Leg 1 — STT round-trip (5 turns per device, operator-observed)

| Device | Turn | Phrase | Start → final text (ms) | Notes |
| --- | --- | --- | --- | --- |
| Moto G | 1 | | | |
| Moto G | 2 | | | |
| Moto G | 3 | | | |
| Moto G | 4 | | | |
| Moto G | 5 | | | |
| BLU | 1 | | | |
| BLU | 2 | | | |
| BLU | 3 | | | |
| BLU | 4 | | | |
| BLU | 5 | | | |

## Leg 2 — TTS first-audio latency (5 turns per device, operator-observed)

| Device | Turn | `speakNormal()` → `onStart` (ms) | Notes |
| --- | --- | --- | --- |
| Moto G | 1 | | |
| Moto G | 2 | | |
| Moto G | 3 | | |
| Moto G | 4 | | |
| Moto G | 5 | | |
| BLU | 1 | | |
| BLU | 2 | | |
| BLU | 3 | | |
| BLU | 4 | | |
| BLU | 5 | | |

## Leg 3 — Metronome tick jitter (60 s run at 92 BPM, period 652 ms)

| Device | Ticks captured | p50 inter-tick error (ms) | p95 (ms) | Max (ms) | Notes |
| --- | --- | --- | --- | --- | --- |
| Moto G | | | | | |
| BLU | | | | | |

**Measured jitter bound (AU-M4):** _unmeasured — fill in from this leg; if
p95 is inside the musical tolerance Glenn accepts, record the bound and
close AU-M4 as "accepted, measured". Do not build Oboe (AU-P9 Phase 1) for
its own sake._

## Leg 4 — RSS before/after a 5-turn voice session

| Device | RSS before | RSS after | Delta | Native heap before → after |
| --- | --- | --- | --- | --- |
| Moto G | | | | |
| BLU | | | | |
