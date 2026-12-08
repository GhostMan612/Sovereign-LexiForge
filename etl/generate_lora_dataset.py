#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""
Generates ChatML JSONL training pairs from lexicon.db to QLoRA fine-tune a
1.5B-3B on-board Sovereign LexiForge specialist model (tool-calling + grounded
2-sentence spoken etymology storytelling + rhyme selection).

Tool contents mirror the exact runtime strings returned by
LexiconToolRegistry.kt, inside the uniform ToolResult envelope (MC-2):
every tool content is "ok: <payload>", "ok: empty — <sentence>" when the
lexicon has nothing, or "error: <tool>:<code> — <sentence>. Fix: <hint>."
-- plain compact strings, not JSON. trace_etymology returns
"ok: <chain> | summary: <summary>", find_rhymes returns
"ok: <comma-joined 'lemma (TIER)' items>" (MC-3: PERFECT / TAIL /
SLANT, most similar first), pin_to_mindmap returns "ok: pinned:<word>".
The bare lemma (before " (TIER)") is what pin_to_mindmap takes.
A capped payload carries a " | truncated: …" suffix. The earlier dataset
taught trace_etymology returning {"word","summary"} JSON, which the runtime
never returns -- the model could not ground its reply in the tool result.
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

# Etymology summary budget in the runtime tool results: 260 chars on LITE
# (the default deployed tier), 500 on BALANCED/PRO. The dataset uses the
# LITE budget so the trained shape fits the most constrained device.
ETYMOLOGY_BUDGET_CHARS = 260
DEFINITION_BUDGET_CHARS = 160
# MC-m4: senses shown by runtime lookup_word (first sense heads the
# payload, senses 2..SENSE_LIMIT number on) — the mirror queries the
# same senses so QLoRA data shows the runtime shape.
SENSE_LIMIT = 3

ETYMOLOGY_PROMPTS = [
    "Where does the word '{lemma}' come from?",
    "What's the root of '{lemma}'?",
    "What is the etymology of '{lemma}'?",
    "Where does '{lemma}' come from?",
    "What's the origin of '{lemma}'?",
]

RHYME_PROMPTS = [
    "Give me strong rhymes for '{lemma}' and pin the top one.",
    "What rhymes would go with '{lemma}'? Pin the best one.",
    "Find rhymes for '{lemma}' and pin the top one to my mind map.",
]

RHYME_PROMPTS_NO_PIN = [
    "What rhymes would go with '{lemma}'?",
    "Give me rhymes for '{lemma}'.",
    "What words rhyme with '{lemma}'?",
    "Find rhymes for '{lemma}'.",
]

COUSINS_PROMPTS = [
    "What words share a root with '{lemma}'?",
    "What other words come from the same root as '{lemma}'?",
    "Which words are related to '{lemma}' through its root?",
]

DEFINE_PROMPTS = [
    "What does '{lemma}' mean?",
    "Define '{lemma}'.",
    "What's the meaning of '{lemma}'?",
]


def lineage(cur, word_id):
    """Ancestor nodes from direct parent to deepest, depth <= 10.

    Python mirror of LexiconRepository.traceEtymology, following the first
    parent edge at each step (the Kotlin CTE follows all edges; the first
    parent is deterministic and sufficient for training data).
    Each item is (node_id, era_label, lemma, gloss).
    """
    row = cur.execute(
        "SELECT id FROM etymology_nodes WHERE word_id = ? LIMIT 1", (word_id,)
    ).fetchone()
    if not row:
        return []
    node_id = row[0]
    out = []
    seen = set()
    while node_id is not None and node_id not in seen and len(out) < 10:
        seen.add(node_id)
        parent = cur.execute(
            "SELECT parent_id FROM etymology_edges WHERE child_id = ? LIMIT 1",
            (node_id,),
        ).fetchone()
        if not parent:
            break
        parent_id = parent[0]
        prow = cur.execute(
            "SELECT era_label, lemma, gloss FROM etymology_nodes WHERE id = ?",
            (parent_id,),
        ).fetchone()
        if not prow:
            break
        out.append((parent_id, prow[0], prow[1], prow[2]))
        node_id = parent_id
    return out


def trace_chain(cur, word_id):
    """Runtime trace_etymology chain string: 'era:lemma(gloss) -> ...'."""
    return " -> ".join(
        f"{era}:{lemma}({gloss or ''})" for _, era, lemma, gloss in lineage(cur, word_id)
    )


