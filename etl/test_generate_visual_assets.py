# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""S5: first functional tests for generate_visual_assets.py.

Covers the pure vector/planning/publish half: path/vector XML shape,
deterministic grain PNG bytes, plan_regeneration (including the
unhandled-asset guard), atomic publish, and main()'s archival gate
(the generator must not write anything without
--force-legacy-procedural). main()'s force path itself is not run here
— it would overwrite shipped drawables.
"""

import io
import sys

import pytest
from PIL import Image

import generate_visual_assets as visual


def test_path_fill_and_stroke_forms():
    filled = visual.path("M0 0 L10 10", "#F2C14E")
    assert 'android:pathData="M0 0 L10 10"' in filled
    assert 'android:fillColor="#F2C14E"' in filled
    assert "strokeColor" not in filled
    stroked = visual.path("M0 0 L10 10", "#0B0D12", 1.6)
    assert 'android:strokeColor="#0B0D12"' in stroked
    assert 'android:strokeWidth="1.6"' in stroked
    assert "strokeLineCap=\"round\"" in stroked
    assert "fillColor" not in stroked


def test_vector_wraps_paths_with_matching_size_header():
    out = visual.vector(24, [visual.path("M0 0 L10 10")])
    assert 'android:width="24dp"' in out
    assert 'android:viewportWidth="24"' in out
    assert out.endswith("</vector>\n")
    assert "<path " in out


def test_render_grain_png_is_deterministic_and_sized():
    first = visual.render_grain_png(64)
    second = visual.render_grain_png(64)
    assert first == second
    assert first[:8] == b"\x89PNG\r\n\x1a\n"
    with Image.open(io.BytesIO(first)) as image:
        assert image.size == (64, 64)
        assert image.mode == "RGB"
    with Image.open(io.BytesIO(visual.render_grain_png(32))) as image:
        assert image.size == (32, 32)


def test_plan_regeneration_renders_known_assets_and_rejects_unknown():
    manifest = {"assets": [
        {"id": "ic_launcher_foreground", "dest": "android/app/src/main/res/drawable/ic_launcher_foreground.xml"},
        {"id": "crest_pie", "dest": "android/app/src/main/res/drawable/crest_pie.xml"},
        {"id": "bg_parchment_grain", "dest": "android/app/src/main/res/drawable/bg_parchment_grain.png", "size_px": 32},
    ]}
    items = visual.plan_regeneration(manifest)
    by_name = {dest.name: content for dest, content in items}
    assert by_name["ic_launcher_foreground.xml"].startswith(b"<vector")
    assert by_name["crest_pie.xml"].startswith(b"<vector")
    assert by_name["bg_parchment_grain.png"][:8] == b"\x89PNG\r\n\x1a\n"
    # The adaptive-icon entry is always appended last.
    assert items[-1][0].name == "ic_launcher.xml"
    assert b"adaptive-icon" in items[-1][1]
    with pytest.raises(SystemExit, match="Unhandled manifest asset: nope"):
        visual.plan_regeneration({"assets": [{"id": "nope", "dest": "x.xml"}]})


def test_publish_atomically_writes_and_replaces(tmp_path):
    first = tmp_path / "a.xml"
    visual.publish_atomically([(first, b"<vector/>")])
    assert first.read_bytes() == b"<vector/>"
    visual.publish_atomically([(first, b"<vector>2</vector>")])
    assert first.read_bytes() == b"<vector>2</vector>"
    nested = tmp_path / "sub" / "deep" / "b.xml"
    visual.publish_atomically([(nested, b"x")])
    assert nested.read_bytes() == b"x"
    assert not list(tmp_path.rglob(".*.tmp"))


def test_main_archival_gate_writes_nothing_without_the_flag(tmp_path, monkeypatch, capsys):
    monkeypatch.setattr(sys, "argv", ["generate_visual_assets.py"])
    visual.main()
    out = capsys.readouterr().out
    assert "archived" in out
    assert "Nothing was written" in out
    assert not list(tmp_path.rglob("*"))
