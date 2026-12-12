# sqlite-vec spike results (KG D1)

**Status: SPIKE RESULTS (12 Dec 2026).** Grill decision 14 asked for:
link `vec0.so`, 16 KB-proof it, a tiny embedding bake-off, and an RRF
prototype over a sample. Full adoption stays gated on these results.

## 1. Link + 16 KB proof (device, BLU B160V)

- The official sqlite-vec v0.1.9 Android aarch64 prebuilt **fails** the
  16 KB gate: every LOAD segment is `0x1000`-aligned. Not usable.
- Rebuilt from the pinned v0.1.9 amalgamation with NDK r27 and
  `-Wl,-z,max-page-size=16384`: **passes** (`scripts/check_16kb.py`).
  The assembled debug APK (11 `.so` files) also passes the gate.
- `androidx.sqlite` 2.6.2 `BundledSQLiteDriver` loads it on-device in the
  app's own SQLite: `SqliteVecSpikeTest` (BLU, arm64) creates a `vec0`
  table, inserts vectors, and the KNN `MATCH ... ORDER BY distance`
  returns the exact match first (distance ~0), the near neighbour
  second, and respects `LIMIT`. Loading needs the in-APK path
  (`…/base.apk!/lib/arm64-v8a/libvec0.so`) and the explicit entry point
  `sqlite3_vec_init`; see `scripts/sqlite_vec_spike/README.md`.
- Reproducible build: `scripts/sqlite_vec_spike/build_vec0.py` (pinned
  SHA-256 for both inputs).

## 2. Embedding bake-off + RRF prototype

Sample from the installed full lexicon (`933,629` words, pulled from the
Moto G): 1,500 query words that have a definition and SYN partners;
corpus = queries + up to 3 SYN partners each = 4,623 words, 3,340 pairs
(seed 612). Task: given a word's definition, retrieve its SYN partners.
Metrics over all 1,500 queries, query word excluded from results.
FTS5 = bm25 over OR-quoted tokens; vector = `vec0` KNN; RRF = k=60.

| Model | dims | FTS5 R@5 / MRR@10 | Vector R@5 / MRR@10 | RRF R@5 / MRR@10 |
|---|---|---|---|---|
| google/embeddinggemma-300m | 768 | 0.465 / 0.393 | 0.527 / 0.440 | 0.497 / 0.416 |
| google/embeddinggemma-300m | 256 (Matryoshka) | 0.465 / 0.393 | 0.507 / 0.425 | 0.501 / 0.415 |
| nomic-ai/nomic-embed-text-v1.5 | 768 | 0.465 / 0.393 | 0.532 / 0.445 | 0.519 / 0.429 |

Reading:
- The vector leg **does** beat FTS5 on this task (+6-7 R@5 points at
  768d, both models) - a semantic recall gap exists, but it is modest,
  not decisive.
- 256d Matryoshka truncation loses only ~2 R@5 points vs 768d: the
  cheap dimension is most of the quality.
- **Naive RRF (k=60, equal weights) did not beat vector-only** for any
  model - it sits between the two legs. Fusion needs tuning (k, weights)
  or should be dropped in favour of vector-only, if adoption happens.

## 3. Storage math (the constraint that decides the shape)

933,629 words, per vector:

| dims | float32 | int8 | binary |
|---|---|---|---|
| 768 | 2.87 GB | 717 MB | 90 MB |
| 256 | 956 MB | 239 MB | 30 MB |

The full lexicon DB is 869 MB today (cap 1.2 GB). 768d float32 is
infeasible on any phone; even 256d float32 is a second lexicon-sized file.
Only 256d int8 (239 MB) or binary (30 MB) fit a realistic budget, and
binary needs a rerank pass to recover recall.

Embedding cost: EmbeddingGemma-300m on a desktop CPU took 0.32 s/text for
6,123 texts. A phone is slower. Query-time embedding is mandatory for
semantic search (the query is free text), so an on-device embedding
runtime is a hard prerequisite - the app has none today (llama.cpp is
wired for generation only; a second GGUF embedding model plus an embed
JNI entry point is the natural fit, but it is product-size and
product-time, not a spike).

## 4. Verdict

- **vec0 as a component: GO.** Links in the app's SQLite on-device,
  16 KB-proofed from source, tiny (126 KB), MIT OR Apache-2.0.
- **Semantic reverse-search adoption: CONDITIONAL.** It needs, in order:
  (1) an on-device embedding runtime decision, (2) a quantized storage
  shape (256d int8 or binary + rerank), (3) a fusion decision (tuned RRF
  or vector-only), and (4) an
  `embedding_model`/`dims` db_meta lock so vectors and model can never
  drift. The measured recall gain alone does not justify the ~240 MB and
  the runtime cost.
- **What would flip it:** a demonstrated on-device miss rate in real
  reverse-search use, or a cheaper embedding runtime (binary vectors +
  rerank reaching 768d float recall).

## 5. Follow-ups (not part of this spike)

- Tune RRF (k, weights) or evaluate vector-only on the same sample.
- Evaluate binary quantization + float rerank for recall/size.
- Decide the embedding runtime (llama.cpp embed entry point with a GGUF
  embedding model is the least new machinery).