def trace_etymology_result(cur, word, word_id, etym_summary):
    """Exact runtime trace_etymology string (chain + summary), enveloped.

    MC-6: the empty shape names the word, exactly as the runtime's
    okEmpty does ("no etymology found for '<word>' in the lexicon") —
    the mirror used to omit it, so a model trained on the dataset would
    learn an empty shape the runtime never returns.
    """
    chain = trace_chain(cur, word_id)
    summary = (etym_summary or "")[:ETYMOLOGY_BUDGET_CHARS].strip()
    truncated = len((etym_summary or "").strip()) > ETYMOLOGY_BUDGET_CHARS
    note = " | truncated: etymology shortened" if truncated else ""
    if chain and summary:
        return f"ok: {chain} | summary: {summary}{note}"
    if chain:
        return f"ok: {chain}"
    if summary:
        return f"ok: summary: {summary}{note}"
    return f"ok: empty — no etymology found for '{word}' in the lexicon"


def root_cousins(cur, word_id, limit=10):
    """Python mirror of LexiconToolRegistry.find_root_cousins: deepest
    ancestor, then all linked modern English words except the word itself."""
    chain = lineage(cur, word_id)
    if not chain:
        return []
    deepest = chain[-1][0]
    rows = cur.execute(
        """WITH RECURSIVE descendants(node_id, depth, path) AS (
               SELECT ?, 0, ',' || ? || ','
               UNION ALL
               SELECT e.child_id, d.depth + 1, d.path || e.child_id || ',' FROM etymology_edges e
               JOIN descendants d ON e.parent_id = d.node_id
               WHERE d.depth < 10 AND instr(d.path, ',' || e.child_id || ',') = 0
           )
           SELECT n.lemma FROM descendants d JOIN etymology_nodes n ON n.id = d.node_id
           JOIN words w ON w.id = n.word_id
           WHERE d.depth > 0 AND n.word_id IS NOT NULL
           ORDER BY d.depth ASC, n.lemma ASC""",
        (deepest, deepest),
    ).fetchall()
    word_lemma = cur.execute("SELECT lemma FROM words WHERE id = ?", (word_id,)).fetchone()
    seen = set()
    out = []
    for (lemma,) in rows:
        if word_lemma and lemma == word_lemma[0]:
            continue
        if lemma in seen:
            continue
        seen.add(lemma)
        out.append(lemma)
        if len(out) >= limit:
            break
    return out


def rhymes_for(cur, lemma, r_primary, r_tail, r_vowels):
    """Runtime find_rhymes result: up to 6 (lemma, tier) pairs, tiered
    PERFECT / TAIL / SLANT by the runtime rule (primary-key match / tail
    match / vowel-skeleton match), most similar first — tier, then
    lowercase, then frequency, as LexiconRepository.findRhymes ranks
    them. The tool content joins them as 'lemma (TIER)'; the bare lemma
    (first element) is what pin_to_mindmap takes."""
    if not (r_primary or r_tail or r_vowels):
        return []
    rows = cur.execute(
        """SELECT w.lemma AS lemma,
                  MIN(CASE WHEN p.rhyme_key_primary = ? THEN 1
                           WHEN p.rhyme_key_tail = ? THEN 2 ELSE 3 END) AS tier_num,
                  CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END AS is_upper,
                  MIN(w.freq_rank) AS freq_rank
           FROM phonetics p
           JOIN words w ON w.id = p.word_id
           WHERE (p.rhyme_key_primary = ? OR p.rhyme_key_tail = ? OR p.tail_vowels = ?)
             AND w.lemma_lower != ?
           GROUP BY w.lemma_lower
           ORDER BY tier_num ASC, is_upper ASC, freq_rank ASC
           LIMIT 6""",
        (r_primary, r_tail, r_primary, r_tail, r_vowels, lemma.lower()),
    ).fetchall()
    tiers = {1: "PERFECT", 2: "TAIL", 3: "SLANT"}
    return [(lemma_out, tiers[tier_num]) for lemma_out, tier_num, _, _ in rows]


