#!/usr/bin/env python3
"""
Procedural Toxic Creationz Studio fallback.

Reads manifests/tcs_audio_manifest.json and synthesizes every cue into
android/app/src/main/res/raw/ as Vorbis OGG at the manifest's sample rate.
SFX are peak-normalised to -3 dBFS; BGM loops are built from integer-cycle
partials and boundary-crossfaded so they loop without a click.
"""
import json
import subprocess
import tempfile
from pathlib import Path

import imageio_ffmpeg
import numpy as np
import soundfile as sf

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = ROOT / "manifests" / "tcs_audio_manifest.json"
RAW = ROOT / "android/app/src/main/res/raw"


def envelope(n: int, attack: float, decay: float, sr: int) -> np.ndarray:
    a = max(1, int(attack * sr))
    d = max(1, int(decay * sr))
    a = min(a, n)
    d = min(d, n - a)
    env = np.ones(n, dtype=np.float64)
    if a:
        env[:a] = np.linspace(0, 1, a)
    if d:
        env[a:a + d] = np.linspace(1, 0, d)
        env[a + d:] = 0
    return env


def normalize_peak(data: np.ndarray, dbfs: float = -3.0) -> np.ndarray:
    peak = np.max(np.abs(data))
    if peak == 0:
        return data
    return data * (10 ** (dbfs / 20)) / peak


