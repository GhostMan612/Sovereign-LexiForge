# TQ-P1 spike result: JVM in-memory Room — FAIL

**Verdict: FAIL.** S1's JVM-`inMemoryDatabaseBuilder` premise does not hold at
the repo's Room 2.6.1. S1's 19 DAO tests need the instrumented runner and the
S9 emulator leg — or a Room 2.7 upgrade decision (see below). Same
consequence for BU-P5's DB gates, which ride on S1's costing.

## The question (TQ-m4)

Audit #5 plan S1 says "Room 2.7 supports JVM `inMemoryDatabaseBuilder` with
sqlite-jdbc — verify on the build VM". The repo pins **Room 2.6.1**
(`android/app/build.gradle.kts`), not 2.7, and no spike, scratch test, or doc
in the repo had attempted a JVM in-memory Room build. TQ-P1 is the spike
that resolves it before S1 is scheduled.

## Pre-spike API check (this VM, against the published 2.6.1 AAR)

- `Room.inMemoryDatabaseBuilder(context, klass)` EXISTS in 2.6.1.
- `RoomDatabase.Builder.setDriver` does NOT exist — zero `SQLiteDriver`
  references in room-runtime 2.6.1. The documented 2.7 JVM path
  (no-context builder + `.setDriver(BundledSQLiteDriver())`) is unavailable.
- `Builder.openHelperFactory` and `Builder.addCallback` exist.
- So the only in-2.6.1 JVM path is the default framework factory, which
  wraps `android.database` stubs.

## CI result (the empirical answer)

- Run **47698543512**, PR #78 head `d1cb4f5`, 6 Dec 2026, job
  `android-unit-tests` (`./gradlew :app:testDebugUnitTest`), etl-tests green.
- **385 tests completed, 2 failed, 1 skipped.** The only 2 failures were the
  two spike tests; all other 383 passed, including the JDBC pragma test
  (`pragmaStatementsHoldOnARealSqliteFile`) in the same file.
- `spikeInMemoryRoomDaoRoundTrip` — `java.lang.RuntimeException at
  Looper.java:-1`, caused by the same. Room touches the `android.os.Looper`
  stub the first time the DAO is exercised on the JVM.
- `spikeInMemoryRoomOpensOnJvm` — `java.lang.NullPointerException at
  StudioDatabasePragmaTest.kt:83`, the line
  `db.openHelper.writableDatabase.query("PRAGMA busy_timeout")`. Note the
  trap: `.build()` itself did **not** throw — the DB object constructs, and
  the failure lands at first real use. A build-only check would have looked
  green.
- Full log: `gh run view 47698543512 --log` (also saved at
  `~/workspace/lexiforge-p3/sq-tq/ci78-full.log` on the worker VM).

## What follows

1. **S1 goes instrumented.** The 19 DAO tests run under the instrumented
   runner with the S9 emulator leg. Costing changes accordingly — that is
   S1's owner's call to schedule, not this spike's.
2. **Or Room 2.7.** Room 2.7.0 adds the KMP JVM path (no-context
   `inMemoryDatabaseBuilder` + `setDriver(BundledSQLiteDriver())`). Upgrading
   the DB stack for the whole app is a decision for Glenn / the S1 owner —
   NOT settled here, NOT in this PR. Do not bump Room to chase this spike.
3. **The spike tests were removed** from `StudioDatabasePragmaTest` in the
   follow-up commit on PR #78 so CI stays green; the JDBC pragma test
   remains as SQ-P1's JVM verification (it executes the exact shipped
   pragma statements against real SQLite and asserts the resulting values).
   The spike tests are not kept `@Ignore`d — a red-by-design test in the
   suite is a trap for the next reader; this doc is the record.
4. **No production code changes follow from the spike.** SQ-P1's Callback
   and K6's infra in PR #78 are unaffected — they compile and their
   verification does not depend on JVM Room.

## Exact dependency set at spike time

Room 2.6.1 (`room-runtime`, `room-ktx`, `room-compiler` via KSP),
`androidx.sqlite:sqlite-bundled:2.6.2`, `org.xerial:sqlite-jdbc:3.46.1.3`
(test), MockK 1.13.12 (test, for the mocked `Context`), JUnit 4.13.2,
Kotlin 2.0.21, AGP (per `android/build.gradle.kts`), Temurin JDK 17,
`ubuntu-latest` CI runner.
