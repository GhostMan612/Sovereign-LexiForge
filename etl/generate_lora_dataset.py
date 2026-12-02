#!/usr/bin/env python3
"""
Generates ChatML JSONL training pairs from lexicon.db to QLoRA fine-tune a
1.5B-3B on-board Sovereign LexiForge specialist model (tool-calling + grounded
2-sentence spoken etymology storytelling + rhyme selection).
"""
import argparse
import json
import random
import sqlite3
from pathlib import Path

SYSTEM_PROMPT = (
    "You are LexiForge, an offline-first linguistic and creative songwriting assistant. "
    "Always call tools against lexicon.db for definitions, rhymes, ontology, and etymology. "
    "Never invent roots or rhymes. Keep spoken replies to 1-3 vivid, natural sentences."
)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--db", type=Path, required=True)
    parser.add_argument("--out", type=Path, default=Path("lora_lexiforge_v1.jsonl"))
    parser.add_argument("--samples", type=int, default=20000)
    parser.add_argument("--seed", type=int, default=42)
    args = parser.parse_args()

    conn = sqlite3.connect(f"file:{args.db}?mode=ro", uri=True)
    cur = conn.cursor()

    rows = cur.execute(
        """SELECT w.id, w.lemma, w.syllable_count, w.etymology_summary, p.rhyme_key_tail
           FROM words w
           LEFT JOIN phonetics p ON p.word_id = w.id AND p.pron_variant = 0
           WHERE w.etymology_summary IS NOT NULL
           ORDER BY w.freq_rank ASC, w.id ASC
           LIMIT ?""",
        (args.samples,),
    ).fetchall()

    random.Random(args.seed).shuffle(rows)
    written = 0
    with open(args.out, "w", encoding="utf-8") as fh:
        for wid, lemma, syl, etym_summary, r_tail in rows:
            if written >= args.samples:
                break
            # Pattern A: Tool-calling + Spoken Etymology Synthesis.
            # Every tool_call has an id and a matching role="tool" response.
            etym_call_id = f"call_etym_{wid}"
            example_etym = {
                "messages": [
                    {"role": "system", "content": SYSTEM_PROMPT},
                    {"role": "user", "content": f"Where does the word '{lemma}' come from?"},
                    {
                        "role": "assistant",
                        "content": None,
                        "tool_calls": [{
                            "id": etym_call_id,
                            "type": "function",
                            "function": {
                                "name": "trace_etymology",
                                "arguments": json.dumps({"word": lemma}),
                            },
                        }],
                    },
                    {
                        "role": "tool",
                        "tool_call_id": etym_call_id,
                        "name": "trace_etymology",
                        "content": json.dumps({"word": lemma, "summary": etym_summary[:400]}),
                    },
                    {
                        "role": "assistant",
                        "content": f"'{lemma.capitalize()}' traces back through this lineage: {etym_summary[:220].strip()}",
                    },
                ]
            }
            fh.write(json.dumps(example_etym, ensure_ascii=False) + "\n")
            written += 1
            if written >= args.samples:
                break

            # Pattern B: Grounded Rhyme Tool-Call
            if r_tail:
                rhymes = [
                    r[0]
                    for r in cur.execute(
                        """SELECT DISTINCT w.lemma FROM phonetics p
                           JOIN words w ON w.id = p.word_id
                           WHERE p.rhyme_key_tail = ? AND w.lemma_lower != ?
                           ORDER BY w.freq_rank ASC LIMIT 6""",
                        (r_tail, lemma.lower()),
                    ).fetchall()
                ]
                if len(rhymes) >= 3:
                    rhyme_call_id = f"call_rhyme_{wid}"
                    pin_call_id = f"call_pin_{wid}"
                    example_rhyme = {
                        "messages": [
                            {"role": "system", "content": SYSTEM_PROMPT},
                            {"role": "user", "content": f"Give me strong rhymes for '{lemma}' and pin the top one."},
                            {
                                "role": "assistant",
                                "content": None,
                                "tool_calls": [
                                    {
                                        "id": rhyme_call_id,
                                        "type": "function",
                                        "function": {
                                            "name": "find_rhymes",
                                            "arguments": json.dumps({"word": lemma}),
                                        },
                                    },
                                    {
                                        "id": pin_call_id,
                                        "type": "function",
                                        "function": {
                                            "name": "pin_to_mindmap",
                                            "arguments": json.dumps({"word": rhymes[0], "branch_type": "rhyme"}),
                                        },
                                    },
                                ],
                            },
                            {
                                "role": "tool",
                                "tool_call_id": rhyme_call_id,
                                "name": "find_rhymes",
                                "content": json.dumps({"word": lemma, "rhymes": rhymes}),
                            },
                            {
                                "role": "tool",
                                "tool_call_id": pin_call_id,
                                "name": "pin_to_mindmap",
                                "content": json.dumps({"word": rhymes[0], "pinned": True}),
                            },
                            {
                                "role": "assistant",
                                "content": f"Strong rhymes for '{lemma}' include {', '.join(rhymes[:4])}. I pinned '{rhymes[0]}' to your mind map.",
                            },
                        ]
                    }
                    fh.write(json.dumps(example_rhyme, ensure_ascii=False) + "\n")
                    written += 1

    conn.close()
    print(f"Wrote {written} QLoRA training conversations to {args.out}")


if __name__ == "__main__":
    main()
