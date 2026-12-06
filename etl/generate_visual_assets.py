#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""
Procedural Godot 4 Asset Vault fallback.

Reads manifests/asset_vault_manifest.json and emits the Android drawables it
specifies: adaptive launcher art, the LexiForge crest, six era crests, and a
tileable parchment-grain texture. All shapes are hand-authored vector paths in
the manifest's Obsidian Ink / Living Gold palette.
"""
import io
import json
import os
import random
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MANIFEST = ROOT / "manifests" / "asset_vault_manifest.json"
DRAWABLE = ROOT / "android/app/src/main/res/drawable"
MIPMAP = ROOT / "android/app/src/main/res/mipmap-anydpi-v26"

VECTOR_HEADER = (
    '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
    '    android:width="{size}dp"\n'
    '    android:height="{size}dp"\n'
    '    android:viewportWidth="{size}"\n'
    '    android:viewportHeight="{size}">\n'
)
VECTOR_FOOTER = "</vector>\n"


def path(data: str, color: str = "#F2C14E", stroke: float = 0.0) -> str:
    attrs = f'android:pathData="{data}"'
    if stroke:
        attrs += f' android:strokeColor="{color}" android:strokeWidth="{stroke}" android:strokeLineCap="round" android:strokeLineJoin="round"'
    else:
        attrs += f' android:fillColor="{color}"'
    return f'    <path {attrs} />\n'


def vector(size: int, paths: list[str]) -> str:
    return VECTOR_HEADER.format(size=size) + "".join(paths) + VECTOR_FOOTER


FOREGROUND = vector(108, [
    # Quill shaft
    path("M30 84 C42 66 58 48 78 24 C80 34 76 48 66 60 C54 74 40 82 30 84 Z", "#F2C14E"),
    path("M30 84 C40 74 52 62 66 50", "#0B0D12", 1.6),
    # Root tree
    path("M54 88 L54 68 M54 68 L42 56 M54 68 L66 56 M42 56 L36 46 M42 56 L48 46 M66 56 L60 46 M66 56 L72 46", "#F2C14E", 2.4),
    # Compass star
    path("M80 22 L82 30 L90 32 L82 34 L80 42 L78 34 L70 32 L78 30 Z", "#38BDF8"),
    path("M26 26 L27 30 L31 31 L27 32 L26 36 L25 32 L21 31 L25 30 Z", "#F2C14E"),
])

BACKGROUND = vector(108, [
    path("M0 0 L108 0 L108 108 L0 108 Z", "#0B0D12"),
    path("M54 54 m-40 0 a40 40 0 1 0 80 0 a40 40 0 1 0 -80 0", "#151923", 1.5),
    path("M54 54 m-30 0 a30 30 0 1 0 60 0 a30 30 0 1 0 -60 0", "#2A3142", 1.0),
    path("M8 8 L28 8 M8 8 L8 28 M100 8 L80 8 M100 8 L100 28 M8 100 L28 100 M8 100 L8 80 M100 100 L80 100 M100 100 L100 80", "#F2C14E", 1.2),
])

CREST = vector(192, [
    path("M96 12 L168 40 L168 116 C168 152 136 176 96 184 C56 176 24 152 24 116 L24 40 Z", "#151923", 2.5),
    path("M96 20 L158 44 L158 114 C158 146 132 166 96 174 C60 166 34 146 34 114 L34 44 Z", "#F2C14E", 1.2),
    path("M96 44 L112 76 L146 80 L122 102 L130 136 L96 118 L62 136 L70 102 L46 80 L80 76 Z", "#F2C14E"),
    path("M96 60 L96 132 M72 96 L120 96", "#0B0D12", 2.0),
    path("M60 150 L96 168 L132 150", "#38BDF8", 1.6),
])

ERA_CRESTS = {
    "crest_pie": vector(24, [
        path("M12 2 L12 6 M12 18 L12 22 M2 12 L6 12 M18 12 L22 12 M5 5 L8 8 M16 16 L19 19 M19 5 L16 8 M8 16 L5 19", "#F2C14E", 1.6),
        path("M12 9 m-3 0 a3 3 0 1 0 6 0 a3 3 0 1 0 -6 0", "#38BDF8", 1.2),
    ]),
    "crest_greek": vector(24, [
        path("M5 4 C2 4 2 9 5 9 C8 9 8 5 6 5 M19 4 C22 4 22 9 19 9 C16 9 16 5 18 5", "#F2C14E", 1.6),
        path("M6 9 L5 20 L19 20 L18 9 M9 13 L15 13", "#F2C14E", 1.6),
    ]),
    "crest_latin": vector(24, [
        path("M8 21 C3 16 3 8 8 3 M16 21 C21 16 21 8 16 3", "#F2C14E", 1.6),
        path("M7 16 L4 14 M7 12 L3 10 M7 8 L5 6 M17 16 L20 14 M17 12 L21 10 M17 8 L19 6", "#38BDF8", 1.4),
    ]),
    "crest_old_french": vector(24, [
        path("M12 3 C9 6 10 9 12 11 C14 9 15 6 12 3 Z M12 11 L6 15 L9 21 L12 17 L15 21 L18 15 Z", "#F2C14E"),
        path("M5 14 L19 14", "#38BDF8", 1.2),
    ]),
    "crest_old_english": vector(24, [
        path("M8 4 m-3 0 a3 3 0 1 0 6 0 a3 3 0 1 0 -6 0 M16 10 m-3 0 a3 3 0 1 0 6 0 a3 3 0 1 0 -6 0 M8 16 m-3 0 a3 3 0 1 0 6 0 a3 3 0 1 0 -6 0", "#F2C14E", 1.6),
        path("M10 6 L14 10 M14 12 L10 14", "#38BDF8", 1.6),
    ]),
    "crest_old_norse": vector(24, [
        path("M6 3 L6 21 M6 12 L18 3 M6 12 L18 21 M18 3 L18 21", "#F2C14E", 1.8),
        path("M3 21 L21 21", "#38BDF8", 1.2),
    ]),
}

ADAPTIVE_ICON = (
    '<?xml version="1.0" encoding="utf-8"?>\n'
    '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
    '    <background android:drawable="@drawable/ic_launcher_background" />\n'
    '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
    '</adaptive-icon>\n'
)


def render_grain_png(size: int = 256) -> bytes:
    """Render the parchment-grain texture to PNG bytes (in memory).

    SW-l8: rendering returns bytes instead of writing the destination
    directly, so the caller can plan the whole regeneration before any
    shipped file is touched.
    """
    # SW-L1: Pillow is imported lazily here — the only user — so the archival
    # no-op gate in main() works in venvs without Pillow installed.
    from PIL import Image

    rng = random.Random(7)
    image = Image.new("RGB", (size, size))
    pixels = image.load()
    for y in range(size):
        for x in range(size):
            noise = rng.randint(-4, 4)
            r = max(0, min(255, 11 + 12 + noise))
            g = max(0, min(255, 13 + 12 + noise))
            b = max(0, min(255, 18 + 12 + noise))
            pixels[x, y] = (r, g, b)
    buf = io.BytesIO()
    image.save(buf, format="PNG")
    return buf.getvalue()


def plan_regeneration(manifest: dict) -> list[tuple[Path, bytes]]:
    """Render every manifest asset into memory (SW-l8).

    Returns (destination, content-bytes) pairs. Nothing is written here:
    an unhandled manifest asset raises SystemExit before any destination
    is touched, so a bad manifest cannot leave a half-regenerated set
    behind (the old code overwrote assets one by one and died mid-set).
    """
    items: list[tuple[Path, bytes]] = []
    for asset in manifest["assets"]:
        name = asset["id"]
        destination = ROOT / asset["dest"]
        if name in ("ic_launcher_foreground", "ic_launcher_background"):
            content = FOREGROUND if name.endswith("foreground") else BACKGROUND
            items.append((destination, content.encode("utf-8")))
        elif name == "emblem_lexiforge_crest":
            items.append((destination, CREST.encode("utf-8")))
        elif name in ERA_CRESTS:
            items.append((destination, ERA_CRESTS[name].encode("utf-8")))
        elif name == "bg_parchment_grain":
            items.append((destination, render_grain_png(asset.get("size_px", 256))))
        else:
            raise SystemExit(f"Unhandled manifest asset: {name}")
    items.append((MIPMAP / "ic_launcher.xml", ADAPTIVE_ICON.encode("utf-8")))
    return items


def publish_atomically(items: list[tuple[Path, bytes]]) -> None:
    """Install every planned item via temp file + os.replace (SW-l8).

    Each destination is replaced atomically; the temp file lives in the
    destination's own directory so the rename never crosses filesystems,
    and a failed write leaves the previous good file in place.
    """
    for destination, content in items:
        destination.parent.mkdir(parents=True, exist_ok=True)
        fd, tmp_name = tempfile.mkstemp(
            dir=destination.parent, prefix=f".{destination.name}.", suffix=".tmp"
        )
        try:
            with os.fdopen(fd, "wb") as fh:
                fh.write(content)
            os.replace(tmp_name, destination)
        except BaseException:
            Path(tmp_name).unlink(missing_ok=True)
            raise


def main() -> None:
    if "--force-legacy-procedural" not in sys.argv:
        print(
            "generate_visual_assets.py is archived: the shipped assets (PR #45) are "
            "master-owned and this generator would overwrite the adaptive launcher "
            "icon and era crests with legacy procedural art. Nothing was written.\n"
            "Re-run with --force-legacy-procedural only if you intentionally want the "
            "old procedural vault regenerated."
        )
        return
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    DRAWABLE.mkdir(parents=True, exist_ok=True)
    MIPMAP.mkdir(parents=True, exist_ok=True)

    items = plan_regeneration(manifest)
    # SW-l8: the flag itself is the explicit confirmation, but the operator
    # still gets one clear pre-write line naming every shipped file about
    # to be overwritten — no silent in-place regeneration.
    print(
        "force-legacy-procedural: about to overwrite "
        f"{len(items)} shipped asset(s): "
        + ", ".join(str(dest.relative_to(ROOT)) for dest, _ in items)
    )
    publish_atomically(items)
    for destination, _ in items:
        print(f"wrote {destination.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
