# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""S5: first functional tests for generate_audio_assets.py.

Covers the pure synthesis/validation half only: envelope shape, peak
normalization, deterministic synth per cue, OggS validation, and the
atomic publish. main() itself (manifest + ffmpeg encode) is not run
here — it needs the manifest and a real ffmpeg encode; the encode path
is exercised by the manual regeneration run, not by CI.
"""

import numpy as np
import pytest

import generate_audio_assets as audio


def test_envelope_ramps_up_then_down_then_silence():
    env = audio.envelope(100, attack=0.01, decay=0.05, sr=1000)
    assert len(env) == 100
    assert env[0] == 0.0
    assert env[9] == 1.0
    assert env[10] == 1.0
    assert env[59] == 0.0
    assert (env[60:] == 0).all()


def test_envelope_degenerates_cleanly_for_tiny_n():
    assert len(audio.envelope(0, attack=0.01, decay=0.05, sr=1000)) == 0
    assert audio.envelope(1, attack=0.01, decay=0.05, sr=1000)[0] == 0.0


def test_normalize_peak_hits_target_dbfs_and_leaves_silence_alone():
    data = np.array([0.5, -1.0, 0.25])
    out = audio.normalize_peak(data)
    assert np.max(np.abs(out)) == pytest.approx(10 ** (-3.0 / 20))
    assert np.max(np.abs(audio.normalize_peak(data, dbfs=-6.0))) == pytest.approx(10 ** (-6.0 / 20))
    silence = np.zeros(8)
    assert (audio.normalize_peak(silence) == 0).all()


@pytest.mark.parametrize("cue_id", [
    "sfx_word_open", "sfx_node_bloom", "sfx_pin_snap",
    "sfx_syllable_tick", "sfx_voice_wake", "sfx_voice_done",
])
def test_synth_sfx_is_deterministic_finite_and_peak_normalized(cue_id):
    first = audio.synth_sfx(cue_id, duration_ms=100, sr=8000)
    second = audio.synth_sfx(cue_id, duration_ms=100, sr=8000)
    assert len(first) == 800
    assert np.array_equal(first, second)
    assert np.isfinite(first).all()
    assert np.max(np.abs(first)) == pytest.approx(10 ** (-3.0 / 20))
    assert np.max(np.abs(first)) > 0


def test_synth_sfx_unknown_cue_exits():
    with pytest.raises(SystemExit, match="Unknown SFX cue: nope"):
        audio.synth_sfx("nope", duration_ms=100, sr=8000)


def test_validate_ogg_accepts_magic_and_rejects_the_rest(tmp_path):
    good = tmp_path / "good.ogg"
    good.write_bytes(b"OggS" + b"\x00" * 100)
    assert audio.validate_ogg(good) == 104
    with pytest.raises(ValueError, match="does not exist"):
        audio.validate_ogg(tmp_path / "missing.ogg")
    empty = tmp_path / "empty.ogg"
    empty.write_bytes(b"")
    with pytest.raises(ValueError, match="is empty"):
        audio.validate_ogg(empty)
    bad = tmp_path / "bad.ogg"
    bad.write_bytes(b"RIFF" + b"\x00" * 100)
    with pytest.raises(ValueError, match="has bad magic"):
        audio.validate_ogg(bad)


def test_publish_ogg_installs_atomically_and_leaves_target_on_bad_tmp(tmp_path):
    target = tmp_path / "sfx_word_open.ogg"
    tmp = tmp_path / "tmp.ogg"
    tmp.write_bytes(b"OggS" + b"\x00" * 60)
    assert audio.publish_ogg(tmp, target) == 64
    assert not tmp.exists()
    assert target.read_bytes() == b"OggS" + b"\x00" * 60
    # A bad temp file never touches the installed target.
    bad = tmp_path / "bad.ogg"
    bad.write_bytes(b"NOPE")
    with pytest.raises(ValueError, match="has bad magic"):
        audio.publish_ogg(bad, target)
    assert target.read_bytes() == b"OggS" + b"\x00" * 60


def test_bundled_ffmpeg_license_class_is_gpl():
    """LC-m12: the imageio-ffmpeg binary is GPL, not LGPL — pin it.

    imageio-ffmpeg 0.8.2 ships ffmpeg 9.0.2 built with --enable-gpl
    --enable-version3 (GPL-3.0), verified live via `ffmpeg -buildconf`
    2026-12-08. THIRD_PARTY_LICENSES.md §4 and etl/LICENSES.md record
    it as such; this test fails if a future imageio-ffmpeg version
    ships a differently-licensed binary, so the record gets updated
    instead of silently going stale. The binary is build-host only
    (encodes the SFX OGGs); it is never shipped in the APK, and a GPL
    tool's output is not a GPL derivative — so the license class
    changes nothing about the shipped artifacts, it only has to be
    recorded correctly. (pip-licenses sees BSD-2-Clause for the
    package itself; the GPL binary is a separate, manually verified
    record — the gate does not see it.)
    """
    import subprocess

    import imageio_ffmpeg

    exe = imageio_ffmpeg.get_ffmpeg_exe()
    conf = subprocess.run(
        [exe, "-hide_banner", "-buildconf"],
        capture_output=True, text=True, timeout=60,
    )
    assert conf.returncode == 0, f"ffmpeg -buildconf failed: {conf.stderr[:200]}"
    assert "--enable-gpl" in conf.stdout, (
        "imageio-ffmpeg's bundled ffmpeg is no longer GPL-built; update "
        "THIRD_PARTY_LICENSES.md §4 + etl/LICENSES.md (LC-m12)"
    )
