# Flow Engine — Phase 1

## Behavior

- Studio's collapsible **Pocket & Flow** card sits above the scratchpad. The screen
  scrolls on small phones; the four pads always share the available width.
- **Play / Stop**, **−5 / +5** and **Tap** control a 60–180 BPM metronome (default 92).
  Tap tempo averages the intervals between the last four taps. A pause over two
  seconds starts a fresh tap sequence.
- BPM updates only the existing `mind_maps.bpm` column. Pattern targets use the
  `flow_pattern` preference in `AiSettings`; `studio.db` remains version **1**.
- Presets: Boom-Bap `2-2-2-2`, Triplet `3-3-3-3`, Chopper `2-1-4-2`, Double
  `1-1-4-4`. Tapping a pad cycles `0 → 1 → 2 → 3 → 4 → 6 → 0`.
- Pads analyze the **last nonblank scratchpad line**. Dictionary counts are used
  first, with the existing explicitly labeled unknown-word estimates. Whole words
  stay intact; excess syllables are marked `OVER`, never dropped. Trailing text
  stays on beat four, even when its target is zero, and is marked `OVER`.
- Active pads use LivingGold, locked pads OntologyEmerald, and overflow
  DoubletCoral. Rest/underfilled pads use muted ink.
- **Read Cadence** reads the scratchpad as before. **Spit Flow** performs the
  analyzed four-beat line with individual speech rates and timed rests.

## Timing and audio

Metronome deadlines are `elapsedRealtime()` anchor + pulse × beat period. Callback
and scheduling overhead cannot accumulate into chained-delay drift; a stalled
device skips missed pulses rather than playing a burst of stale ticks. Tempo
changes restart on beat one.

The existing syllable SFX supplies the tick, using rate/volume `1.35 / 0.65` on
beat one and `1.0 / 0.45` otherwise. The persisted SFX switch still applies. The
card explains when ticks are muted. A tick still loading is skipped, not played
late. There is no background music.

Spit Flow holds transient speech audio focus for the bar, applies each chunk's
rate immediately before synthesis, and waits for its completion before changing
rate. An already-running metronome reanchors on beat one at flow start. Android
TTS is **not sample-accurate**: initialization/synthesis latency and long chunks
can overrun a deadline. Whole words are preserved instead of truncated. The next
deadline still refers to the original bar anchor; this is a pacing aid, not a
guarantee of exact spoken syllable timing.

Stop, audio-focus loss, replacement speech, and Activity pause cancel scheduled
speech. Session IDs reject callbacks from superseded playback. Activity pause
also stops STT, cancels the AI voice turn, and stops the metronome; returning to
the app does not resume either automatically.

## Verification

Unit coverage includes grid slicing/statuses, presets/target cycling, notation,
rate calibration/monotonicity/clamps, preference round-trips, tap averaging/clamps,
absolute deadlines/stall skipping, per-chunk TTS rates/rests, focus denial/release,
speech errors, and cancellation before initialization or during playback.

Device checklist:

1. Install using `adb -s SERIAL install -r ...`; never clear app data.
2. Open Studio, select Chopper, and verify `2 | 1 | 4 | 2`, all four labels on one
   line each, and equal-width pads. Check collapse/expand and target cycling.
3. Enter a test line, check actual/target counts, and press Spit Flow. Confirm a
   transient assistant focus entry in `dumpsys audio`, followed by release.
4. Start the metronome and Spit Flow, press `KEYCODE_HOME`, then confirm stop logs,
   no application focus entry, and no automatic restart on return.
5. Restart the process and verify saved BPM/pattern and Room schema version 1.

Debug verification messages use the `LexiForgeFlow` logcat tag. They contain no
lyrics, credentials, or cloud data.

Completed local/device results and screenshots: [Phase 1 verification](benchmarks/flow_phase1_devices.md).
