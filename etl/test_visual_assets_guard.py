# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""The archival visual-asset generator must never overwrite shipped assets by default."""

import hashlib
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPT = Path(__file__).resolve().with_name("generate_visual_assets.py")
LAUNCHER = ROOT / "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml"


def _sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def test_generator_defaults_to_noop_and_preserves_launcher():
    before = _sha256(LAUNCHER)
    result = subprocess.run(
        [sys.executable, str(SCRIPT)],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=120,
    )
    assert result.returncode == 0
    assert "archived" in result.stdout
    assert _sha256(LAUNCHER) == before
