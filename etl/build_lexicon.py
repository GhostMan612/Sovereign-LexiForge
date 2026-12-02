#!/usr/bin/env python3
"""
Sovereign LexiForge Offline ETL Compiler
Compiles Kaikki (English Wiktionary JSONL), CMUdict, and Open English WordNet
into a single read-only SQLite database (lexicon.db) with deep etymology layers.

Usage:
    python build_lexicon.py \
        --kaikki raw/kaikki.org-dictionary-English.jsonl.gz \
        --cmudict raw/cmudict.dict \
        --schema schema.sql \
        --out lexicon.db
"""
import argparse
import gzip
import json
import re
import sqlite3
import sys
from datetime import datetime, timezone
from pathlib import Path

VOWELS = {"AA", "AE", "AH", "AO", "AW", "AY", "EH", "ER", "EY", "IH", "IY", "OW", "OY", "UH", "UW"}
ETYM_TEMPLATES = {"inh", "inherited", "bor", "borrowed", "der", "derived", "cog", "cognate", "calque"}
MORPHEME_TEMPLATES = {"affix", "af", "prefix", "pre", "suffix", "suf", "confix", "compound", "com"}
REL_MAP = {"synonyms": "SYN", "antonyms": "ANT", "hypernyms": "HYPER", "hyponyms": "HYPO", "derived": "DERIVED"}

ERA_BY_LANG = {
    "en": "Modern English",
    "enm": "Middle English",
    "ang": "Old English",
    "fro": "Old French",
    "frm": "Middle French",
    "xno": "Anglo-Norman",
    "non": "Old Norse",
    "la": "Latin",
    "LL.": "Late Latin",
    "ML.": "Medieval Latin",
    "grc": "Ancient Greek",
    "gem-pro": "Proto-Germanic",
    "itc-pro": "Proto-Italic",
    "ine-pro": "Proto-Indo-European",
}


def parse_arpabet(phones: list[str]) -> dict | None:
    stripped = [re.sub(r"[012]$", "", p) for p in phones]
    vowel_indices = [i for i, p in enumerate(stripped) if p in VOWELS]
    if not vowel_indices:
        return None

    stress = "".join(
        re.findall(r"[012]", phones[i])[0] if phones[i][-1] in "012" else "0"
        for i in vowel_indices
    )
    primary_idx = next((i for i in reversed(vowel_indices) if phones[i].endswith("1")), vowel_indices[-1])
    tail_idx = next((i for i in reversed(vowel_indices) if phones[i][-1] in ("1", "2")), vowel_indices[-1])

    vowels_only = [stripped[i] for i in vowel_indices]
    onset = " ".join(stripped[: vowel_indices[0]])
    consonant_tail = " ".join(stripped[vowel_indices[-1] + 1 :])

    return {
        "arpabet": " ".join(phones),
        "syllable_count": len(vowel_indices),
        "stress_pattern": stress,
        "rhyme_key_primary": " ".join(stripped[primary_idx:]),
        "rhyme_key_tail": " ".join(stripped[tail_idx:]),
        "vowel_skeleton": " ".join(vowels_only),
        "tail_vowels": " ".join(vowels_only[-2:]),
        "consonant_tail": consonant_tail,
        "onset": onset,
    }


def get_or_create_etym_node(
    cur: sqlite3.Cursor,
    cache: dict,
    lang: str,
    lemma: str,
    gloss: str | None = None,
    word_id: int | None = None,
) -> int:
    key = (lang, lemma)
    if key in cache:
        return cache[key]
    era = ERA_BY_LANG.get(lang, lang.upper())
    cur.execute(
        "INSERT OR IGNORE INTO etymology_nodes (lang_code, era_label, lemma, gloss, word_id) VALUES (?, ?, ?, ?, ?)",
        (lang, era, lemma, gloss, word_id),
    )
    cur.execute("SELECT id FROM etymology_nodes WHERE lang_code = ? AND lemma = ?", (lang, lemma))
    node_id = cur.fetchone()[0]
    cache[key] = node_id
    return node_id


def get_or_create_morpheme(
    cur: sqlite3.Cursor,
    cache: dict,
    form: str,
    kind: str,
    origin_lang: str | None = None,
    meaning: str | None = None,
) -> int:
    key = (form, kind)
    if key in cache:
        return cache[key]
    cur.execute(
        "INSERT OR IGNORE INTO morphemes (form, kind, origin_lang, meaning) VALUES (?, ?, ?, ?)",
        (form, kind, origin_lang, meaning),
    )
    cur.execute("SELECT id FROM morphemes WHERE form = ? AND kind = ?", (form, kind))
    mid = cur.fetchone()[0]
    cache[key] = mid
    return mid


