# D3 — Studio Room migration infra (K6): decision spec

**Status:** decision requested from Glenn. Nothing in this file settles
anything — it lays out the options, the evidence, and a recommendation.
The build half (SQ-P5 / K6-P6) does not start until Glenn picks an option.

## Finding

K6 (Kotlin-Android audit) + SQ-m12 (SQL/SQLite audit): the Studio Room DB
— the only Room DB in the app, holding all user-created data — has zero
migration infrastructure.

Verified at main `af315c4` (`StudioDatabase.kt:8–24`):

- `@Database(entities = [MindMapEntity, MapNodeEntity, MapEdgeEntity,
  LyricLineEntity], version = 1, exportSchema = false)`, built with plain
  `Room.databaseBuilder(...).build()`.
- No `Migration` objects; no `AutoMigration`; no
  `fallbackToDestructiveMigration` (good — nothing to misuse, but also
  nothing to fall back on); no `android/app/schemas/` dir; zero hits for
  `MigrationTestHelper` / `Migration(` anywhere in `android/` or `etl/`.

Consequence: the first entity change will throw `IllegalStateException` at
runtime on upgrade, and with `exportSchema = false` no schema JSON exists
for `MigrationTestHelper`. Latent, not live — no bump is pending — but this
DB holds user creations (mind maps, lyrics), so the first schema change
without infra is a data-loss-shaped outage, not a compile error.

Out of scope for this decision: SQ-P1's `RoomDatabase.Callback` (WAL +
`busy_timeout=5000` in `onOpen`) lands independently of D3, before, after,
or alongside any option here, and must not claim to close K6. The lexicon
DB is not Room at all (raw SQLite + hand-rolled `EXPECTED_SCHEMA_VERSION`
gate + full-file swap) and needs no migration — K7's scope note stands.

## Schema map (for the rebuild — SQ-P5)

Four tables, all FK'd to `mind_maps` with CASCADE except where noted:

- `mind_maps` (parent; most likely to gain a trigger first).
- `map_nodes` — `wordId` is a bare LONG with **no FK** to the lexicon
  `words` table (cross-DB reference; `foreign_key_check` cannot validate
  it — preserve as a plain value).
- `map_edges`, `lyric_lines`.
- The three `Index("mapId")` indexes are Room-generated; a raw-SQL
  `Migration` must re-create them explicitly (step 7 below).
- No triggers/views exist today (steps 8–9 are no-ops on v1→v2 but must be
  present in the template — the first table that ever gains an
  `updated_at` trigger or an FTS5 sync trigger would otherwise lose it
  silently on the next migration).

## The corrected rebuild (SQ-M3 — the spec the migration copies)

Pack 8's printed "12-step" block is 11 statements and omits trigger/view
re-creation. The corrected 14-step canonical shape:

1. `PRAGMA foreign_keys = OFF` (outside the transaction — inside is a
   no-op). 2. `BEGIN IMMEDIATE`. 3. `CREATE TABLE <t>_new`. 4. `INSERT INTO
   <t>_new SELECT …`. 5. `DROP TABLE <t>` (also drops dependent
   triggers/views — hence steps 8–9). 6. `ALTER TABLE <t>_new RENAME TO
   <t>`. 7. Re-create every index. 8. **Re-create all triggers on `<t>`**.
   9. **Re-create all views depending on `<t>`**. 10. `PRAGMA
   foreign_key_check` (must return 0 rows, before COMMIT). 11. `PRAGMA
   user_version = N` (inside the same transaction). 12. `COMMIT`. 13.
   `PRAGMA foreign_keys = ON` (outside). 14. **Verify: `PRAGMA
   quick_check` on the migrated DB** (in Room, the `MigrationTestHelper`
   run, which also validates the schema hash).

Never build a migration from the book's 11-statement block as printed.

## Options

### Option A — Adopt the full infra now

Land `exportSchema = true` + committed `schemas/1.json`, an explicit
`Migration(1, 2)` built on the 14-step shape above, `MigrationTestHelper`
coverage for v1→v2, and a policy doc (explicit `Migration` objects from
the first schema change; never `fallbackToDestructiveMigration` on this
user-data DB).

- Pro: the whole gate exists before any schema change is designed; the
  first real change is a routine Migration, not an infra project.
- Con: a v1→v2 Migration with no schema change is a version bump for its
  own sake — noise in the version history — unless it rides alongside the
  first real schema change, in which case this option collapses into B
  plus a pre-commitment. The v2 schema change itself is still Glenn's
  call either way.

### Option B — Prerequisites now, Migration at the first real change (RECOMMENDED)

Land `exportSchema = true` + committed `schemas/1.json` + the DAO-test
half of K6/P6 (real-SQLite tests via `inMemoryDatabaseBuilder`, gated on
TQ-P1's spike verdict — that half tests the current schema and needs no
D3) + the policy doc stating the 14-step template and the
never-destructive rule. Write the first real `Migration(1, 2)` alongside
the first real entity change, with `MigrationTestHelper` coverage
(`schemas/1.json` + `schemas/2.json` committed, `foreign_key_check`
returns 0 rows, CI runs the migration test).

- Pro: zero version churn; every piece landed is useful on its own
  (schema JSON unblocks `MigrationTestHelper` the moment a change is
  decided; DAO tests are real coverage today); the Migration is written
  against a real diff, not a scaffold.
- Con: the infra is half-built until the first schema change — a change
  designed before its Migration is written still needs the Migration
  written with it (which is the normal order anyway).

### Option C — Defer entirely until the first schema change

Keep `exportSchema = false`; land nothing now. The infra PR lands with
the first entity change.

- Pro: zero work until it is needed.
- Con: the first entity change then carries the whole infra (export,
  schema JSON, Migration, helper test, policy) in one PR, and until that
  PR lands the upgrade path throws `IllegalStateException` — the failure
  is discovered at runtime, on user data, rather than at build time.

## Recommendation

**Option B.** It is the only option that lands durable, useful work now
without spending a version bump or pre-committing a schema change Glenn
has not approved. The Migration itself is the one piece that must wait
for a real diff — and under B it is written against that diff, using the
14-step shape above, with the helper test as its acceptance gate.

## Acceptance (whichever option Glenn picks)

- `schemas/1.json` committed (and `schemas/2.json` once a v1→v2
  Migration exists); `MigrationTestHelper` test green;
  `foreign_key_check` returns 0 rows in the test; CI runs the migration
  test (see SQ-P10).
- No `fallbackToDestructiveMigration` anywhere on this DB, ever.

## Sources

- Kotlin-Android audit: K6, plan P6.
- SQL/SQLite 10-pack audit: SQ-M3 (14-step rebuild), SQ-m12, plan SQ-P5,
  decision D3.
- `StudioDatabase.kt`, `StudioDao.kt`, `StudioEntities.kt` at main
  `af315c4` (verified live via the GitHub API).
