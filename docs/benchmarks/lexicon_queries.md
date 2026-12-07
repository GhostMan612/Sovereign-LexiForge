# Full Lexicon Query Evidence

> **Superseded build — read the table as evidence of the 2026-11-30 build only.** This capture predates the `pie_roots` backfill and the v0.2.0-alpha rebuild: the rebuilt full DB is **777,101,312 bytes** with **797 PIE roots** (SHA-256 `4ee76315e40c04def72213233299803b4bac46c6d72da6ca9cd0363c7c8caacd`, see `docs/releases/v0.2.0-alpha.md`), and the shipped slim re-queries at **797 `pie_roots`** / 175,679 words. Row counts and timings below describe the captured build, not the current release.

Captured 2026-12-02T00:18:15.851264+00:00 using the local full `etl/lexicon.db` (gitignored; not committed in-repo).

- Host: Windows 11, AMD64, Python 3.14.6, SQLite 3.50.4.
- Database size: 763,396,096 bytes.
- SHA-256: `9c4de5552035de85c9e75999718ae87bd4e99f4aee76d5ffe7d39f1009c4a0e6`.
- Metadata: `{'built_at': '2026-11-30T02:08:27.494086+00:00', 'schema_version': '2', 'word_count': '933629'}`.
- These are desktop SQLite timings, **not Android/FastPathRouter measurements**.
- One sequential pass; a fresh connection per probe, with uncontrolled OS/cache state. No cache flush or statistical latency guarantee.
- Rhyme/FTS queries can exceed 10 ms; the old sub-millisecond/sub-10-ms blanket claims are withdrawn.
- The harness skips rhyme/lineage queries when the word has no phonetics row (as for `petrichor` here). That absence is not a successful lineage timing measurement.
- Reverse search uses FTS5 `bm25(lexicon_fts)` + Zipf `freq_rank` ranking with Wiktionary/seed `SYN` expansion, matching `LexiconRepository.reverseSearch`.
- The earlier first observed `vigilant` run (concurrent with ETL tests) was 38.08 ms exact, 4,377.26 ms rhymes, 3.73 ms lineage, 15.35 ms FTS. It is not included in the sequential pass below.

## Row Counts

The logical schema contains **12 relations (11 tables + 1 FTS5 virtual table)**. FTS5 implementation shadow tables and SQLite internal tables are excluded.

| Relation | Rows |
| :--- | ---: |
| `words` | 933,629 |
| `senses` | 1,219,495 |
| `phonetics` | 129,958 |
| `ontology_edges` | 2,768,479 |
| `etymology_nodes` | 557,462 |
| `etymology_edges` | 145,061 |
| `pie_roots` | 0 |
| `morphemes` | 91,891 |
| `word_morphemes` | 559,621 |
| `doublet_pairs` | 19,033 |
| `db_meta` | 3 |
| `lexicon_fts` | 933,629 |

Etymology nodes need not have an incoming/outgoing edge: only explicit parsed ancestry links produce edges. Word-only nodes and disconnected ancestors therefore make node counts exceed edge counts. The 2026-11-30 build above has `pie_roots=0` because the English Kaikki dump contains no top-level `lang_code='ine-pro'` entries (only `ine-pro` ancestor nodes inside `etymology_templates`); `build_lexicon.py`'s `finalize_db()` now backfills `pie_roots` from glossed `ine-pro` `etymology_nodes` on future rebuilds.

## Commands & Actual Output

For each word below:

```sh
python etl/test_queries.py --db etl/lexicon.db --word <word>
```

### `vigilant`

```text
[  1.76 ms] Exact lookup 'vigilant' -> 1 rows
    (43734, 'vigilant', 'adj', '/ˈvɪd͡ʒɪlənt/', None, 3, '100')
[ 58.29 ms] Perfect + Slant rhymes for 'vigilant' -> 20 rows
    ('what-what', 2, 'SLANT')
    ('someone', 2, 'SLANT')
    ("doesn't", 2, 'SLANT')
    ('national', 3, 'SLANT')
    ('American', 4, 'SLANT')
[  3.29 ms] Recursive etymology lineage for 'vigilant' -> 2 rows
    (1, 'der', 'FR', 'vigilant', None)
    (2, 'der', 'Latin', 'vigilans', None)
[  3.75 ms] FTS5 reverse search ('smell of rain') -> 2 rows
    (24054, 'petrichor')
    (319921, 'onding')
```

### `melancholy`

```text
[  2.40 ms] Exact lookup 'melancholy' -> 2 rows
    (4076, 'melancholy', 'noun', '/ˈmɛlənkəli/', None, 4, '1020')
    (4077, 'melancholy', 'adj', '/ˈmɛlənkəli/', None, 4, '1020')
[ 26.67 ms] Perfect + Slant rhymes for 'melancholy' -> 20 rows
    ('party', 2, 'SLANT')
    ('body', 2, 'SLANT')
    ('Body', 2, 'SLANT')
    ('probably', 3, 'SLANT')
    ('sorry', 2, 'SLANT')
[  1.50 ms] Recursive etymology lineage for 'melancholy' -> 2 rows
    (1, 'inh', 'Middle English', 'malencolie', None)
    (2, 'der', 'Old French', 'melancolie', None)
[  3.90 ms] FTS5 reverse search ('smell of rain') -> 2 rows
    (24054, 'petrichor')
    (319921, 'onding')
```

### `petrichor`