def ingest_kaikki(conn: sqlite3.Connection, kaikki_path: Path, freq_fn):
    cur = conn.cursor()
    lemma_to_ids: dict[str, list[int]] = {}
    deferred_wikt_edges: list[tuple[int, str, str]] = []
    deferred_doublets: list[tuple[int, str]] = []
    etym_cache: dict[tuple[str, str], int] = {}
    morpheme_cache: dict[tuple[str, str], int] = {}

    opener = gzip.open if kaikki_path.suffix == ".gz" else open
    with opener(kaikki_path, "rt", encoding="utf-8") as fh:
        for line in fh:
            entry = json.loads(line)
            lang_code = entry.get("lang_code")

            # Capture PIE reconstruction entries for the PIE Root Atlas
            if lang_code == "ine-pro":
                root_lemma = (entry.get("word") or "").strip()
                senses = entry.get("senses") or []
                gloss = senses[0]["glosses"][0] if senses and senses[0].get("glosses") else None
                if root_lemma and gloss:
                    if not root_lemma.startswith("*"):
                        root_lemma = f"*{root_lemma}"
                    enode = get_or_create_etym_node(cur, etym_cache, "ine-pro", root_lemma, gloss=gloss)
                    cur.execute(
                        "INSERT OR IGNORE INTO pie_roots (root_lemma, core_meaning, notes, etym_node_id) VALUES (?, ?, ?, ?)",
                        (root_lemma, gloss, entry.get("etymology_text"), enode),
                    )
                continue

            if lang_code != "en":
                continue

            lemma = (entry.get("word") or "").strip()
            pos = (entry.get("pos") or "other").strip().lower()
            if not lemma or len(lemma) > 45:
                continue

            senses = entry.get("senses") or []
            real_senses = [s for s in senses if not s.get("form_of") and s.get("glosses")]
            if not real_senses:
                continue

            ipa = next((s.get("ipa") for s in (entry.get("sounds") or []) if s.get("ipa")), None)
            hyphenation = entry.get("hyphenation") or []
            syllable_text = "·".join(hyphenation) if hyphenation else None
            etym_text = entry.get("etymology_text")
            freq_rank = freq_fn(lemma.lower())

            cur.execute(
                """INSERT OR IGNORE INTO words
                   (lemma, lemma_lower, pos, ipa, syllable_text, freq_rank, etymology_summary)
                   VALUES (?, ?, ?, ?, ?, ?, ?)""",
                (lemma, lemma.lower(), pos, ipa, syllable_text, freq_rank, etym_text),
            )
            cur.execute("SELECT id FROM words WHERE lemma_lower = ? AND pos = ?", (lemma.lower(), pos))
            word_id = cur.fetchone()[0]
            lemma_to_ids.setdefault(lemma.lower(), []).append(word_id)

            for idx, s in enumerate(real_senses[:8]):
                definition = s["glosses"][0]
                tags = "|".join(s.get("tags") or []) or None
                example = (s.get("examples") or [{}])[0].get("text")
                cur.execute(
                    "INSERT INTO senses (word_id, sense_order, definition, tags, example) VALUES (?, ?, ?, ?, ?)",
                    (word_id, idx, definition, tags, example),
                )

            for field, rel_type in REL_MAP.items():
                for item in entry.get(field) or []:
                    target = (item.get("word") or "").strip().lower()
                    if target:
                        deferred_wikt_edges.append((word_id, target, rel_type))

            templates = entry.get("etymology_templates") or []
            if templates:
                child_node = get_or_create_etym_node(cur, etym_cache, "en", lemma.lower(), word_id=word_id)
                prev_node = child_node
                first_era = None

                for tmpl in templates:
                    name = (tmpl.get("name") or "").lower()
                    args = tmpl.get("args") or {}

                    if name == "doublet":
                        for k, v in args.items():
                            if k.isdigit() and int(k) >= 2 and v:
                                deferred_doublets.append((word_id, v.strip().lower()))
                        continue

                    if name in MORPHEME_TEMPLATES:
                        pos_idx = 0
                        for k in ("2", "3", "4"):
                            part = (args.get(k) or "").strip()
                            if not part:
                                continue
                            kind = "prefix" if part.endswith("-") else ("suffix" if part.startswith("-") else "root")
                            mid = get_or_create_morpheme(cur, morpheme_cache, part, kind, origin_lang=args.get("1"))
                            cur.execute(
                                "INSERT OR IGNORE INTO word_morphemes (word_id, morpheme_id, position) VALUES (?, ?, ?)",
                                (word_id, mid, pos_idx),
                            )
                            pos_idx += 1
                        continue

                    if name in ETYM_TEMPLATES:
                        src_lang = args.get("2")
                        src_lemma = args.get("3") or args.get("alt")
                        gloss = args.get("4") or args.get("t")
                        if not src_lang or not src_lemma or src_lemma == "-":
                            continue
                        if not first_era and src_lang in ERA_BY_LANG:
                            first_era = ERA_BY_LANG[src_lang]
                        parent_node = get_or_create_etym_node(cur, etym_cache, src_lang, src_lemma, gloss=gloss)
                        rel_code = "calque" if name == "calque" else name[:3]
                        anchor = child_node if rel_code == "cog" else prev_node
                        if anchor != parent_node:
                            cur.execute(
                                "INSERT OR IGNORE INTO etymology_edges (child_id, parent_id, rel_type) VALUES (?, ?, ?)",
                                (anchor, parent_node, rel_code),
                            )
                            if rel_code != "cog":
                                prev_node = parent_node

                if first_era:
                    cur.execute("UPDATE words SET first_era = ? WHERE id = ?", (first_era, word_id))

    for src_id, target_lemma, rel_type in deferred_wikt_edges:
        for dst_id in lemma_to_ids.get(target_lemma, []):
            if src_id != dst_id:
                cur.execute(
                    "INSERT OR IGNORE INTO ontology_edges (src_word_id, dst_word_id, rel_type, source) VALUES (?, ?, ?, 'wikt')",
                    (src_id, dst_id, rel_type),
                )

    for src_id, target_lemma in deferred_doublets:
        for dst_id in lemma_to_ids.get(target_lemma, []):
            if src_id != dst_id:
                a, b = (src_id, dst_id) if src_id < dst_id else (dst_id, src_id)
                cur.execute("INSERT OR IGNORE INTO doublet_pairs (word_id_a, word_id_b) VALUES (?, ?)", (a, b))

    conn.commit()
    return lemma_to_ids


