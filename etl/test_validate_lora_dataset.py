# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""S5: validator error-branch coverage for validate_lora_dataset.py.

main() is CLI-only (argparse + SystemExit), so every branch here drives
it through a tmp JSONL file + monkeypatched sys.argv and asserts either
the "OK" output or the exact SystemExit message. One behavior is pinned
as-is rather than fixed: a malformed tool-call `arguments` string raises
a raw json.JSONDecodeError instead of the clean "line N: ..." SystemExit
the other branches use (see the test comment) — normalizing it is a
follow-up, not something this coverage PR smuggles in.
"""

import json
import sys

import pytest

import validate_lora_dataset as validator


def _call(call_id="c1", name="lookup_word", arguments='{"lemma": "cordial"}', type="function"):
    return {"id": call_id, "type": type, "function": {"name": name, "arguments": arguments}}


def _row(calls=(), responses=(), system=True):
    messages = []
    if system:
        messages.append({"role": "system", "content": "You are LexiForge."})
    for call in calls:
        messages.append({"role": "assistant", "content": None, "tool_calls": [call]})
    for call_id in responses:
        messages.append({"role": "tool", "content": "ok", "tool_call_id": call_id})
    return {"messages": messages}


def _write(tmp_path, rows):
    path = tmp_path / "lora.jsonl"
    path.write_text("".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8")
    return path


def _run(monkeypatch, capsys, path, expect):
    monkeypatch.setattr(sys, "argv", ["validate_lora_dataset.py", str(path), "--expect", str(expect)])
    validator.main()
    return capsys.readouterr().out


def test_valid_file_passes_with_matching_calls_and_responses(tmp_path, monkeypatch, capsys):
    rows = [
        _row(calls=[_call()], responses=["c1"]),
        _row(calls=[_call("c2", "find_rhymes", '{"word": "cordial"}'), _call("c3", "speak_word", '{"word": "cordial"}')], responses=["c2", "c3"]),
    ]
    out = _run(monkeypatch, capsys, _write(tmp_path, rows), 2)
    assert "validated 2 conversations, 3 tool calls, 3 matching tool responses" in out
    assert "OK: 100% valid JSON and matching tool_call_ids" in out


def test_invalid_json_line_reports_its_line_number(tmp_path, monkeypatch):
    path = tmp_path / "lora.jsonl"
    path.write_text('{"messages": [{"role": "system"}]}\n{"messages": [\n', encoding="utf-8")
    monkeypatch.setattr(sys, "argv", ["validate_lora_dataset.py", str(path), "--expect", "1"])
    with pytest.raises(SystemExit, match="line 2: invalid JSON"):
        validator.main()


def test_missing_system_message(tmp_path, monkeypatch):
    for messages in ([{"role": "user", "content": "hi"}], []):
        path = _write(tmp_path, [{"messages": messages}])
        monkeypatch.setattr(sys, "argv", ["validate_lora_dataset.py", str(path), "--expect", "1"])
        with pytest.raises(SystemExit, match="line 1: missing system message"):
            validator.main()


def test_bad_tool_call_type(tmp_path, monkeypatch):
    path = _write(tmp_path, [_row(calls=[_call(type="weird")], responses=["c1"])])
    monkeypatch.setattr(sys, "argv", ["validate_lora_dataset.py", str(path), "--expect", "1"])
    with pytest.raises(SystemExit, match="line 1: bad tool call type"):
        validator.main()


def test_unknown_tool_name(tmp_path, monkeypatch):
    path = _write(tmp_path, [_row(calls=[_call(name="bogus_tool")], responses=["c1"])])
    monkeypatch.setattr(sys, "argv", ["validate_lora_dataset.py", str(path), "--expect", "1"])
    with pytest.raises(SystemExit, match="line 1: unknown tool 'bogus_tool'"):
        validator.main()


def test_tool_call_without_id(tmp_path, monkeypatch):
    call = _call()
    del call["id"]
    path = _write(tmp_path, [_row(calls=[call], responses=[])])
    monkeypatch.setattr(sys, "argv", ["validate_lora_dataset.py", str(path), "--expect", "1"])
    with pytest.raises(SystemExit, match="line 1: tool call without id"):
        validator.main()


def test_malformed_arguments_json_raises_decode_error_not_system_exit(tmp_path, monkeypatch):
    # Pinned as-is: unlike every other branch, a malformed `arguments`
    # string lets json.loads raise JSONDecodeError instead of the clean
    # "line N: ..." SystemExit. A validator that tracebacks on one bad
    # row is a follow-up to normalize, not a behavior this PR changes.
    path = _write(tmp_path, [_row(calls=[_call(arguments="{not json")], responses=["c1"])])
    monkeypatch.setattr(sys, "argv", ["validate_lora_dataset.py", str(path), "--expect", "1"])
    with pytest.raises(json.JSONDecodeError):
        validator.main()


def test_orphan_tool_response(tmp_path, monkeypatch):
    path = _write(tmp_path, [_row(calls=[_call()], responses=["someone-else"])])
    monkeypatch.setattr(sys, "argv", ["validate_lora_dataset.py", str(path), "--expect", "1"])
    with pytest.raises(SystemExit, match="line 1: orphan tool response"):
        validator.main()


def test_calls_without_matching_responses(tmp_path, monkeypatch):
    path = _write(tmp_path, [_row(calls=[_call(), _call("c2")], responses=["c1"])])
    monkeypatch.setattr(sys, "argv", ["validate_lora_dataset.py", str(path), "--expect", "1"])
    with pytest.raises(SystemExit, match="line 1: 2 calls but 1 responses"):
        validator.main()


def test_count_mismatch_against_expect(tmp_path, monkeypatch):
    path = _write(tmp_path, [_row(calls=[_call()], responses=["c1"])])
    monkeypatch.setattr(sys, "argv", ["validate_lora_dataset.py", str(path), "--expect", "2"])
    with pytest.raises(SystemExit, match="expected 2 conversations, got 1"):
        validator.main()
