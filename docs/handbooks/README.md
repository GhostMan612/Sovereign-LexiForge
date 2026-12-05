# Android Audio / Oboe / Whisper Complete 10-Pack Masterbook (Dec 2026)

Reference set handed over by Glenn, 4 Dec 2026. Keep in repo so any agent working the app can read the same source.

- `android_audio_oboe_whisper_complete_masterbook_12_1mxg.pdf` — Android Audio / Oboe / Whisper Complete 10-Pack Masterbook, all 10 packs, 21 pp (Android Audio Stack & APIs; Oboe C++ Shell & Prefab; Disconnects/Buffers/XRuns; Lock-Free JNI Audio Bridges; Mic/AudioFocus/Foreground; Voice DSP/Resampling/VAD; On-Device whisper.cpp; Playback/Media3/Metronomes; Audio Testing/Latency/CI; Master Index & Visual Gallery)

Fit here: Pack 5 (orb's missing mic FGS — Android 14+ FGS microphone), Pack 6 (orb pre-processing: HPF + VAD front-end), Pack 8 (flow-engine metronome — verify sample-counted vs delay-based), Pack 9 (audio tests), Pack 1 (audio stack), Pack 3 light (BT rate-change rule). The book's examples name MemoirForge, not LexiForge — guidance transfers, package names don't.

Corrections, verified in code: LexiForge has NO AudioRecord, NO mic FGS — the voice path is platform STT only (SpeechRecognizer + TextToSpeech, AndroidVoiceEngines.kt, error-integer map incl. STT error 11 recovery). The manifest declares only RECORD_AUDIO + INTERNET — no FOREGROUND_SERVICE, no service. Native side is llama.cpp/GGUF only. Packs 5–6 are NEW WORK for the orb, not descriptions of it. Oboe pin 1.9.3 is stale — current is 1.11.2 (Nov 23, 2026).

Decisions for Glenn: D3 LexiForge mic FGS; D4 flow-engine metronome timing verification.

Working notes (tuned to this repo): `~/workspace/research_notes/android-audio-oboe-whisper-master-handbook-notes.md` (1,377 lines) on Phoenix's side.
