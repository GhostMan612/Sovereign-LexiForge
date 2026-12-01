# 04 — Asset Vault & Toxic Creationz Studio Pipeline

All visual and audio assets are driven by two machine-readable manifests so in-house generators and procedural fallbacks share identical filenames and drop-in paths.

## 1. Visual Assets (`manifests/asset_vault_manifest.json`)

- **Target Directory:** `android/app/src/main/res/drawable/` (+ `mipmap-anydpi-v26/ic_launcher.xml`)
- **Procedural Fallback Generator:** `etl/generate_visual_assets.py`
- **Drop-In Assets (Verified in APK):**
  - `ic_launcher_foreground.xml` & `ic_launcher_background.xml` (adaptive launcher icon)
  - `emblem_lexiforge_crest.xml` (splash/title crest)
  - 6 language-era crests mapped in `EraCrests.kt`: `crest_pie.xml`, `crest_greek.xml`, `crest_latin.xml`, `crest_old_french.xml`, `crest_old_english.xml`, `crest_old_norse.xml`
  - `bg_parchment_grain.png` (tileable subtle canvas texture)

To swap in **Godot 4 Asset Vault** master exports, overwrite those exact filenames and rebuild `:app:assembleDebug`—zero Kotlin changes required.

## 2. Audio Assets (`manifests/tcs_audio_manifest.json`)

- **Target Directory:** `android/app/src/main/res/raw/`
- **Procedural Fallback Generator:** `etl/generate_audio_assets.py` (stable SHA-256-derived noise seed and `ffmpeg` Vorbis OGG encoder)
- **UI Micro-SFX Spec (Mono 44.1 kHz OGG Vorbis, -3 dBFS peak, zero-latency trim for `SoundPool`):**
  - `sfx_word_open.ogg` (120 ms) — crisp parchment/ink snap on Dossier open
  - `sfx_node_bloom.ogg` (350 ms) — crystalline chime (pitch-shifted by graph depth)
  - `sfx_pin_snap.ogg` (90 ms) — tactile magnetic click on Mind Map pin
  - `sfx_syllable_tick.ogg` (60 ms) — soft muted woodblock pulse synced to Sound-It-Out syllables
  - `sfx_voice_wake.ogg` (220 ms) & `sfx_voice_done.ogg` (180 ms) — subtle Voice Orb activation/settle

To swap in **Toxic Creationz Studio** mastered clicks and chimes, replace the `.ogg` files in `res/raw/` with matching filenames.

Only these six SFX ship; no background music assets, manifest entries or synthesis paths remain. SoundPool defers first play until its load-complete callback. Voice wake is triggered on orb activation; voice done follows TTS completion.