def ingest_cmudict(conn: sqlite3.Connection, cmu_path: Path, lemma_to_ids: dict[str, list[int]]):
    cur = conn.cursor()
    variant_counts: dict[str, int] = {}

    with open(cmu_path, "r", encoding="utf-8", errors="ignore") as fh:
        for line in fh:
            line = line.strip()
            if not line or line.startswith(";;;"):
                continue
            line = line.split("#", 1)[0].strip()
            parts = line.split()
            if len(parts) < 2:
                continue
            raw_word, phones = parts[0], parts[1:]
            clean_word = re.sub(r"\(\d+\)$", "", raw_word).lower()

            word_ids = lemma_to_ids.get(clean_word)
            if not word_ids:
                continue

            parsed = parse_arpabet(phones)
            if not parsed:
                continue

            variant = variant_counts.get(clean_word, 0)
            variant_counts[clean_word] = variant + 1

            for wid in word_ids:
                cur.execute(
                    """INSERT INTO phonetics
                       (word_id, pron_variant, arpabet, rhyme_key_primary, rhyme_key_tail,
                        vowel_skeleton, tail_vowels, consonant_tail, onset)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    (
                        wid, variant, parsed["arpabet"], parsed["rhyme_key_primary"],
                        parsed["rhyme_key_tail"], parsed["vowel_skeleton"],
                        parsed["tail_vowels"], parsed["consonant_tail"], parsed["onset"],
                    ),
                )
                if variant == 0:
                    cur.execute(
                        "UPDATE words SET syllable_count = ?, stress_pattern = ? WHERE id = ?",
                        (parsed["syllable_count"], parsed["stress_pattern"], wid),
                    )
    conn.commit()


def ingest_oewn(conn: sqlite3.Connection, lemma_to_ids: dict[str, list[int]]):
    import wn

    cur = conn.cursor()
    en = wn.Wordnet("oewn:2024")
    for synset in en.synsets():
        ids = [wid for lem in synset.lemmas() for wid in lemma_to_ids.get(lem.lower(), [])]
        for a in ids:
            for b in ids:
                if a != b:
                    cur.execute("INSERT OR IGNORE INTO ontology_edges VALUES (?, ?, 'SYN', 'oewn')", (a, b))

        for rel_name, rel_code in [("hypernyms", "HYPER"), ("hyponyms", "HYPO"), ("meronyms", "MERO")]:
            for target_syn in getattr(synset, rel_name)():
                target_ids = [wid for lem in target_syn.lemmas() for wid in lemma_to_ids.get(lem.lower(), [])]
                for a in ids:
                    for b in target_ids:
                        if a != b:
                            cur.execute(
                                "INSERT OR IGNORE INTO ontology_edges VALUES (?, ?, ?, 'oewn')",
                                (a, b, rel_code),
                            )

        for sense in synset.senses():
            src_ids = lemma_to_ids.get(sense.word().lemma().lower(), [])
            for ant_sense in sense.get_related("antonym"):
                dst_ids = lemma_to_ids.get(ant_sense.word().lemma().lower(), [])
                for a in src_ids:
                    for b in dst_ids:
                        if a != b:
                            cur.execute("INSERT OR IGNORE INTO ontology_edges VALUES (?, ?, 'ANT', 'oewn')", (a, b))
    conn.commit()


def apply_mobile_slim(
    conn: sqlite3.Connection,
    top_ranked: int = 80_000,
    extra_words: tuple[str, ...] = (),
) -> None:
    """Keep the top `top_ranked` words, every CMU phonetic word and explicit extras.
    No neighbour expansion is performed; edges touching removed words are dropped.
    PIE roots, morphemes and etymology nodes survive.
    Rank-based rather than a fixed cutoff because wordfreq's Zipf scale maps
    to 0..80,000 in this build."""
    cur = conn.cursor()
    cur.execute("DROP TABLE IF EXISTS slim_keep")
    cur.execute("CREATE TEMP TABLE slim_keep (id INTEGER PRIMARY KEY)")
    cur.execute(
        "INSERT OR IGNORE INTO slim_keep (id) SELECT id FROM (SELECT id FROM words ORDER BY freq_rank ASC LIMIT ?)",
        (top_ranked,),
    )
    cur.execute("INSERT OR IGNORE INTO slim_keep (id) SELECT DISTINCT word_id FROM phonetics")
    for word in extra_words:
        cur.execute(
            "INSERT OR IGNORE INTO slim_keep (id) SELECT id FROM words WHERE lemma_lower = ?",
            (word.lower(),),
        )

    all_ids = {row[0] for row in cur.execute("SELECT id FROM words")}
    keep = {row[0] for row in cur.execute("SELECT id FROM slim_keep")}
    remove = all_ids - keep
    if not remove:
        return

    cur.execute("CREATE TEMP TABLE slim_remove (id INTEGER PRIMARY KEY)")
    cur.executemany("INSERT INTO slim_remove (id) VALUES (?)", [(wid,) for wid in remove])
    for table in ("senses", "phonetics", "word_morphemes", "lexicon_fts"):
        cur.execute(f"DELETE FROM {table} WHERE word_id IN (SELECT id FROM slim_remove)")
    cur.execute("DELETE FROM doublet_pairs WHERE word_id_a IN (SELECT id FROM slim_remove) OR word_id_b IN (SELECT id FROM slim_remove)")
    cur.execute("DELETE FROM ontology_edges WHERE src_word_id IN (SELECT id FROM slim_remove) OR dst_word_id IN (SELECT id FROM slim_remove)")
    # Keep ancient nodes for lineage, but detach them from dropped modern words.
    cur.execute("UPDATE etymology_nodes SET word_id = NULL WHERE word_id IN (SELECT id FROM slim_remove)")
    cur.execute("DELETE FROM words WHERE id IN (SELECT id FROM slim_remove)")
    cur.execute("DROP TABLE slim_remove")
    conn.commit()
    print(f"mobile-slim: kept {len(keep):,} of {len(all_ids):,} words (dropped {len(remove):,})")


def finalize_db(conn: sqlite3.Connection):
    cur = conn.cursor()
    # Backfill PIE Root Atlas from glossed Proto-Indo-European ancestor nodes extracted
    # from English Wiktionary etymology templates (English Kaikki has no top-level ine-pro entries).
    cur.execute("""
        INSERT OR IGNORE INTO pie_roots (root_lemma, core_meaning, etym_node_id)
        SELECT
            CASE WHEN lemma LIKE '*%' THEN lemma ELSE '*' || lemma END,
            TRIM(gloss),
            id
        FROM etymology_nodes
        WHERE lang_code = 'ine-pro' AND gloss IS NOT NULL AND TRIM(gloss) != ''
    """)
    cur.execute("DELETE FROM lexicon_fts")
    cur.execute("""
        INSERT INTO lexicon_fts (word_id, lemma, definitions)
        SELECT w.id, w.lemma, GROUP_CONCAT(s.definition, ' | ')
        FROM words w
        JOIN senses s ON s.word_id = w.id
        GROUP BY w.id
    """)

    indexes = [
        "CREATE INDEX IF NOT EXISTS idx_words_lemma ON words(lemma_lower, freq_rank)",
        "CREATE INDEX IF NOT EXISTS idx_senses_word ON senses(word_id, sense_order)",
        "CREATE INDEX IF NOT EXISTS idx_phon_word ON phonetics(word_id)",
        "CREATE INDEX IF NOT EXISTS idx_phon_rhyme_pri ON phonetics(rhyme_key_primary)",
        "CREATE INDEX IF NOT EXISTS idx_phon_rhyme_tail ON phonetics(rhyme_key_tail)",
        "CREATE INDEX IF NOT EXISTS idx_phon_slant ON phonetics(tail_vowels)",
        "CREATE INDEX IF NOT EXISTS idx_phon_onset ON phonetics(onset)",
        "CREATE INDEX IF NOT EXISTS idx_onto_src ON ontology_edges(src_word_id, rel_type)",
        "CREATE INDEX IF NOT EXISTS idx_etym_child ON etymology_edges(child_id)",
        "CREATE INDEX IF NOT EXISTS idx_etym_parent ON etymology_edges(parent_id)",
        "CREATE INDEX IF NOT EXISTS idx_etym_word ON etymology_nodes(word_id)",
        "CREATE INDEX IF NOT EXISTS idx_word_morph ON word_morphemes(word_id, position)",
    ]
    for ddl in indexes:
        cur.execute(ddl)

    word_count = cur.execute("SELECT COUNT(*) FROM words").fetchone()[0]
    cur.execute("INSERT OR REPLACE INTO db_meta VALUES ('built_at', ?)", (datetime.now(timezone.utc).isoformat(),))
    cur.execute("INSERT OR REPLACE INTO db_meta VALUES ('schema_version', '2')")
    cur.execute("INSERT OR REPLACE INTO db_meta VALUES ('word_count', ?)", (str(word_count),))
    conn.commit()

    cur.execute("PRAGMA journal_mode = DELETE")
    cur.execute("ANALYZE")
    cur.execute("VACUUM")


def main():
    parser = argparse.ArgumentParser(description="Build Sovereign LexiForge lexicon.db")
    parser.add_argument("--kaikki", type=Path, required=True)
    parser.add_argument("--cmudict", type=Path, required=True)
    parser.add_argument("--schema", type=Path, default=Path("schema.sql"))
    parser.add_argument("--out", type=Path, default=Path("lexicon.db"))
    parser.add_argument("--skip-oewn", action="store_true", help="Skip Open English WordNet stage")
    parser.add_argument("--mobile-slim", action="store_true", help="Keep only active English lemmas + all grounded links")
    parser.add_argument("--keep-word", action="append", default=[], help="Extra lemma to retain in --mobile-slim (repeatable)")
    args = parser.parse_args()

    try:
        from wordfreq import zipf_frequency
        freq_fn = lambda w: int((8.0 - zipf_frequency(w, "en")) * 10000)
    except ImportError:
        print("warning: wordfreq is not installed; all freq_rank values will default to 999999", file=sys.stderr)
        freq_fn = lambda w: 999999

    if args.out.exists():
        args.out.unlink()

    conn = sqlite3.connect(args.out)
    conn.executescript("PRAGMA synchronous = OFF; PRAGMA journal_mode = MEMORY; PRAGMA temp_store = MEMORY;")
    conn.executescript(args.schema.read_text(encoding="utf-8"))

    lemma_to_ids = ingest_kaikki(conn, args.kaikki, freq_fn)
    ingest_cmudict(conn, args.cmudict, lemma_to_ids)
    if not args.skip_oewn:
        ingest_oewn(conn, lemma_to_ids)
    if args.mobile_slim:
        apply_mobile_slim(conn, extra_words=tuple(args.keep_word))
    finalize_db(conn)
    conn.close()
    print(f"Built {args.out} ({args.out.stat().st_size / (1024 * 1024):.1f} MB)")


if __name__ == "__main__":
    main()
