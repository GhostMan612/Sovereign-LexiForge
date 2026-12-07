#!/usr/bin/env python3
"""MB-P3: shared hardened subprocess runner for the ETL operator scripts.

Every ETL `subprocess.run` call site previously ran with no `timeout=`,
no process-group cleanup, and (for the probe) the operator's full
environment. A hung `build_lexicon.py`, ffmpeg encode, or adb push hung
the operator's terminal with no wall-clock bound and no way to reap the
child's descendants.

`run_checked` is the single replacement for those call sites:

- argv-list only, `shell=False` locked in (a string argv or `shell=True`
  is a hard error, not a fallback);
- a wall-clock bound on every call (`timeout_s`, required at the call
  site in spirit — the default is deliberately short so a forgotten
  value fails loudly in tests rather than silently hanging);
- on timeout the whole process group is reaped (`start_new_session`
  + `os.killpg(SIGKILL)` on POSIX, best-effort `proc.kill()` on
  Windows) and a `SubprocessTimeout` is raised — the child and its
  grandchildren are gone, with 0 zombies, before the caller sees it;
- a minimal allow-listed environment by default (see `minimal_env`):
  no operator secrets, tokens, or stray configuration leak into the
  child. Proxy variables are allow-listed deliberately: the ETL
  fetchers already reach the same hosts through the operator's proxy,
  and dropping them would break pip/wn downloads in proxied
  environments. Nothing credential-shaped is ever allow-listed.

Scripts map a timeout to the operator-visible exit code 124 via
`main_with_timeout_exit`: a stalled command prints which command
stalled and for how long, then the process exits 124.

This is the MB-P3 half of plan MC-8 (the MC-m16 timeout half is the
same helper applied at the same call sites). No `shell=True` exists
anywhere in `etl/*.py`; this module keeps it that way.
"""
from __future__ import annotations

import os
import signal
import subprocess
import sys

# A hung child is killed at the bound and the script exits 124, the
# conventional "command timed out" code (GNU timeout's convention).
TIMEOUT_EXIT_CODE = 124

# Default wall-clock bound (seconds) when a call site does not pass one.
# Deliberately short: long operations (the multi-hour lexicon build)
# must state their bound explicitly at the call site.
DEFAULT_TIMEOUT_S = 600

# Environment allow-list for children. Routing/locale/temp config only;
# never credentials, tokens, or API keys. Values are copied from the
# operator environment only when present.
_ENV_ALLOWLIST = (
    "PATH",
    "HOME",
    "USERPROFILE",  # Windows home, for adb/pip caches
    "LANG",
    "LC_ALL",
    "LC_CTYPE",
    "TMPDIR",
    "TEMP",
    "TMP",
    "PYTHONIOENCODING",
    "PYTHONUTF8",
    "SYSTEMROOT",  # Windows: subprocess needs this to resolve executables
    "SystemRoot",
    "PATHEXT",
    # Proxy routing config (not credentials): the ETL fetchers already
    # reach these hosts through the operator's proxy; dropping them
    # would break pip/wn in proxied environments.
    "HTTP_PROXY",
    "HTTPS_PROXY",
    "http_proxy",
    "https_proxy",
    "NO_PROXY",
    "no_proxy",
)


class SubprocessTimeout(subprocess.TimeoutExpired):
    """A `run_checked` call hit its wall-clock bound.

    Subclasses `subprocess.TimeoutExpired` so existing `except
    TimeoutExpired` handlers keep working. Carries the bound that
    fired (`timeout_s`) alongside the standard `cmd`/`timeout`.
    """

    def __init__(self, cmd, timeout_s, output=None, stderr=None):
        super().__init__(cmd, timeout_s, output=output, stderr=stderr)
        self.timeout_s = timeout_s

    def __str__(self):  # pragma: no cover - formatting only
        return (
            f"stalled command (>{self.timeout_s}s): "
            f"{' '.join(str(c) for c in self.cmd)}"
        )


