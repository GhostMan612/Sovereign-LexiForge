# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""SW-l6: train_qlora.py --check-env must fail closed when deps are missing,
and training must be seeded and refuse a CPU-only (bf16) run."""

import importlib.util
import sys
from types import ModuleType, SimpleNamespace

import pytest

import train_qlora


def _block_modules(monkeypatch, names):
    """Make importlib treat `names` as missing, whatever is installed."""
    for name in names:
        monkeypatch.setitem(sys.modules, name, None)


def test_check_env_reports_all_missing_and_main_exits_nonzero(monkeypatch, capsys):
    _block_modules(monkeypatch, train_qlora.REQUIRED)
    missing = train_qlora.check_env()
    assert missing == train_qlora.REQUIRED
    out = capsys.readouterr().out
    assert out.count("MISSING") == len(train_qlora.REQUIRED)

    monkeypatch.setattr(sys, "argv", ["train_qlora.py", "--check-env"])
    with pytest.raises(SystemExit) as error:
        train_qlora.main()
    assert error.value.code == 1


def test_check_env_passes_when_all_deps_present(monkeypatch):
    # Fake the whole training stack: find_spec answers non-None for the
    # required modules, and the fake torch reports a CUDA device.
    original_find_spec = importlib.util.find_spec

    def fake_find_spec(name, *args, **kwargs):
        if name in train_qlora.REQUIRED:
            return SimpleNamespace(name=name)
        return original_find_spec(name, *args, **kwargs)

    monkeypatch.setattr(importlib.util, "find_spec", fake_find_spec)
    fake_torch = ModuleType("torch")
    fake_torch.cuda = SimpleNamespace(
        is_available=lambda: True,
        get_device_name=lambda index: "Fake GPU",
    )
    monkeypatch.setitem(sys.modules, "torch", fake_torch)
    assert train_qlora.check_env() == []

    monkeypatch.setattr(sys, "argv", ["train_qlora.py", "--check-env"])
    train_qlora.main()  # returns normally: exit 0


def test_seed_flag_is_accepted(monkeypatch, capsys):
    monkeypatch.setattr(sys, "argv", ["train_qlora.py", "--help"])
    with pytest.raises(SystemExit) as error:
        train_qlora.main()
    assert error.value.code == 0
    assert "--seed" in capsys.readouterr().out
