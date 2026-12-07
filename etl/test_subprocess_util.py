#!/usr/bin/env python3
"""Tests for etl/subprocess_util.py (MB-P3).

Covers the three Pack 7 §7.1 properties the helper exists for:
a hung child is killed at the wall-clock bound, the whole process
group is reaped (0 zombies left behind), and the child never sees the
operator's full environment. Plus the shell=False lock-in and the
exit-124 mapping for stalled commands.
"""
import json
import os
import subprocess
import sys
import time

import pytest

from subprocess_util import (
    DEFAULT_TIMEOUT_S,
    TIMEOUT_EXIT_CODE,
    SubprocessTimeout,
    main_with_timeout_exit,
    minimal_env,
    run_checked,
)

PY = sys.executable


def _proc_state(pid):
    """'Z' for zombie, 'R'/'S'/... for alive, None when reaped/gone."""
    try:
        with open(f"/proc/{pid}/stat", encoding="ascii") as handle:
            return handle.read().rsplit(") ", 1)[1].split(" ", 1)[0]
    except (FileNotFoundError, ProcessLookupError, IndexError):
        return None


def test_success_returns_completed_process():
    result = run_checked(
        [PY, "-c", "print('hello')"], timeout_s=10,
        capture_output=True, text=True,
    )
    assert result.returncode == 0
    assert result.stdout.strip() == "hello"


def test_check_raises_on_nonzero_exit():
    with pytest.raises(subprocess.CalledProcessError):
        run_checked([PY, "-c", "raise SystemExit(3)"], timeout_s=10, check=True)
    result = run_checked(
        [PY, "-c", "raise SystemExit(3)"], timeout_s=10, check=False
    )
    assert result.returncode == 3


def test_string_argv_is_rejected():
    with pytest.raises(TypeError):
        run_checked("echo hello", timeout_s=10)


def test_shell_true_is_rejected():
    with pytest.raises(ValueError):
        run_checked(["echo", "hello"], timeout_s=10, shell=True)


def test_hung_child_is_killed_at_the_bound():
    started = time.monotonic()
    with pytest.raises(SubprocessTimeout) as error:
        run_checked(
            [PY, "-c", "import time; time.sleep(30)"],
            timeout_s=2, capture_output=True, text=True,
        )
    elapsed = time.monotonic() - started
    assert 2 <= elapsed < 10, f"kill took {elapsed:.1f}s"
    assert error.value.timeout_s == 2
    assert isinstance(error.value, subprocess.TimeoutExpired)


def test_hung_process_group_is_reaped_with_no_zombies(tmp_path):
    """A grandchild sleeping in the child's process group must die too.

    The child spawns a grandchild (same process group — it inherits the
    session run_checked created) and then sleeps. After the timeout both
    must be gone: the direct child is reaped by communicate(), the
    grandchild is SIGKILLed by killpg and reaped by init (a transient
    zombie state while init reaps is not a leak owned by this process).
    """
    if not os.path.exists("/proc"):
        pytest.skip("process-group reaping is asserted via /proc (Linux only)")
    pid_file = tmp_path / "grandchild.pid"
    child_code = (
        "import subprocess, sys, time; "
        "subprocess.Popen([sys.executable, '-c', "
        "\"import os, sys, time; open(sys.argv[1], 'w').write(str(os.getpid())); time.sleep(30)\", "
        f"'{pid_file}']); time.sleep(30)"
    )
    with pytest.raises(SubprocessTimeout):
        run_checked([PY, "-c", child_code], timeout_s=2)
    assert os.path.exists(pid_file), "grandchild never started"
    grandchild_pid = int(open(pid_file, encoding="ascii").read())
    deadline = time.monotonic() + 5
    while time.monotonic() < deadline:
        state = _proc_state(grandchild_pid)
        if state is None or state == "Z":
            break
        time.sleep(0.05)
    assert _proc_state(grandchild_pid) in (None, "Z"), (
        f"grandchild {grandchild_pid} survived the group kill "
        f"(state={_proc_state(grandchild_pid)})"
    )


def test_child_env_is_minimal(monkeypatch):
    monkeypatch.setenv("LEXIFORGE_TEST_SECRET_MARKER", "do-not-leak")
    monkeypatch.setenv("GH_TOKEN", "ghp_test-token")
    result = run_checked(
        [PY, "-c", "import json, os, sys; print(json.dumps(dict(os.environ)))"],
        timeout_s=10, capture_output=True, text=True,
    )
    child_env = json.loads(result.stdout)
    assert "LEXIFORGE_TEST_SECRET_MARKER" not in child_env
    assert "GH_TOKEN" not in child_env
    assert child_env.get("PATH"), "PATH must survive the allow-list"
    assert child_env.get("PYTHONIOENCODING") is None


def test_minimal_env_extra_overrides():
    env = minimal_env(extra={"PYTHONIOENCODING": "utf-8"})
    assert env["PYTHONIOENCODING"] == "utf-8"
    assert "GH_TOKEN" not in env


def test_main_with_timeout_exit_maps_stall_to_124(capsys):
    def stalled():
        raise SubprocessTimeout(["sleep", "30"], 2)

    assert main_with_timeout_exit(stalled) == TIMEOUT_EXIT_CODE
    assert TIMEOUT_EXIT_CODE == 124
    assert "sleep 30" in capsys.readouterr().err


def test_main_with_timeout_exit_passes_success_and_other_errors():
    assert main_with_timeout_exit(lambda: None) == 0
    with pytest.raises(ValueError):
        main_with_timeout_exit(lambda: (_ for _ in ()).throw(ValueError("boom")))


def test_default_timeout_is_bounded():
    assert 0 < DEFAULT_TIMEOUT_S <= 3600
