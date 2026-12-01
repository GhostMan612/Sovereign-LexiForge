# Full Lexicon Query Evidence

Captured 2026-12-01T13:27:09.271129+00:00 using the local full `etl/lexicon.db`.

- Host: Windows 11, AMD64, Python 3.14.6, SQLite 3.50.4.
- Database size: 763,396,096 bytes.
- SHA-256: `9c4de5552035de85c9e75999718ae87bd4e99f4aee76d5ffe7d39f1009c4a0e6`.
- Metadata: `{'built_at': '2026-11-30T02:08:27.494086+00:00', 'schema_version': '2', 'word_count': '933629'}`.
- These are desktop SQLite timings, **not Android/FastPathRouter measurements**.
- One sequential pass; a fresh connection per probe, with uncontrolled OS/cache state. No cache flush or statistical latency guarantee.
- Rhyme/FTS queries can exceed 10 ms; the old sub-millisecond/sub-10-ms blanket claims are withdrawn.
- The harness skips rhyme/lineage queries when the word has no phonetics row (as for `petrichor` here). That absence is not a successful lineage timing measurement.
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

Etymology nodes need not have an incoming/outgoing edge: only explicit parsed ancestry links produce edges. Word-only nodes and disconnected ancestors therefore make node counts exceed edge counts.

## Commands & Actual Output

For each word below:

```sh
python etl/test_queries.py --db etl/lexicon.db --word <word>
```

### `vigilant`

```text
[  1.56 ms] Exact lookup 'vigilant' -> 1 rows
    (43734, 'vigilant', 'adj', '/ˈvɪd͡ʒɪlənt/', None, 3, '100')
[ 48.17 ms] Perfect + Slant rhymes for 'vigilant' -> 20 rows
    ('what-what', 2, 'SLANT')
    ('someone', 2, 'SLANT')
    ("doesn't", 2, 'SLANT')
    ('national', 3, 'SLANT')
    ('American', 4, 'SLANT')
[  0.81 ms] Recursive etymology lineage for 'vigilant' -> 2 rows
    (1, 'der', 'FR', 'vigilant', None)
    (2, 'der', 'Latin', 'vigilans', None)
[  1.49 ms] FTS5 reverse search ('smell of rain') -> 1 rows
    (319921, 'onding')
```

### `melancholy`

```text
[  1.23 ms] Exact lookup 'melancholy' -> 2 rows
    (4076, 'melancholy', 'noun', '/ˈmɛlənkəli/', None, 4, '1020')
    (4077, 'melancholy', 'adj', '/ˈmɛlənkəli/', None, 4, '1020')
[297.04 ms] Perfect + Slant rhymes for 'melancholy' -> 20 rows
    ('party', 2, 'SLANT')
    ('body', 2, 'SLANT')
    ('Body', 2, 'SLANT')
    ('probably', 3, 'SLANT')
    ('sorry', 2, 'SLANT')
[  1.89 ms] Recursive etymology lineage for 'melancholy' -> 2 rows
    (1, 'inh', 'Middle English', 'malencolie', None)
    (2, 'der', 'Old French', 'melancolie', None)
[  0.77 ms] FTS5 reverse search ('smell of rain') -> 1 rows
    (319921, 'onding')
```

### `petrichor`

```text
[  1.66 ms] Exact lookup 'petrichor' -> 1 rows
    (24054, 'petrichor', 'noun', '/ˈpɛt.ɹɪ.kə', None, None, None)
[  0.97 ms] FTS5 reverse search ('smell of rain') -> 1 rows
    (319921, 'onding')
```

### `cordial`

```text
[  1.18 ms] Exact lookup 'cordial' -> 2 rows
    (33869, 'cordial', 'adj', '/ˈkɔː.di.əl/', None, 2, '10')
    (33870, 'cordial', 'noun', '/ˈkɔː.di.əl/', None, 2, '10')
[169.83 ms] Perfect + Slant rhymes for 'cordial' -> 20 rows
    ('Orgill', 2, 'PERFECT')
    ('important', 3, 'SLANT')
    ('often', 2, 'SLANT')
    ('performance', 3, 'SLANT')
    ('august', 2, 'SLANT')
[  0.91 ms] Recursive etymology lineage for 'cordial' -> 3 rows
    (1, 'inh', 'Middle English', 'cordial', None)
    (2, 'der', 'Old French', 'cordial', None)
    (3, 'der', 'LA-MED', 'cordiālis', None)
[  1.60 ms] FTS5 reverse search ('smell of rain') -> 1 rows
    (319921, 'onding')
```

### `nostalgia`

```text
[  0.95 ms] Exact lookup 'nostalgia' -> 1 rows
    (33175, 'nostalgia', 'noun', '/nɒˈstæld͡ʒə/', None, 3, '010')
[225.85 ms] Perfect + Slant rhymes for 'nostalgia' -> 20 rows
    ('back-up', 2, 'SLANT')
    ('national', 3, 'SLANT')
    ('data', 2, 'SLANT')
    ('Data', 2, 'SLANT')
    ('example', 3, 'SLANT')
[  1.06 ms] Recursive etymology lineage for 'nostalgia' -> 2 rows
    (1, 'bor', 'LA-NEW', 'nostalgia', None)
    (2, 'der', 'Ancient Greek', 'νόστος', None)
[  2.15 ms] FTS5 reverse search ('smell of rain') -> 1 rows
    (319921, 'onding')
```
