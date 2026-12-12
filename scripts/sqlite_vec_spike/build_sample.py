"""Build a labeled reverse-search sample from the full lexicon: query words
with a definition + up to 3 SYN partners (also defined). Corpus = queries +
partners. Deterministic (seed 612)."""
import sqlite3, os, random

WORK = r'C:\Users\612co\AppData\Local\Temp\opencode\sqlite-vec-spike'
FULL = os.path.join(WORK, 'full-lexicon.db')
SAMPLE = os.path.join(WORK, 'sample-lexicon.db')
N_QUERIES = 1500
MAX_PARTNERS = 3

src = sqlite3.connect(FULL)
defs = {}
for wid, lemma, definition in src.execute(
    '''SELECT w.id, w.lemma, s.definition FROM words w JOIN senses s ON s.word_id = w.id
       WHERE s.definition IS NOT NULL AND length(s.definition) > 20 GROUP BY w.id'''
):
    defs[wid] = (lemma, definition)

partners = {}
for a, b in src.execute("SELECT src_word_id, dst_word_id FROM ontology_edges WHERE rel_type = 'SYN'"):
    if a in defs and b in defs and a != b:
        partners.setdefault(a, []).append(b)

candidates = sorted(partners)
random.Random(612).shuffle(candidates)
queries = []
corpus = set()
for q in candidates:
    if len(queries) >= N_QUERIES:
        break
    ps = sorted(set(partners[q]))[:MAX_PARTNERS]
    if not ps:
        continue
    queries.append((q, ps))
    corpus.add(q)
    corpus.update(ps)

if os.path.exists(SAMPLE):
    os.remove(SAMPLE)
dst = sqlite3.connect(SAMPLE)
dst.execute('CREATE TABLE sample (id INTEGER PRIMARY KEY, lemma TEXT, definition TEXT)')
dst.executemany('INSERT INTO sample VALUES (?,?,?)', [(i, defs[i][0], defs[i][1]) for i in sorted(corpus)])
dst.execute("CREATE VIRTUAL TABLE sample_fts USING fts5(lemma, definition, content='sample', content_rowid='id', tokenize='porter unicode61')")
dst.execute("INSERT INTO sample_fts(sample_fts) VALUES('rebuild')")
dst.execute('CREATE TABLE queries (id INTEGER PRIMARY KEY)')
dst.executemany('INSERT INTO queries VALUES (?)', [(q,) for q, _ in queries])
dst.execute('CREATE TABLE syn_pairs (src INTEGER, dst INTEGER)')
dst.executemany('INSERT INTO syn_pairs VALUES (?,?)', [(q, p) for q, ps in queries for p in ps])
dst.commit()
print('corpus rows:', len(corpus), 'queries:', len(queries), 'pairs:', sum(len(ps) for _, ps in queries))
dst.close()
src.close()
