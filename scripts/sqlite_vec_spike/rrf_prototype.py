"""RRF prototype: FTS5 + sqlite-vec hybrid over the labeled sample.

For each candidate embedding model (and dimension, for Matryoshka models):
  - embed the corpus definitions and the query definitions
  - rank by FTS5 (bm25) and by vec0 KNN
  - fuse with Reciprocal Rank Fusion (k=60)
  - report Recall@5 and MRR@10 for FTS-only, vec-only, RRF
The query word itself is excluded from every result list.
"""
import sqlite3, struct, sys, time
import sqlite_vec
from fastembed import TextEmbedding

DB = r'C:\Users\612co\AppData\Local\Temp\opencode\sqlite-vec-spike\sample-lexicon.db'
TOP_K = 50
RRF_K = 60

MODELS = [
    ('google/embeddinggemma-300m', [768, 256]),
    ('nomic-ai/nomic-embed-text-v1.5', [768]),
]


def serialize(vec):
    return struct.pack(f'{len(vec)}f', *vec)


def normalize(v):
    n = sum(x * x for x in v) ** 0.5 or 1.0
    return [x / n for x in v]


def fts_query(definition):
    toks = [t.strip('.,;:!?()[]{}"\'-') for t in definition.lower().split()]
    toks = [t for t in toks if t and len(t) > 2]
    return ' OR '.join('"' + t.replace('"', '""') + '"' for t in toks)


con = sqlite3.connect(DB)
con.enable_load_extension(True)
sqlite_vec.load(con)
con.enable_load_extension(False)

corpus = con.execute('SELECT id, definition FROM sample').fetchall()
ids = [r[0] for r in corpus]
texts = [r[1] for r in corpus]
queries = [(q, con.execute('SELECT definition FROM sample WHERE id = ?', (q,)).fetchone()[0])
           for (q,) in con.execute('SELECT id FROM queries')]
pairs = {}
for a, b in con.execute('SELECT src, dst FROM syn_pairs'):
    pairs.setdefault(a, set()).add(b)
id_to_pos = {i: p for p, i in enumerate(ids)}
scoreable = [q for q, _ in queries if pairs.get(q)]
print(f'corpus={len(ids)} queries={len(queries)} scoreable={len(scoreable)}')


def run_model(name, dims_list):
    print(f'\n=== {name} ===', flush=True)
    t0 = time.time()
    model = TextEmbedding(model_name=name)
    corpus_vecs = [normalize(list(v)) for v in model.embed(texts, batch_size=64)]
    query_vecs = [normalize(list(v)) for v in model.embed([d for _, d in queries], batch_size=64)]
    print(f'embedded {len(texts)} docs + {len(queries)} queries in {time.time()-t0:.1f}s', flush=True)

    for dims in dims_list:
        tag = f'v{dims}'
        con.execute(f'DROP TABLE IF EXISTS vec_{tag}')
        con.execute(f'CREATE VIRTUAL TABLE vec_{tag} USING vec0(id integer primary key, embedding float[{dims}])')
        con.executemany(
            f'INSERT INTO vec_{tag}(id, embedding) VALUES (?, ?)',
            [(i, serialize(v[:dims])) for i, v in zip(ids, corpus_vecs)],
        )
        stats = {'fts': [0, 0.0], 'vec': [0, 0.0], 'rrf': [0, 0.0]}
        n = 0
        for (qid, _), qv in zip(queries, query_vecs):
            gold = pairs.get(qid)
            if not gold:
                continue
            n += 1
            gold_in_corpus = {id_to_pos[g] for g in gold if g in id_to_pos}
            fts_rows = con.execute(
                'SELECT rowid FROM sample_fts WHERE sample_fts MATCH ? ORDER BY rank LIMIT ?',
                (fts_query(con.execute('SELECT definition FROM sample WHERE id = ?', (qid,)).fetchone()[0]), TOP_K),
            ).fetchall()
            fts_list = [r[0] for r in fts_rows]
            vec_list = [r[0] for r in con.execute(
                f'SELECT id FROM vec_{tag} WHERE embedding MATCH ? ORDER BY distance LIMIT ?',
                (serialize(qv[:dims]), TOP_K),
            ).fetchall()]
            # exclude the query word itself
            fts_list = [i for i in fts_list if i != qid]
            vec_list = [i for i in vec_list if i != qid]
            rrf = {}
            for lst in (fts_list, vec_list):
                for rank, doc in enumerate(lst, 1):
                    rrf[doc] = rrf.get(doc, 0.0) + 1.0 / (RRF_K + rank)
            rrf_list = [d for d, _ in sorted(rrf.items(), key=lambda kv: -kv[1])]
            for key, lst in (('fts', fts_list), ('vec', vec_list), ('rrf', rrf_list)):
                positions = [id_to_pos[d] for d in lst if d in id_to_pos]
                hit = next((r for r, p in enumerate(positions, 1) if p in gold_in_corpus), None)
                if hit is not None and hit <= 5:
                    stats[key][0] += 1
                if hit is not None and hit <= 10:
                    stats[key][1] += 1.0 / hit
        print(f'dims={dims:4d} n={n}  ' + '  '.join(
            f'{k}: R@5={v[0]/n:.3f} MRR@10={v[1]/n:.3f}' for k, v in stats.items()), flush=True)

for name, dims in MODELS:
    run_model(name, dims)

con.close()