def seamless(data: np.ndarray, crossfade: int) -> np.ndarray:
    """Blend the tail into the head so the last sample flows into the first."""
    f = min(crossfade, len(data) // 4)
    if f <= 1:
        return data
    down = np.linspace(1, 0, f)
    up = np.linspace(0, 1, f)
    data = data.copy()
    data[-f:] = data[-f:] * down + data[:f] * up
    return data


def synth_sfx(cue_id: str, duration_ms: int, sr: int) -> np.ndarray:
    n = int(duration_ms / 1000 * sr)
    t = np.arange(n) / sr
    rng = np.random.default_rng(abs(hash(cue_id)) % (2 ** 32))

    if cue_id == "sfx_word_open":
        body = np.sin(2 * np.pi * 620 * t) + 0.5 * np.sin(2 * np.pi * 1240 * t)
        click = rng.normal(0, 1, n) * np.exp(-t * 90)
        data = (body * np.exp(-t * 24) + 0.35 * click) * envelope(n, 0.002, 0.09, sr)
    elif cue_id == "sfx_node_bloom":
        partials = [(523.25, 1.0), (659.25, 0.6), (783.99, 0.45), (1046.5, 0.3), (1568, 0.15)]
        data = sum(amp * np.sin(2 * np.pi * freq * t) * np.exp(-t * (3.2 + i * 0.8))
                   for i, (freq, amp) in enumerate(partials))
        data *= envelope(n, 0.006, 0.30, sr)
    elif cue_id == "sfx_pin_snap":
        body = np.sin(2 * np.pi * 1650 * t) * np.exp(-t * 55)
        click = rng.normal(0, 1, n) * np.exp(-t * 140)
        data = (body + 0.45 * click) * envelope(n, 0.001, 0.06, sr)
    elif cue_id == "sfx_syllable_tick":
        wood = np.sin(2 * np.pi * 880 * t) + 0.3 * np.sin(2 * np.pi * 1760 * t)
        data = wood * np.exp(-t * 65) * envelope(n, 0.001, 0.035, sr)
    elif cue_id == "sfx_voice_wake":
        sweep = 80 + 160 * (t / max(t[-1], 1e-6)) ** 0.7
        phase = 2 * np.pi * np.cumsum(sweep) / sr
        data = (0.7 * np.sin(phase) + 0.3 * np.sin(2 * phase + 0.4) * np.exp(-t * 4))
        data *= envelope(n, 0.01, 0.16, sr)
    elif cue_id == "sfx_voice_done":
        chord = sum(np.sin(2 * np.pi * f * t) for f in (392.0, 493.88, 587.33))
        shimmer = 0.25 * np.sin(2 * np.pi * 987.77 * t) * np.exp(-t * 9)
        data = (chord * 0.33 + shimmer) * envelope(n, 0.008, 0.15, sr)
    else:
        raise SystemExit(f"Unknown SFX cue: {cue_id}")
    return normalize_peak(data)


def synth_bgm(cue_id: str, duration_ms: int, sr: int) -> np.ndarray:
    duration = duration_ms / 1000
    n = int(duration * sr)
    t = np.arange(n) / sr
    # Every component completes an integer number of cycles in the loop.
    base = 1.0 / duration
    rng = np.random.default_rng(abs(hash(cue_id)) % (2 ** 32))

    if cue_id == "bgm_title_ambient":
        drones = [round(110 / base) * base, round(164.81 / base) * base, round(220 / base) * base]
        data = sum(0.32 * np.sin(2 * np.pi * f * t + i * 0.7) for i, f in enumerate(drones))
        lfo = np.sin(2 * np.pi * 2 * base * t)
        data *= 0.75 + 0.25 * lfo
        air = rng.normal(0, 1, n) * 0.012
        left = data + air
        right = np.roll(data, n // 7) + np.roll(air, n // 11)
    elif cue_id == "bgm_studio_lofi":
        chords = [
            [round(f / base) * base for f in (130.81, 164.81, 196.0)],
            [round(f / base) * base for f in (146.83, 174.61, 220.0)],
        ]
        bar = n // 8
        data = np.zeros(n)
        for bar_index in range(8):
            chord = chords[bar_index % 2]
            start = bar_index * bar
            end = min(n, start + bar)
            local_t = t[start:end] - t[start]
            tone = sum(0.22 * np.sin(2 * np.pi * f * local_t) for f in chord)
            beat = np.exp(-(local_t % (duration / 16)) * 9) * 0.12
            data[start:end] = tone + beat * np.sin(2 * np.pi * round(70 / base) * base * local_t)
        vinyl = rng.normal(0, 1, n) * 0.008
        left = data + vinyl
        right = np.roll(data, n // 13) + np.roll(vinyl, n // 17)
    else:
        raise SystemExit(f"Unknown BGM cue: {cue_id}")

    left = seamless(left, int(0.08 * sr))
    right = seamless(right, int(0.08 * sr))
    stereo = np.stack([left, right], axis=1)
    target_rms = 10 ** (-16 / 20)
    rms = np.sqrt(np.mean(stereo ** 2))
    return stereo * (target_rms / max(rms, 1e-9))


def main() -> None:
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    sr = manifest["sfx_spec"]["sample_rate"]
    RAW.mkdir(parents=True, exist_ok=True)
    for cue in manifest["cues"]:
        cue_id = cue["id"]
        if cue["category"] == "sfx":
            data = synth_sfx(cue_id, cue["duration_ms"], sr)
            channels = 1
        elif cue["category"] == "bgm":
            data = synth_bgm(cue_id, cue["duration_ms"], sr)
            channels = 2
        else:
            raise SystemExit(f"Unknown cue category: {cue['category']}")
        target = RAW / f"{cue_id}.ogg"
        # libsndfile's Vorbis encoder stack-overflows on 60-90s buffers on Windows,
        # so write PCM first and let ffmpeg do the OGG encoding.
        with tempfile.TemporaryDirectory() as tmp:
            wav = Path(tmp) / f"{cue_id}.wav"
            sf.write(wav, data.astype("float32"), sr, format="WAV", subtype="PCM_16")
            subprocess.run(
                [imageio_ffmpeg.get_ffmpeg_exe(), "-y", "-loglevel", "error",
                 "-i", str(wav), "-c:a", "libvorbis", "-q:a", "5", str(target)],
                check=True,
            )
        print(f"wrote {target.relative_to(ROOT)} ({target.stat().st_size // 1024} KB, {channels}ch)")


if __name__ == "__main__":
    main()
