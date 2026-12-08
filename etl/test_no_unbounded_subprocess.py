"""MC-8 (MC-m16 / MB-P3): regression guard -- no unbounded subprocess call.

Every ``subprocess.run`` / ``Popen`` / ``call`` / ``check_output`` /
``check_call`` in etl/ and scripts/ must either carry an explicit
``timeout=`` or live in ``subprocess_util.py``, where the timeout is
enforced by ``wait(timeout=...)`` + process-group kill. The audit's six
sites were migrated to ``run_checked`` (MB-P3); this test fails the next
raw call before it ships. Test files are excluded: they run under pytest.
"""
from __future__ import annotations

import ast
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
SCAN_DIRS = [REPO_ROOT / "etl", REPO_ROOT / "scripts"]
ALLOWED_MODULE = "subprocess_util.py"
SUBPROCESS_CALLS = ("run", "Popen", "call", "check_output", "check_call")


def _unbounded_calls(path: Path) -> list[str]:
    tree = ast.parse(path.read_text(encoding="utf-8"), filename=str(path))
    bad = []
    for node in ast.walk(tree):
        if not isinstance(node, ast.Call):
            continue
        func = node.func
        if not (
            isinstance(func, ast.Attribute)
            and isinstance(func.value, ast.Name)
            and func.value.id == "subprocess"
        ):
            continue
        if func.attr not in SUBPROCESS_CALLS:
            continue
        if path.name == ALLOWED_MODULE:
            continue
        if any(kw.arg == "timeout" for kw in node.keywords):
            continue
        bad.append(f"{path}:{node.lineno}: subprocess.{func.attr}() without timeout=")
    return bad


def test_no_unbounded_subprocess_calls():
    bad = []
    for scan_dir in SCAN_DIRS:
        if not scan_dir.is_dir():
            continue
        for path in sorted(scan_dir.glob("*.py")):
            if path.name.startswith("test_"):
                continue
            bad += _unbounded_calls(path)
    assert not bad, "unbounded subprocess calls:\n" + "\n".join(bad)