```text
[  1.61 ms] Exact lookup 'petrichor' -> 1 rows
    (24054, 'petrichor', 'noun', '/ˈpɛt.ɹɪ.kə', None, None, None)
[  6.20 ms] FTS5 reverse search ('smell of rain') -> 2 rows
    (24054, 'petrichor')
    (319921, 'onding')
```

### `cordial`

```text
[  1.72 ms] Exact lookup 'cordial' -> 2 rows
    (33869, 'cordial', 'adj', '/ˈkɔː.di.əl/', None, 2, '10')
    (33870, 'cordial', 'noun', '/ˈkɔː.di.əl/', None, 2, '10')
[ 19.07 ms] Perfect + Slant rhymes for 'cordial' -> 20 rows
    ('Orgill', 2, 'PERFECT')
    ('important', 3, 'SLANT')
    ('often', 2, 'SLANT')
    ('performance', 3, 'SLANT')
    ('august', 2, 'SLANT')
[  0.77 ms] Recursive etymology lineage for 'cordial' -> 3 rows
    (1, 'inh', 'Middle English', 'cordial', None)
    (2, 'der', 'Old French', 'cordial', None)
    (3, 'der', 'LA-MED', 'cordiālis', None)
[  5.89 ms] FTS5 reverse search ('smell of rain') -> 2 rows
    (24054, 'petrichor')
    (319921, 'onding')
```

### `nostalgia`

```text
[  1.74 ms] Exact lookup 'nostalgia' -> 1 rows
    (33175, 'nostalgia', 'noun', '/nɒˈstæld͡ʒə/', None, 3, '010')
[ 39.62 ms] Perfect + Slant rhymes for 'nostalgia' -> 20 rows
    ('back-up', 2, 'SLANT')
    ('national', 3, 'SLANT')
    ('data', 2, 'SLANT')
    ('Data', 2, 'SLANT')
    ('example', 3, 'SLANT')
[  1.04 ms] Recursive etymology lineage for 'nostalgia' -> 2 rows
    (1, 'bor', 'LA-NEW', 'nostalgia', None)
    (2, 'der', 'Ancient Greek', 'νόστος', None)
[  5.41 ms] FTS5 reverse search ('smell of rain') -> 2 rows
    (24054, 'petrichor')
    (319921, 'onding')
```

## PF-2 re-baseline on the synthetic plan-gate fixture (2026-12-06)

> **Synthetic fixture, not the shipped asset.** The 30 Nov numbers above are
> superseded and describe a build that no longer exists; the numbers below
> describe the 3,000-word synthetic DB the PF-2 plan gate
> (`etl/test_query_plans.py`) runs against. They pin the *shape* of the
> harness (rhymes still slowest, FTS still the wide query), not device
> latency. A re-run against the current shipped slim on the build host is
> still owed — this section records the fixture baseline so that re-run has
> something to compare against, and so the gate's fixture is not mistaken
> for a production measurement.

- Host: Linux x86_64 VM, Python 3.12.3, SQLite 3.45.1.
- Database: synthetic fixture — 3,000 words, 3,000 phonetics rows, 3,000
  senses, 491 ontology edges, 513 etymology nodes, 411 etymology edges,
  99 doublet pairs, FTS5 repopulated, the 12 shipped indexes from
  `build_lexicon.LEXICON_INDEXES`, `ANALYZE` run. File 1,536,000 bytes,
  SHA-256 `557b015dd199530afcd8592d3ed3fb965f616fcae366b2bd29dd0f6190c7b14b`.
- Command: `python etl/test_queries.py --db <fixture> --word melancholy`
  (single sequential pass, same caveats as the 30 Nov capture: no warmup,
  no statistics, uncontrolled OS/cache state).

```text
[  0.55 ms] Exact lookup 'melancholy' -> 1 rows
    (1, 'melancholy', 'noun', '/x/', 'mel-an-chol-y', 4, '1020')
[  8.82 ms] Perfect + Slant rhymes for 'melancholy' -> 20 rows
    ('word0195', 2, 'PERFECT')
    ('word0292', 2, 'PERFECT')
    ('word0389', 2, 'PERFECT')
    ('word0486', 2, 'PERFECT')
    ('word0583', 2, 'PERFECT')
[  0.43 ms] Recursive etymology lineage for 'melancholy' -> 10 rows
    (1, 'der', 'Modern English', 'word0002', None)
    (2, 'der', 'Modern English', 'word0003', None)
    (3, 'der', 'Modern English', 'word0004', None)
    (4, 'der', 'Modern English', 'word0005', None)
    (5, 'der', 'Modern English', 'word0006', None)
[  3.29 ms] FTS5 reverse search ('smell of rain') -> 0 rows
```

- The FTS leg returns 0 rows here because the fixture's synthetic
  definitions contain "rain" but not "smell": the probe phrase needs both
  tokens. That is a fixture-content fact, not a query failure — the plan
  gate (`test_reverse_search_fts_scans_virtual_table_index`) asserts the
  FTS plan shape independently of the row count.
- `dbstat` on this fixture (`python etl/report_dbstat.py --db <fixture>`):
  FTS5 shadow tables hold 95 of 375 pages (25.3%). That share is a
  fixture number — the shipped slim's share is the one that sizes the
  external-content decision (KG-P11); run the tool against the slim after
  the next rebuild.
- No live-device measurement exists for any perf claim in this repo; nothing
  above is a Moto G number.