def minimal_env(extra: dict[str, str] | None = None) -> dict[str, str]:
    """The allow-listed environment for a child process.

    `extra` adds (or overrides) individual keys, e.g.
    `PYTHONIOENCODING="utf-8"` for the probe. Keys not on the
    allow-list are never copied from the operator environment.
    """
    env = {k: v for k, v in os.environ.items() if k in _ENV_ALLOWLIST}
    if extra:
        env.update(extra)
    return env


def _kill_process_group(proc: subprocess.Popen, grouped: bool) -> None:
    """Kill the child's whole process group (POSIX) or the child itself.

    `grouped` is True only when the child was started in its own
    session — killpg must never run against a group the child shares
    with the operator's shell.
    """
    if grouped and os.name == "posix":
        try:
            os.killpg(os.getpgid(proc.pid), signal.SIGKILL)
        except (ProcessLookupError, PermissionError, OSError):
            pass
    try:
        proc.kill()
    except OSError:
        pass


def run_checked(argv, timeout_s: float = DEFAULT_TIMEOUT_S, *, env=None,
                check: bool = False, **kwargs) -> subprocess.CompletedProcess:
    """Run `argv` with a wall-clock bound, a minimal env, and no shell.

    Behaves like `subprocess.run` (same `capture_output`/`text`/`cwd`/
    `check` kwargs, same `CompletedProcess` return, same
    `CalledProcessError` when `check=True` and the child fails) except:

    - `argv` must be a list/tuple of arguments; a string argv raises
      `TypeError` (there is no shell to parse it).
    - `shell=True` raises `ValueError`.
    - `env=None` means the `minimal_env()` allow-list, not the full
      operator environment. Pass `env={...}` explicitly to override.
    - on timeout the whole process group is SIGKILLed and reaped, then
      `SubprocessTimeout` is raised (never a bare `TimeoutExpired`
      with a live grandchild behind it).
    """
    if isinstance(argv, (str, bytes)):
        raise TypeError("run_checked takes an argv list (shell=False is locked in)")
    if kwargs.get("shell"):
        raise ValueError("shell=True is forbidden: run_checked is argv-list only")
    kwargs["shell"] = False
    if env is None:
        env = minimal_env()
    # subprocess.run conveniences Popen does not accept: translate them
    # here so call sites can keep writing run()-style calls.
    stdin_data = kwargs.pop("input", None)
    if kwargs.pop("capture_output", False):
        kwargs.setdefault("stdout", subprocess.PIPE)
        kwargs.setdefault("stderr", subprocess.PIPE)
    # POSIX only: the child becomes its own session leader, so killpg
    # on timeout reaps the child's descendants too. On Windows
    # start_new_session is not meaningful; _kill_process_group falls
    # back to killing the child itself.
    grouped = os.name == "posix"
    if grouped:
        kwargs.setdefault("start_new_session", True)
    proc = subprocess.Popen(list(argv), env=env, **kwargs)
    try:
        stdout, stderr = proc.communicate(input=stdin_data, timeout=timeout_s)
    except subprocess.TimeoutExpired:
        _kill_process_group(proc, grouped)
        # Reap the (now dead) child so no zombie is left behind, then
        # report the stall with the bound that fired.
        stdout, stderr = proc.communicate()
        raise SubprocessTimeout(argv, timeout_s, output=stdout, stderr=stderr)
    result = subprocess.CompletedProcess(argv, proc.returncode, stdout, stderr)
    if check and result.returncode:
        raise subprocess.CalledProcessError(
            result.returncode, argv, output=stdout, stderr=stderr
        )
    return result


def main_with_timeout_exit(main_fn) -> int:
    """Run a script `main()` and map a stalled child to exit 124.

    Scripts use it as their `__main__` entry point::

        if __name__ == "__main__":
            raise SystemExit(main_with_timeout_exit(main))

    A `SubprocessTimeout` anywhere in the script prints which command
    stalled and for how long, then the process exits 124. Any other
    exception propagates unchanged.
    """
    try:
        main_fn()
    except SubprocessTimeout as exc:
        print(f"error: {exc}", file=sys.stderr)
        return TIMEOUT_EXIT_CODE
    return 0
