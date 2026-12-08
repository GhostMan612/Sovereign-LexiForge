#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""
Procedural Toxic Creationz Studio fallback.

Reads manifests/tcs_audio_manifest.json and synthesizes every cue into
android/app/src/main/res/raw/ as Vorbis OGG at the manifest's sample rate.
Only the six UI SFX ship, peak-normalised to -3 dBFS.
"""
from __future__ import annotations

import hashlib
import json
import os
import tempfile
from pathlib import Path

from subprocess_util import main_with_timeout_exit, run_checked

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = ROOT / "manifests" / "tcs_audio_manifest.json"
RAW = ROOT / "android/app/src/main/res/raw"

# SW-l7: OggS capture-pattern magic. A written .ogg must start with it;
# a truncated or mis-encoded file will not, so the magic check catches a
# bad encode that ffmpeg still exited 0 on (or a stale partial write).
OGG_MAGIC = b"OggS"


def envelope(n: int, attack: float, decay: float, sr: int) -> np.ndarray:
    import numpy as np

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
    import numpy as np

    peak = np.max(np.abs(data))
    if peak == 0:
        return data
    return data * (10 ** (dbfs / 20)) / peak


def synth_sfx(cue_id: str, duration_ms: int, sr: int) -> np.ndarray:
    import numpy as np

    n = int(duration_ms / 1000 * sr)
    t = np.arange(n) / sr
    rng = np.random.default_rng(int.from_bytes(hashlib.sha256(cue_id.encode()).digest()[:4], "big"))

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


def validate_ogg(path: Path) -> int:
    """Post-write validation for a written .ogg target (SW-l7).

    Checks existence, non-zero size, and the OggS capture-pattern magic
    in the first four bytes — the cheap decodable-header check. Returns
    the size in bytes. Raises ValueError naming the path and the failed
    check, so a bad encode fails loud instead of shipping a corrupt
    .ogg into res/raw for a later build to bundle.
    """
    if not path.is_file():
        raise ValueError(f"ogg validation failed: {path} does not exist")
    size = path.stat().st_size
    if size == 0:
        raise ValueError(f"ogg validation failed: {path} is empty (0 bytes)")
    with open(path, "rb") as fh:
        magic = fh.read(4)
    if magic != OGG_MAGIC:
        raise ValueError(
            f"ogg validation failed: {path} has bad magic {magic!r}, expected {OGG_MAGIC!r}"
        )
    return size


def publish_ogg(tmp_path: Path, target: Path) -> int:
    """Atomically install a validated .ogg (SW-l7).

    Validates the temp file, renames it over the target (same directory,
    so the rename is atomic), then validates the installed target itself
    and returns its size. The previous good target is untouched if
    validation fails before the rename.
    """
    validate_ogg(tmp_path)
    os.replace(tmp_path, target)
    try:
        return validate_ogg(target)
    except ValueError:
        # The installed file failed its own post-write check: remove it
        # rather than leaving a corrupt .ogg in res/raw.
        target.unlink(missing_ok=True)
        raise


def main() -> None:
    import imageio_ffmpeg
    import soundfile as sf

    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    sr = manifest["sfx_spec"]["sample_rate"]
    RAW.mkdir(parents=True, exist_ok=True)
    for cue in manifest["cues"]:
        cue_id = cue["id"]
        if cue["category"] == "sfx":
            data = synth_sfx(cue_id, cue["duration_ms"], sr)
            channels = 1
        else:
            raise SystemExit(f"Unknown cue category: {cue['category']}")
        target = RAW / f"{cue_id}.ogg"
        # SW-l7: encode to a temp file in the same directory, validate it,
        # then atomically rename over the target — a failed/partial encode
        # never leaves a corrupt .ogg in res/raw.
        #
        # LC-m3: the temp name MUST end in .ogg (suffix ".tmp.ogg"):
        # ffmpeg 9 (imageio-ffmpeg 0.8.2's binary) picks the muxer from
        # the output filename, and a ".ogg.tmp" name made it fail with
        # "Unable to choose an output format" — the generator could not
        # regenerate the SFX at all until this suffix changed.
        fd, tmp_name = tempfile.mkstemp(dir=RAW, prefix=f".{cue_id}.", suffix=".tmp.ogg")
        os.close(fd)
        tmp_ogg = Path(tmp_name)
        try:
            with tempfile.TemporaryDirectory() as tmp:
                wav = Path(tmp) / f"{cue_id}.wav"
                sf.write(wav, data.astype("float32"), sr, format="WAV", subtype="PCM_16")
                # MB-P3: the ffmpeg encode is bounded (a hung encode is
                # killed with its process group) and runs with the minimal
                # environment instead of the operator's full one.
                run_checked(
                    [imageio_ffmpeg.get_ffmpeg_exe(), "-y", "-loglevel", "error",
                     "-i", str(wav), "-c:a", "libvorbis", "-q:a", "5", str(tmp_ogg)],
                    timeout_s=600, check=True,
                )
            size = publish_ogg(tmp_ogg, target)
        finally:
            tmp_ogg.unlink(missing_ok=True)
        print(f"wrote {target.relative_to(ROOT)} ({size // 1024} KB, {channels}ch, validated)")


if __name__ == "__main__":
    raise SystemExit(main_with_timeout_exit(main))
