#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Validate the generated QLoRA JSONL: parseability, assistant tool calls,
matching tool responses, and tool names from the LexiForge registry."""
import argparse
import json
from pathlib import Path

TOOLS = {
    "lookup_word", "find_rhymes", "get_ontology", "trace_etymology",
    "get_etymology", "find_root_cousins",
    "reverse_search", "pin_to_mindmap", "speak_word", "open_word",
}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("path", type=Path, nargs="?", default=Path(__file__).with_name("lora_lexiforge_v1.jsonl"))
    parser.add_argument("--expect", type=int, default=20000)
    args = parser.parse_args()

    count = 0
    calls = responses = 0
    for line_no, line in enumerate(args.path.open(encoding="utf-8"), start=1):
        try:
            row = json.loads(line)
        except json.JSONDecodeError as error:
            raise SystemExit(f"line {line_no}: invalid JSON: {error}")
        messages = row.get("messages")
        if not messages or messages[0].get("role") != "system":
            raise SystemExit(f"line {line_no}: missing system message")

        call_ids = []
        row_calls = row_responses = 0
        for msg in messages:
            for call in msg.get("tool_calls") or []:
                calls += 1
                row_calls += 1
                if call.get("type") != "function":
                    raise SystemExit(f"line {line_no}: bad tool call type")
                name = (call.get("function") or {}).get("name")
                if name not in TOOLS:
                    raise SystemExit(f"line {line_no}: unknown tool {name!r}")
                if not call.get("id"):
                    raise SystemExit(f"line {line_no}: tool call without id")
                json.loads(call["function"]["arguments"])
                call_ids.append(call["id"])
            if msg.get("role") == "tool":
                responses += 1
                row_responses += 1
                if msg.get("tool_call_id") not in call_ids:
                    raise SystemExit(f"line {line_no}: orphan tool response")
        if row_responses != row_calls:
            raise SystemExit(f"line {line_no}: {row_calls} calls but {row_responses} responses")
        count += 1

    print(f"validated {count:,} conversations, {calls:,} tool calls, {responses:,} matching tool responses")
    if count != args.expect:
        raise SystemExit(f"expected {args.expect:,} conversations, got {count:,}")
    print("OK: 100% valid JSON and matching tool_call_ids")


if __name__ == "__main__":
    main()
