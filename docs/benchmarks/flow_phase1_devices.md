# Flow Engine Phase 1 — verification, December 2–3, 2026

Branch: `feat/flow-metronome-and-syllable-grid`, based on `main` at `ded9baf`.
No workflows, security files, database schema, app version, native runtime, or
dependencies changed.

## Local build and tests

| Check | Result |
| --- | --- |
| `python -m pytest etl -q` | 33 passed |
| `gradlew :app:testDebugUnitTest :app:assembleDebug` (JDK 17) | Build successful |
| Android JUnit XML totals | 117 tests: 116 passed, 1 gated cloud test skipped; zero failures/errors |
| New coverage | 24 tests across grid, tap/metronome, flow TTS, and pattern preferences |
| `git diff --check` | Passed |

APK: `android/app/build/outputs/apk/debug/app-debug.apk`, **25,958,339 bytes**.
SHA-256:

```text
ac61d93ad64c5dba46293a7f1c92dc7effa7bad74dfb3005f4e917844d859392
```

Both phones were updated with `adb install -r`, without clearing app data. Each
installed `base.apk` independently hashed to the value above.

## Device checks

| Check | Moto G 2025 — `ZT4222BMWN` | BLU B160V — `7040016025040287` |
| --- | --- | --- |
| Updated APK installed / hash verified | Pass | Pass |
| Four equal-width `2 \| 1 \| 4 \| 2` pads | Pass | Pass |
| Boom-Bap / Triplet / Chopper / Double labels on one row, no wrapping | Pass | Pass |
| Nine-syllable test line: `2/2, 1/1, 4/4, 2/2` | Pass, dictionary counts | Pass, explicitly labeled estimates |
| Spit Flow acquires assistant transient audio focus | Pass | Pass |
| Focus released on completion / Home | Pass | Pass |
| Home during metronome + speech stops both | Pass | Pass |
| Existing `studio.db` user version after install | 1 | 1 |
| Stored map BPM / pattern | 92 / `2-1-4-2` | 92 / `2-1-4-2` |

On BLU, collapse/expand and pad target cycling were also exercised. Changing
92 → 97 BPM, force-stopping/relaunching, and reopening Studio retained **97 BPM**
and Chopper. Tempo was restored to 92 afterward. Returning from Home showed Play
and no active speech; neither playback engine restarted automatically.

Fresh screenshots from the installed final APK:

- [Moto G Studio](../screenshots/flow_chopper_moto.png)
- [BLU Studio](../screenshots/flow_chopper_blu.png)

## Home/audio-focus evidence

On both phones, `dumpsys audio` showed the application in the focus stack during
Spit Flow:

```text
pack: com.sovereign.lexiforge
gain: GAIN_TRANSIENT_MAY_DUCK
usage=USAGE_ASSISTANT content=CONTENT_TYPE_SPEECH
```

Immediately after `adb shell input keyevent KEYCODE_HOME`, the focus stack had
**no application entry**. Corresponding `LexiForgeFlow` debug messages:

```text
BLU, December 2:
23:54:46.844 metronome started bpm=92
23:54:47.000 speech audio focus granted=true
23:54:47.003 metronome started bpm=92
23:54:47.383 metronome stopped beat=-1
23:54:47.390 speech audio focus released beat=-1

Moto G, December 3:
00:00:42.131 metronome started bpm=92
00:00:42.317 speech audio focus granted=true
00:00:42.318 metronome started bpm=92
00:00:42.769 metronome stopped beat=-1
00:00:42.772 speech audio focus released beat=-1
```

An uninterrupted Moto Spit Flow later acquired focus at `00:02:40.173` and
released it at `00:02:44.868`, with an empty focus stack afterward. This also
demonstrates the documented TTS limitation: synthesis/utterance durations can
exceed a nominal four-beat bar. This is not a sample-accurate vocal sequencer.

## Data preservation

Before testing, Studio database snapshots were saved outside the repository.
Both scratchpads were empty; the test line was newly entered for verification.
Moto's existing **14 map nodes remained 14**. Its current full lexicon
(`777,101,312` bytes) and installed Qwen 1.5B model (`1,117,320,736` bytes) retained
their sizes and modification times. BLU's existing seed lexicon remained
`200,704` bytes. No lexicon/model downloads, replacements, or data clears were
performed. Temporary BLU portrait locking and per-tag debug logging overrides
were restored after verification.
