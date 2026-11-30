> **Legacy planning document** — superseded by [04_ASSET_AND_AUDIO_PIPELINE.md](04_ASSET_AND_AUDIO_PIPELINE.md). Its BGM loop proposal was removed; only UI SFX ship today.

# 05 — In-House Asset Vault & Toxic Creationz Studio Manifests

Machine-readable manifests live in `manifests/asset_vault_manifest.json` and `manifests/tcs_audio_manifest.json`.

## Godot 4 Asset Vault Visual Drop-Ins (`android/app/src/main/res/drawable/`)
- **Adaptive Launcher Icon**: `ic_launcher_foreground.xml` (forged gold quill-and-root compass emblem) + `ic_launcher_background.xml` (radial obsidian ink gradient).
- **Splash Emblem**: `emblem_lexiforge_crest.xml` (animated vector draw-in for cold start).
- **Language-Era Node Crests** (24dp vector badges rendered inside Etymology Map nodes):
  - `crest_pie.xml` (Proto-Indo-European starburst)
  - `crest_greek.xml` (Ionic scroll)
  - `crest_latin.xml` (Roman laurel/column)
  - `crest_old_french.xml` (fleur glyph)
  - `crest_old_english.xml` (runic/insular knot)
  - `crest_old_norse.xml` (runic bind)
- **Canvas Texture Overlay**: `bg_parchment_grain.png` (tileable subtle 5% opacity noise texture for obsidian depth).

## Toxic Creationz Studio MCP Audio Drop-Ins (`android/app/src/main/res/raw/`)
All SFX must be mono 44.1kHz OGG Vorbis (normalized -3 dBFS, tight zero-latency start trim) for Android `SoundPool`; BGM loops are stereo OGG Vorbis (normalized -16 LUFS, seamless loop points):
- `sfx_word_open.ogg` (~120ms) — crisp ink/parchment snap on Dossier open.
- `sfx_node_bloom.ogg` (~350ms) — warm crystalline harmonic chime (played with `SoundPool` rate `0.9f..1.35f` scaled by tree depth).
- `sfx_pin_snap.ogg` (~90ms) — tactile magnetic click on Mind Map pin/edge snap.
- `sfx_syllable_tick.ogg` (~60ms) — muted warm woodblock pulse synced to stressed syllables in Sound-It-Out mode.
- `sfx_voice_wake.ogg` (~220ms) — rising resonant sub-bass + chime when Voice Orb activates.
- `sfx_voice_done.ogg` (~180ms) — gentle resolving harmonic settle when AI finishes.
- `bgm_title_ambient.ogg` (60s seamless loop) — dark warm Rhodes/cello/vinyl ambient bed for title/menu.
- `bgm_studio_lofi.ogg` (90s seamless loop) — subtle atmospheric writing pulse for Mind Map Studio (auto-ducks on Voice/TTS).
