# sqlite-vec spike tooling

Harness for the KG D1 sqlite-vec spike (grill decision 14, 12 Dec 2026):
link `vec0`, 16 KB-proof it, a tiny embedding bake-off, and an RRF
prototype over a lexicon sample. Results and the go/no-go live in
`docs/decisions/sqlite-vec-spike-results.md`.

## `build_vec0.py`

Builds `libvec0.so` for Android arm64 from pinned sources with the
project's NDK and writes it to `android/app/src/debug/jniLibs/arm64-v8a/`
(debug-only: the spike ships nothing in release).

Pinned inputs, verified by SHA-256:

| Input | URL | SHA-256 |
|---|---|---|
| sqlite-vec v0.1.9 amalgamation | `.../sqlite-vec-0.1.9-amalgamation.zip` | `b87cdda12112657ba5ab8842f0088a4090982eaf41f22b2bd6d495b81765a8c9` |
| SQLite 3.51.0 amalgamation (headers) | `https://www.sqlite.org/2025/sqlite-amalgamation-3510000.zip` | `1caf7116f2910600d04473ad69d37ec538fa62fa36adccd37b5e0e43647c98be` |

Why rebuild: the official sqlite-vec Android aarch64 prebuilt has 4 KB
LOAD alignment (`0x1000 < 0x4000`) and fails the 16 KB gate. The
`-Wl,-z,max-page-size=16384` rebuild passes, and the assembled debug APK
passes `scripts/check_16kb.py` with it included.

Loading in the app's SQLite (androidx.sqlite `BundledSQLiteDriver`):

```kotlin
val driver = BundledSQLiteDriver()
driver.addExtension("${context.applicationInfo.sourceDir}!/lib/arm64-v8a/libvec0.so", "sqlite3_vec_init")
```

- The APK path with `!/` is required: `addExtension` hands the name to
  `dlopen`, and with `extractNativeLibs=false` the library only exists
  inside the APK.
- The entry point must be named: the default derivation from
  `libvec0.so` looks for `sqlite3_vec0_init`, but sqlite-vec exports
  `sqlite3_vec_init`.

The on-device proof is `android/app/src/androidTest/java/com/sovereign/lexiforge/SqliteVecSpikeTest.kt`.

## `build_sample.py` + `rrf_prototype.py`

Host-side bake-off. `build_sample.py` pulls the installed lexicon from a
device (`adb exec-out run-as com.sovereign.lexiforge cat files/lexicon.db`)
and builds a labeled sample: 1500 query words with definitions and up to
3 SYN partners each (4,623-word corpus, 3,340 pairs; seed 612).
`rrf_prototype.py` embeds the corpus with each candidate model, stores the
vectors in a real `vec0` table (Python `sqlite-vec`), ranks with FTS5
(bm25) and KNN, fuses with RRF (k=60), and reports Recall@5 / MRR@10 for
FTS-only, vector-only and RRF.

Requires: `pip install sqlite-vec fastembed`.

## Licensing

sqlite-vec is dual-licensed MIT OR Apache-2.0; both texts are next to this
README (`LICENSE-MIT`, `LICENSE-APACHE`).