def lookup_word_result(cur, wid, lemma, pos, syl, first_def, etym_summary):
    """Exact runtime lookup_word string (definition + etym + morph + doublets), enveloped.

    The runtime prints "syllables unknown" when the word has no CMU row;
    the mirror used to print "null" here -- fixed to match (MC-2 drive-by
    in the function already being rewritten; MC-6 pins the mirror).
    """
    notes = []
    first_def = first_def or ""
    definition = first_def[:DEFINITION_BUDGET_CHARS]
    if len(first_def) > DEFINITION_BUDGET_CHARS:
        notes.append("definition shortened")
    syl_text = "syllables unknown" if syl is None else f"{syl} syl"
    parts = [f"{lemma} ({pos}, {syl_text}): {definition}"]
    # MC-m4: the runtime returns up to SENSE_LIMIT senses (first sense as
    # the head definition, the rest numbered). The mirror queries the same
    # senses so QLoRA data shows the runtime shape; a single-sense word
    # is unchanged.
    sense_defs = [
        d[0]
        for d in cur.execute(
            "SELECT definition FROM senses WHERE word_id = ? ORDER BY sense_order ASC LIMIT ?",
            (wid, SENSE_LIMIT),
        ).fetchall()
    ]
    if len(sense_defs) > 1:
        parts.append(
            "senses: "
            + "; ".join(
                f"{i + 2}. {d[:DEFINITION_BUDGET_CHARS]}" for i, d in enumerate(sense_defs[1:])
            )
        )
        if any(len(d) > DEFINITION_BUDGET_CHARS for d in sense_defs[1:]):
            notes.append("sense shortened")
    sense_total = cur.execute(
        "SELECT COUNT(*) FROM senses WHERE word_id = ?", (wid,)
    ).fetchone()[0]
    if sense_total > SENSE_LIMIT:
        notes.append(f"showing {SENSE_LIMIT} of {sense_total} senses")
    raw_summary = (etym_summary or "").strip()
    summary = raw_summary[:ETYMOLOGY_BUDGET_CHARS]
    if len(raw_summary) > ETYMOLOGY_BUDGET_CHARS:
        notes.append("etymology shortened")
    if summary:
        parts.append(f"etym: {summary}")
    morphs = cur.execute(
        """SELECT m.form, m.kind FROM word_morphemes wm
           JOIN morphemes m ON m.id = wm.morpheme_id
           WHERE wm.word_id = ? ORDER BY wm.position LIMIT 6""",
        (wid,),
    ).fetchall()
    if morphs:
        parts.append("morph: " + ", ".join(f"{form} ({kind})" for form, kind in morphs))
    doublets = cur.execute(
        """SELECT w.lemma FROM doublet_pairs d
           JOIN words w ON w.id = CASE WHEN d.word_id_a = ? THEN d.word_id_b ELSE d.word_id_a END
           WHERE d.word_id_a = ? OR d.word_id_b = ?""",
        (wid, wid, wid),
    ).fetchall()
    if doublets:
        parts.append("doublets: " + ", ".join(d[0] for d in doublets[:4]))
    morph_total = cur.execute(
        "SELECT COUNT(*) FROM word_morphemes WHERE word_id = ?", (wid,)
    ).fetchone()[0]
    if morph_total > 6:
        notes.append(f"showing 6 of {morph_total} morphemes")
    if len(doublets) > 4:
        notes.append(f"showing 4 of {len(doublets)} doublets")
    if notes:
        parts.append("truncated: " + "; ".join(notes))
    return "ok: " + " | ".join(parts)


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
        """SELECT w.id, w.lemma, w.pos, w.syllable_count,
                  (SELECT s.definition FROM senses s WHERE s.word_id = w.id
                   ORDER BY s.sense_order ASC LIMIT 1) AS first_definition,
                  w.etymology_summary, p.rhyme_key_primary,
                  p.rhyme_key_tail, p.tail_vowels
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
        for row_idx, (wid, lemma, pos, syl, first_def, etym_summary, r_primary, r_tail, r_vowels) in enumerate(rows):
            if written >= args.samples:
                break
            if not (etym_summary or "").strip():
                continue
            # Pattern A: Tool-calling + Spoken Etymology Synthesis.
            # Every tool_call has an id and a matching role="tool" response.
            # The tool content is the exact runtime trace_etymology string,
            # so the assistant's reply quotes a summary that is actually in
            # the tool result (grounded), not one it invented.
            etym_call_id = f"call_etym_{wid}"
            example_etym = {
                "messages": [
                    {"role": "system", "content": SYSTEM_PROMPT},
                    {"role": "user", "content": ETYMOLOGY_PROMPTS[row_idx % len(ETYMOLOGY_PROMPTS)].format(lemma=lemma)},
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
                        "content": trace_etymology_result(cur, lemma, wid, etym_summary),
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

            # Second example per row, by priority: root cousins (every 5th
            # row with a chain), lookup_word (every 7th row), grounded rhyme
            # with pin (3+ rhymes), or refusal-avoidance rhyme (<3 rhymes).
            second = None
            if row_idx % 5 == 0:
                cousins = root_cousins(cur, wid)
                if cousins:
                    second = ("cousins", cousins)
            if second is None and row_idx % 7 == 0:
                second = ("define", None)
            if second is None:
                rhymes = rhymes_for(cur, lemma, r_primary, r_tail, r_vowels)
                second = ("rhyme", rhymes) if len(rhymes) >= 3 else ("rhyme_empty", rhymes)

            kind, payload = second
            if kind == "cousins":
                cousins = payload
                cousins_call_id = f"call_cousins_{wid}"
                example = {
                    "messages": [
                        {"role": "system", "content": SYSTEM_PROMPT},
                        {"role": "user", "content": COUSINS_PROMPTS[row_idx % len(COUSINS_PROMPTS)].format(lemma=lemma)},
                        {
                            "role": "assistant",
                            "content": None,
                            "tool_calls": [{
                                "id": cousins_call_id,
                                "type": "function",
                                "function": {
                                    "name": "find_root_cousins",
                                    "arguments": json.dumps({"word": lemma}),
                                },
                            }],
                        },
                        {
                            "role": "tool",
                            "tool_call_id": cousins_call_id,
                            "name": "find_root_cousins",
                            "content": "ok: " + ",".join(cousins),
                        },
                        {
                            "role": "assistant",
                            "content": f"Words sharing the root of '{lemma}' include {', '.join(cousins[:6])}.",
                        },
                    ]
                }
            elif kind == "define":
                define_call_id = f"call_define_{wid}"
                definition = (first_def or "")[:DEFINITION_BUDGET_CHARS]
                example = {
                    "messages": [
                        {"role": "system", "content": SYSTEM_PROMPT},
                        {"role": "user", "content": DEFINE_PROMPTS[row_idx % len(DEFINE_PROMPTS)].format(lemma=lemma)},
                        {
                            "role": "assistant",
                            "content": None,
                            "tool_calls": [{
                                "id": define_call_id,
                                "type": "function",
                                "function": {
                                    "name": "lookup_word",
                                    "arguments": json.dumps({"lemma": lemma}),
                                },
                            }],
                        },
                        {
                            "role": "tool",
                            "tool_call_id": define_call_id,
                            "name": "lookup_word",
                            "content": lookup_word_result(cur, wid, lemma, pos, syl, first_def, etym_summary),
                        },
                        {
                            "role": "assistant",
                            "content": f"'{lemma.capitalize()}': {definition}",
                        },
                    ]
                }
            elif kind == "rhyme":
                rhymes = payload
                rhyme_call_id = f"call_rhyme_{wid}"
                pin_call_id = f"call_pin_{wid}"
                example = {
                    "messages": [
                        {"role": "system", "content": SYSTEM_PROMPT},
                        {"role": "user", "content": RHYME_PROMPTS[row_idx % len(RHYME_PROMPTS)].format(lemma=lemma)},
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
                            "content": "ok: " + ",".join(f"{r_lemma} ({tier})" for r_lemma, tier in rhymes),
                        },
                        {
                            "role": "tool",
                            "tool_call_id": pin_call_id,
                            "name": "pin_to_mindmap",
                            "content": f"ok: pinned:{rhymes[0][0]}",
                        },
                        {
                            "role": "assistant",
                            "content": f"Strong rhymes for '{lemma}' include {', '.join(r_lemma for r_lemma, _ in rhymes[:4])}. I pinned '{rhymes[0][0]}' to your mind map.",
                        },
                    ]
                }
            else:  # rhyme_empty: refusal-avoidance. The assistant calls the
                # tool, reads the (empty or short) result, and reports it
                # honestly -- it never claims it cannot look up rhymes.
                rhymes = payload
                rhyme_call_id = f"call_rhyme_{wid}"
                if rhymes:
                    reply = f"Rhymes for '{lemma}' include {', '.join(r_lemma for r_lemma, _ in rhymes)}."
                else:
                    reply = f"I couldn't find rhymes for '{lemma}' in the lexicon."
                example = {
                    "messages": [
                        {"role": "system", "content": SYSTEM_PROMPT},
                        {"role": "user", "content": RHYME_PROMPTS_NO_PIN[row_idx % len(RHYME_PROMPTS_NO_PIN)].format(lemma=lemma)},
                        {
                            "role": "assistant",
                            "content": None,
                            "tool_calls": [{
                                "id": rhyme_call_id,
                                "type": "function",
                                "function": {
                                    "name": "find_rhymes",
                                    "arguments": json.dumps({"word": lemma}),
                                },
                            }],
                        },
                        {
                            "role": "tool",
                            "tool_call_id": rhyme_call_id,
                            "name": "find_rhymes",
                            "content": "ok: " + ",".join(f"{r_lemma} ({tier})" for r_lemma, tier in rhymes)
                            if rhymes
                            else f"ok: empty — no rhymes found for '{lemma}' in the lexicon",
                        },
                        {"role": "assistant", "content": reply},
                    ]
                }
            fh.write(json.dumps(example, ensure_ascii=False) + "\n")
            written += 1

    conn.close()
    print(f"Wrote {written} QLoRA training conversations to {args.out}")


if __name__ == "__main__":
    main()
