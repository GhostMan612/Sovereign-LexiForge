// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import android.util.Log
import com.sovereign.lexiforge.ai.FileOfflineCacheStore
import com.sovereign.lexiforge.ai.HttpClients
import com.sovereign.lexiforge.ai.OfflineCacheInterceptor
import com.sovereign.lexiforge.ai.OfflineCacheStore
import com.sovereign.lexiforge.util.PerfTrace
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.Normalizer
import java.time.LocalDate
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock
import java.util.regex.Pattern
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Read-only gateway to pre-compiled lexicon.db; query latency depends on corpus/cache state.
 * Copies lexicon.db from assets (or external download path) into app filesDir on first run.
 */
class LexiconRepository internal constructor(
    private val context: Context,
    private val openReadOnly: (File) -> LexiconDatabase,
) {
    constructor(context: Context) : this(
        context = context,
        // DELETE journal mode by design (audit m22): the lexicon is read-only
        // and replaceDatabase()'s .bak rollback moves only lexicon.db, so a WAL
        // asset would orphan -wal/-shm sidecars. No WAL/busy_timeout pragmas
        // here — see ARCHITECTURE.md, "Lexicon journal mode: DELETE by design".
        openReadOnly = BundledLexiconDatabase::openReadOnly,
    )

    companion object {
        /**
         * Schema version of the lexicon asset this app build understands, as recorded in
         * `db_meta.schema_version` by `etl/build_lexicon.py`.
         *
         * Lockstep coupling (M11): this const is bumped in the same release as any schema
         * change. A version *range* is deliberately not accepted, because validation only
         * checks table presence and word count — a newer asset that renames or drops a
         * column the app queries would pass a range check and fail at query time instead.
         * There are no migrations: the only upgrade mechanism is full-file replacement
         * via [LexiconRepository.replaceDatabase]. `PRAGMA user_version` is intentionally
         * unused (it stays 0 in shipped assets); `db_meta` is the version source.
         */
        const val EXPECTED_SCHEMA_VERSION = "2"
        /**
         * m24: the only journal mode the lexicon asset may use. The `.bak`
         * rollback in [LexiconRepository.replaceDatabase] moves only the main
         * DB file: a WAL-mode database keeps uncheckpointed data in its
         * `-wal` sidecar, which is not moved with it, so restoring the
         * `.bak` would silently drop that data. The asset stays
         * DELETE-mode, read-only, by deliberate decision (wave-2 Spec 8 /
         * m22); the mode itself is never changed here, only asserted.
         */
        const val EXPECTED_JOURNAL_MODE = "delete"
        /**
         * Minimum `lexicon_fts` rows as a percentage of `words`.
         * Shipped v0.2.0-alpha slim measures 100% (175,679/175,679, re-queried
         * read-only from release-check/lexicon.db, 2026-12-04); the 90% floor
         * leaves headroom for sense-less words while rejecting a gutted index.
         */
        private const val MIN_FTS_PERCENT_OF_WORDS = 90
        /**
         * Minimum `syllable_text` coverage of words with phonetics, in percent.
         * This is the ETL's own documented target (`etl/build_lexicon.py:387`,
         * `syllable_coverage` docstring); the shipped slim measures 99.51%
         * (106,872/107,393).
         */
        private const val MIN_SYLLABLE_COVERAGE_PERCENT = 85
        /** Word counts below this are the bundled starter seed, not a full lexicon. */
        const val STARTER_SEED_MAX_WORDS = 999L

        /**
         * Delay before the single retry open in [LexiconRepository.ensureOpen].
         * Long enough for a transient lock / storage hiccup to clear, short
         * enough that a genuinely corrupt install does not stall startup.
         */
        const val QUARANTINE_RETRY_DELAY_MS = 250L

        /**
         * PF-2 (PF-M15): default bound for [findRootCousins]. The recursive
         * CTE has no LIMIT of its own; callers used to truncate in Kotlin
         * after full materialization. The SQL LIMIT is applied after
         * GROUP BY / ORDER BY so dedup happens first (KG-P1's recommended
         * shape); 100 bounds the unbounded callers (EtymologyViewModel
         * bloom) while the truncating callers pass their old counts
         * (10 / 8 / 6). The cycle guard for this CTE is KG-P1's, not this
         * plan's — PF-2 owns only the LIMIT half.
         */
        const val DEFAULT_COUSIN_LIMIT = 100

        /**
         * Caller-limit clamps: public search APIs bound every caller-supplied
         * limit/depth so a stray -1 (SQLite "no limit") or `limit * 8`
         * overflow can never turn into an unbounded scan/materialization.
         * Bounds are generous against every in-tree caller (max passing
         * value is `RHYME_LIMIT + 1` = 61); non-positive limits keep their
         * existing empty-result guards.
         */
        const val MAX_RHYME_LIMIT = 1000
        const val MAX_REVERSE_SEARCH_LIMIT = 100
        const val MAX_REVERSE_SEARCH_TOKENS = 16
        const val MAX_COUSIN_LIMIT = 1000
        const val MAX_COUSIN_DEPTH = 32

        /**
         * L3 (DQ5): bound on the nodes [getEffectiveReferences] visits.
         * The traversal stops here so a hub word with a huge reachable
         * set cannot stall the dossier load; past the bound the
         * effective set is a breadth-first prefix of the full closure,
         * not the whole of it.
         */
        const val MAX_EFFECTIVE_REFERENCE_NODES = 500

        /**
         * Q4 (REA pass 2, QuickDic `Index.MAX_SEARCH_ROWS`): cap on the
         * rows a multi-word search scans and on the matches it keeps. The
         * prefix row-count probe is capped at this value too (the probe
         * returns `MAX_MULTI_WORD_SEARCH_ROWS + 1` as its "over cap"
         * sentinel, so every over-cap token ties for selection purposes).
         */
        const val MAX_MULTI_WORD_SEARCH_ROWS = 1000

        /**
         * W7 (REA pass 2, Wikipedia cascade): fetch window per cascade
         * stage. A stage must NOT limit its SQL to the remaining batch
         * slots — the subquery's FTS rank order can put already-seen
         * lemmas first, and a LIMIT of `remaining` would let those
         * consume the slots (e.g. full-text `"sad"` ranks `sadness`
         * first, which the fan-out already found). Stages therefore
         * fetch up to this cap, the outer query orders by the repo's
         * rank key, and the caller trims to the remaining NEW hits in
         * Kotlin. Same order as Q4's row cap.
         */
        const val CASCADE_STAGE_FETCH_CAP = 1000

        /**
         * Q4: bound on the memoized prefix row-count table
         * ([LexiconRepository.prefixRowCountMemo], QuickDic's
         * `Index.prefixToNumRows`). Oldest-accessed entries are evicted past
         * this size; the whole table is cleared on every lexicon swap.
         */
        const val MAX_PREFIX_ROW_COUNT_MEMO_ENTRIES = 256

        /**
         * Q3 (REA pass 2, QuickDic `Index.normalizerRules`): the
         * normalization rules this build's [normalizeSearchToken] applies,
         * as a human-readable descriptor. QuickDic persists the ICU
         * transliterator rules + sort language IN the index file so a
         * dictionary built on one ICU version still sorts the same way;
         * LexiForge's equivalent is this descriptor, read back from
         * `db_meta.normalizer_rules` when the ETL writes it there (see
         * [LexiconRepository.readNormalizerRules]) and defaulting to this
         * const when the row is absent. The ETL side — writing the row in
         * `etl/build_lexicon.py` — is a follow-up, not this PR.
         */
        const val NORMALIZER_RULES =
            "NFKD decompose, strip combining marks (non-spacing, spacing, enclosing), lowercase (Locale.ROOT)"

        /**
         * PF-3: chunk size for [lookupSyllableCounts]' `IN (...)` query.
         * 500 bind variables sit well under SQLite's default 999-variable
         * limit (and under the bundled driver's) while keeping a whole
         * lyric's distinct words to a handful of round-trips at most.
         */
        const val MAX_BULK_LOOKUP_WORDS = 500

        /**
         * PF-2 (PF-m11): a lexicon query slower than this logs one warning
         * line (debug and release — a log line, never a failure gate).
         * 100 ms sits above the desktop-measured hot-query range (19–58 ms
         * for findRhymes) so it fires on device slowness, not on normal
         * runs. There is no live-device measurement behind this number;
         * it is a tripwire, not a budget.
         */
        const val SLOW_QUERY_THRESHOLD_MS = 100L

        fun isStarterSeedWordCount(wordCount: Long?): Boolean =
            wordCount != null && wordCount in 1..STARTER_SEED_MAX_WORDS

        /**
         * Required column sets for the core tables (from `etl/schema.sql`), checked via
         * `PRAGMA table_info` so a same-version asset that renames/drops a queried
         * column fails validation instead of passing splash and dying at query time.
         *
         * Subset check (SW-P3 / SW-K3, SW-j11): validation requires only
         * `expectedColumns ⊆ actualColumns` — an *extra* column is tolerated by
         * design, so a future ETL column addition no longer bricks installs until
         * an app update ships. The renamed/dropped-column catch is unchanged: a
         * missing expected column still fails validation. Tradeoff, stated plainly:
         * tolerating extras weakens the fingerprint only in that an unexpected extra
         * column is no longer itself a rejection signal; the gate that keeps the
         * fingerprint in sync with the schema is `etl/test_schema_fingerprint.py`,
         * not this runtime check.
         *
         * Schema-change checklist (SW-P3): any column added, renamed, or dropped
         * in `etl/schema.sql` must move this map in the SAME PR — in particular
         * OE-P7's folded-lemma blocking-key column on `words` (deferred, Glenn's
         * call OE-D1) and any KG-P13 schema-v3 evolution. The pytest gate fails
         * CI if this map and `etl/schema.sql` drift apart.
         */
        val REQUIRED_COLUMNS: Map<String, Set<String>> = mapOf(
            "words" to setOf(
                "id", "lemma", "lemma_lower", "pos", "ipa", "syllable_text",
                "syllable_count", "stress_pattern", "freq_rank", "first_era",
                "etymology_summary",
            ),
            "senses" to setOf("id", "word_id", "sense_order", "definition", "tags", "example"),
            "phonetics" to setOf(
                "id", "word_id", "pron_variant", "arpabet", "rhyme_key_primary",
                "rhyme_key_tail", "vowel_skeleton", "tail_vowels", "consonant_tail", "onset",
            ),
            "ontology_edges" to setOf("src_word_id", "dst_word_id", "rel_type", "source"),
            "etymology_nodes" to setOf("id", "lang_code", "era_label", "lemma", "gloss", "word_id"),
            "etymology_edges" to setOf("child_id", "parent_id", "rel_type"),
        )
        val REQUIRED_TABLES: Set<String> = setOf(
            "db_meta",
            "words",
            "senses",
            "phonetics",
            "ontology_edges",
            "etymology_nodes",
            "etymology_edges",
            "morphemes",
            "word_morphemes",
            "doublet_pairs",
            "pie_roots",
            "lexicon_fts",
        )
        private val STOPWORDS: Set<String> = setOf(
            "a", "an", "and", "are", "as", "at", "be", "by", "for", "from",
            "in", "into", "is", "it", "of", "on", "or", "that", "the", "to", "with",
        )

        /**
         * Runs the full validation gate over an already-open database: integrity, required
         * tables, exact schema version, and declared-vs-actual word count. Shared by the
         * download path ([LexiconRepository.validateDatabaseFile],
         * [LexiconRepository.replaceDatabase]) and the bundled-asset
         * path (`ensureOpen`) so both sources face the same checks. [source] labels the
         * asset origin in failure messages ("Downloaded" or "Bundled").
         */
        fun validateOpenDatabase(database: LexiconDatabase, source: String = "Downloaded") {
            val fts5 = supportsFts5(database)
            // DP-m7: when FTS5 is unavailable the FTS-population gate below
            // cannot run at all — say so in the log instead of silently
            // dropping it. The gate is not weakened by the skip: the
            // per-table quick_check above still runs, and
            // [hasFts5Support] exposes the capability so callers never
            // mistake degraded validation for a full pass.
            if (!fts5) {
                logWarnStatic(
                    "$source lexicon validated in degraded mode: FTS5 unavailable, " +
                        "so the FTS-population gate was skipped, not passed",
                )
            }
            // An unavailable virtual-table module can make a global quick_check fail.
            // Still validate every core table in degraded mode, without querying FTS.
            val integrityChecks = if (fts5) listOf("PRAGMA quick_check") else {
                REQUIRED_TABLES.filterNot { it == "lexicon_fts" }.map { "PRAGMA quick_check('$it')" }
            }
            integrityChecks.forEach { sql ->
                database.rawQuery(sql, null).use { cursor ->
                    check(cursor.moveToFirst() && cursor.getString(0) == "ok" && !cursor.moveToNext()) {
                        "$source lexicon failed SQLite quick_check"
                    }
                }
            }
            // m24: the `.bak` rollback in replaceDatabase() moves only the
            // main DB file, so a WAL-mode database would silently lose its
            // uncheckpointed `-wal` data on rollback. The asset stays
            // DELETE-mode by deliberate decision (wave-2 Spec 8 / m22), so
            // anything else fails the gate here, before it can be installed
            // or served. Reading PRAGMA journal_mode on a read-only handle
            // reports the mode without changing it.
            val journalMode = database.rawQuery("PRAGMA journal_mode", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            check(journalMode == EXPECTED_JOURNAL_MODE) {
                "$source lexicon has unsupported journal_mode: ${journalMode ?: "unknown"} " +
                    "(expected $EXPECTED_JOURNAL_MODE; .bak rollback is only safe in DELETE mode)"
            }
            val presentTables = mutableSetOf<String>()
            database.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { presentTables += it }
                }
            }
            val missing = REQUIRED_TABLES - presentTables
            check(missing.isEmpty()) {
                "$source lexicon is missing required tables: ${missing.sorted().joinToString(", ")}"
            }
            // Column fingerprint: table presence alone would let a renamed/dropped
            // queried column pass and then fail silently at query time.
            // SW-P3 (SW-K3/SW-j11): subset check — extra columns are tolerated by
            // design so a future ETL column addition cannot brick installs; only
            // missing expected columns fail validation.
            for ((table, expectedColumns) in REQUIRED_COLUMNS) {
                val actualColumns = mutableSetOf<String>()
                database.rawQuery("PRAGMA table_info('$table')", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        cursor.getString(1)?.let { actualColumns += it }
                    }
                }
                val missingColumns = (expectedColumns - actualColumns).sorted()
                check(missingColumns.isEmpty()) {
                    "$source lexicon table $table is missing required columns: " +
                        missingColumns.joinToString(", ")
                }
            }
            val schemaVersion = database.rawQuery(
                "SELECT value FROM db_meta WHERE key = 'schema_version'",
                null,
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            check(schemaVersion == EXPECTED_SCHEMA_VERSION) {
                "$source lexicon has unsupported schema_version: ${schemaVersion ?: "missing"}"
            }
            val declaredWords = database.rawQuery(
                "SELECT value FROM db_meta WHERE key = 'word_count'",
                null,
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.toLongOrNull() else null
            }
            check(declaredWords != null && declaredWords > 0L) {
                "$source lexicon has invalid db_meta.word_count: $declaredWords"
            }
            val actualWords = database.rawQuery("SELECT COUNT(*) FROM words", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else -1L
            }
            check(actualWords == declaredWords) {
                "$source lexicon word_count mismatch: db_meta=$declaredWords, actual=$actualWords"
            }
            // M10/m26: pie_roots, FTS population, and syllable coverage were
            // previously unchecked, so a DB with an empty FTS index or a
            // missing/empty pie_roots table passed validation. Thresholds are
            // anchored to the shipped v0.2.0-alpha slim (re-queried read-only
            // from release-check/lexicon.db, 2026-12-04): pie_roots 797 rows
            // with 0 bad rows, lexicon_fts 175,679 rows = 100% of words,
            // syllable coverage 106,872/107,393 = 99.51% of words with
            // phonetics. The pie_roots integrity rule mirrors the ETL
            // invariants (build_lexicon.py finalize_db backfill always sets
            // a non-empty gloss and the source etymology node id).
            val pieRoots = singleLong(database, "SELECT COUNT(*) FROM pie_roots")
            check(pieRoots > 0L) {
                "$source lexicon has no pie_roots rows"
            }
            val badPieRoots = singleLong(
                database,
                "SELECT COUNT(*) FROM pie_roots " +
                    "WHERE core_meaning IS NULL OR TRIM(core_meaning) = '' OR etym_node_id IS NULL",
            )
            check(badPieRoots == 0L) {
                "$source lexicon has $badPieRoots pie_roots rows with missing core_meaning or etym_node_id"
            }
            if (fts5) {
                val ftsRows = singleLong(database, "SELECT COUNT(*) FROM lexicon_fts")
                check(ftsRows * 100L >= actualWords * MIN_FTS_PERCENT_OF_WORDS) {
                    "$source lexicon FTS index under-populated: $ftsRows rows for $actualWords words"
                }
            }
            val wordsWithPhonetics = singleLong(
                database,
                "SELECT COUNT(DISTINCT word_id) FROM phonetics",
            )
            check(wordsWithPhonetics > 0L) {
                "$source lexicon has no phonetics rows, so syllable coverage cannot be checked"
            }
            val syllabified = singleLong(
                database,
                "SELECT COUNT(*) FROM words w " +
                    "WHERE w.syllable_text IS NOT NULL AND TRIM(w.syllable_text) != '' " +
                    "AND EXISTS (SELECT 1 FROM phonetics p WHERE p.word_id = w.id)",
            )
            check(syllabified * 100L >= wordsWithPhonetics * MIN_SYLLABLE_COVERAGE_PERCENT) {
                "$source lexicon syllable coverage too low: " +
                    "$syllabified/$wordsWithPhonetics words with phonetics have syllable_text"
            }
        }

        private fun supportsFts5(database: LexiconDatabase): Boolean = runCatching {
            database.rawQuery("SELECT sqlite_compileoption_used('ENABLE_FTS5')", null).use { cursor ->
                cursor.moveToFirst() && cursor.getLong(0) == 1L
            }
        }.getOrDefault(false)

        /**
         * DP-m7: companion-level warn — [validateOpenDatabase] is a
         * companion function, so the instance [logWarn] is out of reach.
         * Same shape (runCatching around Log.w, which throws "Stub!" in
         * JVM unit tests), so logging never fails a validation.
         */
        private fun logWarnStatic(message: String) {
            runCatching { Log.w("LexiconRepository", message) }
        }

        private fun singleLong(database: LexiconDatabase, sql: String): Long =
            database.rawQuery(sql, null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else -1L
            }
    }

    /**
     * One quarantined lexicon (SW-J1/SW-k1). Armed by [ensureOpen] when the
     * installed file is set aside and the starter seed restored, and re-armed
     * from a leftover `lexicon.db.bad` on the next cold start so the notice
     * survives a restart until the user re-downloads or dismisses it.
     * [reason] is a short clause for the user-facing sentence, e.g.
     * "could not be opened after a retry".
     */
    data class QuarantineEvent(
        val quarantinedBytes: Long,
        val reason: String,
        val quarantinedAtMillis: Long = System.currentTimeMillis(),
    ) {
        /** Single user-facing sentence; the size is included when known. */
        fun userMessage(): String {
            val size = if (quarantinedBytes > 0L) {
                " (${quarantinedBytes / 1_048_576} MB set aside)"
            } else {
                ""
            }
            return "Your downloaded lexicon $reason$size, so it was set aside and the " +
                "starter lexicon was restored. Re-download it in Settings to get the full lexicon back."
        }
    }

    /**
     * `android.util.Log` throws `RuntimeException("Stub!")` in JVM unit
     * tests (no `isReturnDefaultValues` in this module), so logging must
     * never fail the operation it reports on — quarantine and seed-install
     * failures are exactly the paths the tests exercise.
     *
     * `@PublishedApi internal`: [timedRead] is inline (the hot-query
     * lambdas contain non-local `return`s) and its `finally` logs through
     * here, so the logger must be visible to inlined bodies.
     */
    @PublishedApi
    internal fun logWarn(message: String, error: Throwable? = null) {
        runCatching {
            if (error != null) Log.w("LexiconRepository", message, error)
            else Log.w("LexiconRepository", message)
        }
    }

    private var db: LexiconDatabase? = null
    /**
     * PF-2 (PF-m11): slow-query tripwire. [slowQueryThresholdMs] is the
     * log threshold; [onSlowQuery] receives `(label, elapsedMs)` for every
     * hot query over it. Null (the default) logs one warning line via
     * [logWarn]; tests set a listener and a 0 threshold to assert the seam
     * deterministically instead of depending on wall-clock slowness.
     */
    internal var slowQueryThresholdMs: Long = SLOW_QUERY_THRESHOLD_MS
    internal var onSlowQuery: ((label: String, elapsedMs: Long) -> Unit)? = null

    /**
     * PF-2 (PF-m11): runs a hot lexicon query under the read lock and fires
     * the slow-query tripwire when it exceeds [slowQueryThresholdMs].
     * Timing uses `System.nanoTime()` (pure JVM, no android.os stub) so the
     * same code runs in JVM unit tests. Inline because the query lambdas
     * contain non-local `return`s; the `finally` still runs on those
     * returns. The lock and the logger are `@PublishedApi internal` for
     * exactly this reason (same shape as PF-1's `PerfTrace`).
     */
    internal inline fun <T> timedRead(label: String, block: () -> T): T {
        val start = System.nanoTime()
        try {
            return databaseLock.read(block)
        } finally {
            val elapsedMs = (System.nanoTime() - start) / 1_000_000
            if (elapsedMs >= slowQueryThresholdMs) {
                onSlowQuery?.invoke(label, elapsedMs)
                    ?: logWarn(
                        "Slow lexicon query: $label took ${elapsedMs}ms " +
                            "(threshold ${slowQueryThresholdMs}ms)",
                    )
            }
        }
    }
    /** Pending quarantine notice, if any; read via [peekQuarantineNotice], cleared by [clearQuarantineNotice]. */
    @Volatile private var pendingQuarantine: QuarantineEvent? = null
    /**
     * Delay before the single retry open in [ensureOpen]. Production uses
     * the default; JVM tests set 0 so the retry costs no wall time. A
     * property rather than a constructor parameter so the trailing-lambda
     * `LexiconRepository(context) { database }` construction used by the
     * existing tests keeps binding the lambda to [openReadOnly].
     */
    internal var quarantineRetryDelayMs: Long = QUARANTINE_RETRY_DELAY_MS
    @Volatile private var cachedDailyPick: Pair<Long, String>? = null
    /**
     * `@PublishedApi internal`: [timedRead] is inline and takes the read
     * lock itself, so the lock must be visible to inlined bodies.
     */
    @PublishedApi
    internal val databaseLock = ReentrantReadWriteLock()

    /**
     * Q4 (REA pass 2, QuickDic `Index.prefixToNumRows`): memoized
     * per-token prefix row-count upper bounds for
     * [searchMultiWord]'s rarest-token-first planning. Access-ordered LRU
     * capped at [MAX_PREFIX_ROW_COUNT_MEMO_ENTRIES]; cleared in
     * [invalidateLocked] so a swapped lexicon never serves stale counts.
     * A `synchronizedMap`: reads happen under the shared read lock, which
     * does not exclude other readers.
     */
    private val prefixRowCountMemo: MutableMap<String, Int> =
        Collections.synchronizedMap(object : LinkedHashMap<String, Int>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>): Boolean =
                size > MAX_PREFIX_ROW_COUNT_MEMO_ENTRIES
        })

    /**
     * Q3: lazily built [SortedTokenIndex] over the installed lexicon's
     * `lemma_lower` values, cached per lexicon generation. A plain
     * `@Volatile` field with a benign build race (two concurrent builds
     * both assign a complete index; the last wins) — the build runs under
     * [timedRead]'s shared read lock, and [invalidateLocked] clears it
     * under the write lock on every swap.
     */
    @Volatile
    private var cachedTokenIndex: SortedTokenIndex? = null

    /** The pending quarantine notice, if the installed lexicon was set aside; null otherwise. A plain read — does not clear. */
    fun peekQuarantineNotice(): QuarantineEvent? = pendingQuarantine

    /** Clears the pending quarantine notice (user dismissed it, or a fresh download repaired the loss). */
    fun clearQuarantineNotice() {
        pendingQuarantine = null
    }

    /**
     * SW-D2: deletes the quarantined `lexicon.db.bad` copy and clears the
     * notice, at the user's request from Settings. The starter seed stays
     * installed — this only removes the set-aside copy (138–323 MB) once
     * the user has decided they no longer need it for diagnosis. Returns
     * true when a quarantined copy existed and was deleted, false when
     * there was nothing to delete.
     */
    fun deleteQuarantinedLexicon(): Boolean = databaseLock.write {
        val badFile = File(context.filesDir, "lexicon.db.bad")
        if (!badFile.exists()) return@write false
        val deleted = runCatching { badFile.delete() }.getOrDefault(false)
        if (deleted) clearQuarantineNotice()
        else logWarn("Could not delete quarantined lexicon.db.bad")
        deleted
    }

    /**
     * P7: lexicon generation — a monotonically increasing count of the
     * times the installed lexicon may have changed underneath the current
     * queries. Starts at 0; every [invalidateLocked] that actually
     * discards cached state bumps it, and the dossier/etymology VMs
     * re-load the current screen on each bump. A generation is "the bytes
     * the next query may read changed", not "a file was swapped": the
     * bump lives in [invalidateLocked] so both paths that drop the handle
     * ([invalidate] and [replaceDatabase]) fire it exactly once per swap,
     * including when the swap happens while no UI is watching (the
     * Settings sheet may be closed when a download finishes).
     *
     * The bump is conditional on discarded state (`db` open or a daily
     * pick cached): a second invalidate() after a swap — SettingsSheet's
     * post-Done call, after [replaceDatabase] already dropped the handle
     * — must not fire a duplicate reload in the VMs.
     */
    private val _generation = MutableStateFlow(0L)
    val generation: StateFlow<Long> = _generation.asStateFlow()

    /** Drop the cached handle so a newly downloaded DB is picked up on the next query. */
    fun invalidate() = databaseLock.write { invalidateLocked() }

    /** Lock-free core of [invalidate]; callers must already hold [databaseLock]'s write lock. */
    private fun invalidateLocked() {
        val hadCachedState = db != null || cachedDailyPick != null
        runCatching { db?.close() }
        db = null
        cachedDailyPick = null
        // Q4: the lexicon changed underneath the memoized prefix counts.
        prefixRowCountMemo.clear()
        // Q3: the cached sorted-token snapshot belongs to the old lexicon.
        cachedTokenIndex = null
        if (hadCachedState) _generation.value += 1
    }

    /** Validate a candidate SQLite database file without blocking active readers. */
    fun validateDatabaseFile(candidate: File) {
        require(candidate.exists() && candidate.length() > 0L) { "Candidate lexicon file is missing or empty" }
        openReadOnly(candidate).use { database ->
            validateOpenDatabase(database)
        }
    }

    /**
     * Atomically swaps a validated candidate lexicon into place under the repository write lock.
     * Backs up any existing lexicon.db to lexicon.db.bak, runs a post-swap validation and 1-row
     * smoke query, and rolls back automatically from .bak on any failure. Must be called off Main.
     */
    fun replaceDatabase(candidate: File): File = databaseLock.write {
        require(candidate.exists() && candidate.length() > 0L) { "Candidate lexicon file is missing or empty" }
        val dbFile = File(context.filesDir, "lexicon.db")
        val backupFile = File(context.filesDir, "lexicon.db.bak")
        // m24: the .bak rollback below moves only the main DB file. A
        // WAL-mode database keeps uncheckpointed data in its -wal sidecar,
        // which is not moved with it, so restoring the .bak would silently
        // drop that data. Fail loudly here, before touching anything, if
        // either side is not DELETE-mode: the installed DB (whose .bak
        // restore the rollback relies on) and the candidate (whose future
        // rollbacks would rely on it).
        if (dbFile.exists()) {
            requireDeleteJournalMode(dbFile, "Installed")
        }
        requireDeleteJournalMode(candidate, "Candidate")
        invalidateLocked()
        backupFile.delete()
        val hadExisting = dbFile.exists()
        if (hadExisting) {
            moveAtomically(dbFile, backupFile)
        }
        try {
            moveAtomically(candidate, dbFile)
            val opened = openReadOnly(dbFile)
            try {
                validateOpenDatabase(opened)
                opened.rawQuery("SELECT id, lemma FROM words LIMIT 1", null).use { cursor ->
                    check(cursor.moveToFirst() && !cursor.getString(1).isNullOrBlank()) {
                        "Installed lexicon failed post-swap smoke query"
                    }
                }
            } catch (error: Throwable) {
                runCatching { opened.close() }
                throw error
            }
            db = opened
            backupFile.delete()
            // SW-J1/SW-k1 .bad lifecycle: a fresh download has now replaced
            // the lexicon, so the quarantined copy has served its diagnostic
            // purpose — delete it instead of leaving a 138–323 MB orphan in
            // filesDir forever, and clear the notice: the loss is repaired.
            runCatching { File(context.filesDir, "lexicon.db.bad").delete() }
            clearQuarantineNotice()
            dbFile
        } catch (error: Throwable) {
            runCatching { db?.close() }
            db = null
            runCatching { dbFile.delete() }
            if (hadExisting && backupFile.exists()) {
                runCatching { moveAtomically(backupFile, dbFile) }
                db = runCatching { openReadOnly(dbFile) }.getOrNull()
            }
            throw error
        }
    }

    /**
     * m24: reads `PRAGMA journal_mode` on [file] without changing it (the
     * handle is read-only) and returns the mode, or null if it cannot be
     * read. A missing/unreadable mode is treated as unknown by callers, so
     * a failure to read fails closed rather than assuming DELETE.
     */
    private fun readJournalMode(file: File): String? =
        runCatching {
            openReadOnly(file).use { database ->
                database.rawQuery("PRAGMA journal_mode", null).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }
        }.getOrNull()

    /**
     * m24: fails loudly unless [file] is a DELETE-mode database. Used by
     * [replaceDatabase] before any file is moved, because the .bak rollback
     * is only safe in DELETE mode; see [EXPECTED_JOURNAL_MODE]. The mode
     * itself is never changed.
     */
    private fun requireDeleteJournalMode(file: File, label: String) {
        val mode = readJournalMode(file)
        check(mode == EXPECTED_JOURNAL_MODE) {
            "$label lexicon has journal_mode ${mode ?: "unknown"}, expected $EXPECTED_JOURNAL_MODE; " +
                "refusing to swap because the .bak rollback is only safe in DELETE mode"
        }
    }

    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun isReady(): Boolean = databaseLock.read { ensureOpen() != null }

    /** Capability of the actual open lexicon connection, not the OS SQLite build. */
    fun hasFts5Support(): Boolean = databaseLock.read {
        ensureOpen()?.let(::supportsFts5) ?: false
    }

    /** Reads the db_meta table written by build_lexicon.py. */
    fun readMeta(): Map<String, String> {
        return databaseLock.read {
        val database = ensureOpen() ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        runCatching {
            database.rawQuery("SELECT key, value FROM db_meta", null).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let { key -> out[key] = cursor.getString(1).orEmpty() }
                }
            }
        }
        return out
        }
    }

    /** Declared word count when the installed DB is the bundled starter seed, else null. */
    fun starterSeedWordCount(): Long? {
        val declared = readMeta()["word_count"]?.toLongOrNull()
        return declared?.takeIf { isStarterSeedWordCount(it) }
    }

    /**
     * W1 (REA auto-copy — Wikipedia offline cache, Apache-2.0): fetch one
     * dossier asset (pronunciation audio, etymology-map image, ...) as
     * bytes through the offline-cache client.
     *
     * With [saveOffline] the request carries `X-Offline-Save: save` and
     * the interceptor tee-writes the response to the offline cache while
     * it streams; a later call for the same URL is then served from the
     * cache when the network fails, with its SHA-256 re-verified first
     * (see [OfflineCacheInterceptor]). Without [saveOffline] the call is
     * a plain fetch — no caching, and no offline fallback.
     *
     * Blocking, like every other read on this class. Best-effort by
     * design: any failure (offline with nothing cached, HTTP error,
     * corrupt cache) returns null instead of throwing — a missing asset
     * must never fail a dossier load. [client] is the seam tests use to
     * inject a MockWebServer-backed client; production uses the lazy
     * [offlineAssetClient] below. [title] is the dossier lemma that
     * saved the asset (forwarded as `X-Offline-Title`; W2's Room store
     * links the cached object to that word).
     */
    fun fetchDossierAsset(
        url: String,
        lang: String = "",
        title: String = "",
        saveOffline: Boolean = false,
        client: OkHttpClient? = null,
    ): ByteArray? {
        val httpClient = client ?: offlineAssetClient
        val requestBuilder = Request.Builder().url(url).get()
        if (lang.isNotBlank()) requestBuilder.header(OfflineCacheInterceptor.LANG_HEADER, lang)
        if (title.isNotBlank()) requestBuilder.header(OfflineCacheInterceptor.TITLE_HEADER, title)
        if (saveOffline) {
            requestBuilder.header(
                OfflineCacheInterceptor.SAVE_HEADER,
                OfflineCacheInterceptor.SAVE_HEADER_SAVE,
            )
        }
        return try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    logWarn("Dossier asset fetch failed: HTTP ${response.code} for $url")
                    null
                } else {
                    response.body?.bytes()
                }
            }
        } catch (error: Exception) {
            logWarn("Dossier asset fetch failed for $url", error)
            null
        }
    }

    /**
     * W2: the refcounted offline-blob DAO, set by tests. A property
     * rather than a constructor parameter so the trailing-lambda
     * `LexiconRepository(context) { database }` construction used by
     * the existing tests keeps binding the lambda to [openReadOnly]
     * (same reason as [quarantineRetryDelayMs]). Null in production,
     * where [offlineCacheDao] builds the real Room database lazily
     * from [context] (guarded — a build failure degrades to the
     * file-backed store instead of breaking construction). Tests set
     * this before any offline-cache call; the lazy below reads it on
     * first use.
     */
    internal var offlineObjectDao: OfflineObjectDao? = null

    /** W1: the file-backed offline store for dossier assets (see [OfflineCacheInterceptor]). */
    private val offlineAssetStore: OfflineCacheStore by lazy {
        val cacheDir = File(context.filesDir, OfflineCacheInterceptor.OFFLINE_PATH)
        val dao = offlineCacheDao
        if (dao != null) {
            // W2: the Room-backed store is the production path — cached
            // objects are refcounted per dossier word, and the lemma on
            // each saved asset resolves to its word id here.
            RoomOfflineCacheStore(
                dao = dao,
                cacheDir = cacheDir,
                wordIdForTitle = { lemma ->
                    runCatching { lookupDossier(lemma)?.id?.value }.getOrNull()
                },
            )
        } else {
            FileOfflineCacheStore(cacheDir)
        }
    }

    /** W1: the offline-cache client, built lazily so construction stays cheap. */
    private val offlineAssetClient: OkHttpClient by lazy {
        HttpClients.cachedAssets(offlineAssetStore)
    }

    /**
     * W2: the refcounted offline-blob DAO behind [offlineAssetStore],
     * built lazily from the app context. A build failure (e.g. a mocked
     * context in JVM tests, where Room cannot open) yields null and the
     * file-backed store is used instead — never a failed construction.
     */
    private val offlineCacheDao: OfflineObjectDao? by lazy {
        offlineObjectDao ?: runCatching {
            OfflineCacheDatabase.getInstance(context).offlineObjectDao()
        }.getOrNull()
    }

    /**
     * W2 (REA auto-copy — Wikipedia `getTotalBytesForPageId`, adapted):
     * the total bytes of cached dossier assets this word uses — the
     * `.1` content files of every offline object refcounted to
     * [wordId], shared objects counted once per word that uses them.
     * Blocking (the DAO is suspend; this runs under [runBlocking] on
     * the caller's IO thread, as the interceptor already does) and
     * guarded: any failure yields 0, never a failed dossier load.
     */
    fun offlineBytesForWord(wordId: WordId): Long {
        val dao = offlineCacheDao ?: return 0L
        return try {
            runBlocking { dao.getTotalBytesForWordId(wordId.value) }
        } catch (_: Exception) {
            0L
        }
    }

    /**
     * W2 (REA auto-copy — Wikipedia `deleteObjectsForPageId`, adapted):
     * drops [wordId] from every cached object's refcount and deletes
     * the files of objects that become orphans — shared objects survive
     * while any other word still uses them. Best-effort: any failure is
     * logged, never thrown.
     */
    fun dropOfflineAssetsForWord(wordId: WordId) {
        val dao = offlineCacheDao ?: return
        try {
            runBlocking { dao.deleteObjectsForWordId(listOf(wordId.value)) }
        } catch (error: Exception) {
            logWarn("Dropping offline assets failed for word ${wordId.value}", error)
        }
    }

    /**
     * W8 (REA auto-copy — Wikipedia `PageAvailableOfflineHandler.check`,
     * Apache-2.0): the ONE place that decides whether a word is
     * available offline — every UI decision goes through it. Online OR
     * installed in the lexicon. The installed lexicon never un-avails
     * (a tier download never removes it), so there is no `saving` term
     * as in Wikipedia's `check` (Wikipedia's per-page save queue has no
     * LexiForge analogue: W3 was not adopted, and there is no history
     * store for a `checkHistory` analogue — W5 note). Guarded: a
     * lookup failure reads as not available, never a throw.
     */
    fun isAvailableOffline(word: String, isOnline: Boolean): Boolean =
        isOnline || runCatching { lookupDossier(word) != null }.getOrDefault(false)

    /**
     * Deterministic daily pick over frequent lowercase alphabetic content words with both
     * syllable_text and etymology_summary populated, bounded by primary key id so cold launch
     * stays fast on both 175k slim and 933k full lexicons.
     */
    fun wordOfTheDay(epochDay: Long = LocalDate.now().toEpochDay()): String? {
        return timedRead("wordOfTheDay") {
            cachedDailyPick?.let { (cachedDay, cachedLemma) ->
                if (cachedDay == epochDay) return cachedLemma
            }
            val database = ensureOpen() ?: return null
            val candidates = mutableListOf<String>()
            database.rawQuery(
                """SELECT lemma,
                          MIN(
                              (CASE WHEN freq_rank < 0 THEN 0 WHEN freq_rank > 9999999 THEN 9999999 ELSE freq_rank END) * 10000000 +
                              id
                          ) AS rank_key
                   FROM (
                       SELECT id, lemma, lemma_lower, freq_rank
                       FROM words
                       WHERE id <= 8000
                         AND lemma = lemma_lower
                         AND pos IN ('noun', 'verb', 'adj', 'adv')
                         AND length(lemma) >= 4
                         AND lemma NOT GLOB '*[^a-z]*'
                         AND syllable_text IS NOT NULL AND TRIM(syllable_text) != ''
                         AND etymology_summary IS NOT NULL AND TRIM(etymology_summary) != ''
                   )
                   GROUP BY lemma_lower
                   ORDER BY rank_key ASC, lemma_lower ASC
                   LIMIT 365""",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { candidates += it }
                }
            }
            if (candidates.isEmpty()) {
                database.rawQuery(
                    """SELECT lemma,
                              MIN(
                                  (CASE WHEN lemma = lemma_lower THEN 0 ELSE 1 END) * 100000000000000 +
                                  (CASE WHEN freq_rank < 0 THEN 0 WHEN freq_rank > 9999999 THEN 9999999 ELSE freq_rank END) * 10000000 +
                                  id
                              ) AS rank_key
                       FROM words
                       WHERE id <= 8000
                       GROUP BY lemma_lower
                       ORDER BY rank_key ASC, lemma_lower ASC
                       LIMIT 365""",
                    null,
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { candidates += it }
                    }
                }
            }
            if (candidates.isEmpty()) return null
            val index = Math.floorMod(epochDay, candidates.size.toLong()).toInt()
            val chosen = candidates[index]
            cachedDailyPick = epochDay to chosen
            chosen
        }
    }

    /**
     * Opens the installed lexicon, copying and validating the bundled asset on first run.
     * An already-installed file is not re-validated here: it passed the same gate at
     * install time ([replaceDatabase]), and re-checking it on every open would
     * re-run `quick_check` over the whole asset per process start.
     *
     * If the installed file fails to open, it is retried once after a short
     * delay (SW-J1/SW-k1: a first open failure may be transient) and, if the
     * retry opens, probed with `PRAGMA quick_check` before it is served.
     * Only a file that fails the retry (or the probe) is quarantined to
     * `lexicon.db.bad` with the starter seed restored, and the event is
     * recorded for the UI via [peekQuarantineNotice] instead of failing
     * silently behind the generic starter-seed banner.
     *
     * PF-1 (PF-M1): timed as one `LexiForge.lexicon.open` slice — the
     * first-run asset copy + validation is the expensive case, and this is
     * where it shows up in Perfetto.
     */
    @Synchronized
    private fun ensureOpen(): LexiconDatabase? =
        PerfTrace.section("LexiForge.lexicon.open") { ensureOpenLocked() }

    @Synchronized
    private fun ensureOpenLocked(): LexiconDatabase? {
        if (db?.isOpen == true) return db
        val dbFile = File(context.filesDir, "lexicon.db")
        val backupFile = File(context.filesDir, "lexicon.db.bak")
        if (!dbFile.exists() && backupFile.exists()) {
            runCatching { moveAtomically(backupFile, dbFile) }
            // m24: a .bak written before the journal-mode guard (or by any
            // other path) may be WAL-mode; serving it would leave the next
            // swap without a safe rollback, and replaceDatabase() would
            // refuse to swap it at all. Discard it so the bundled asset
            // reinstalls below instead of serving an un-updatable DB.
            if (dbFile.exists() && readJournalMode(dbFile) != EXPECTED_JOURNAL_MODE) {
                Log.w("LexiconRepository", "Restored lexicon.db.bak is not DELETE journal mode; discarding it")
                runCatching { dbFile.delete() }
            }
        }
        if (!dbFile.exists() && !installBundledSeed(dbFile)) return null
        val opened = runCatching {
            openReadOnly(dbFile)
        }.getOrNull()
        if (opened != null) {
            db = opened
            rearmStaleQuarantineNotice()
            return opened
        }
        // SW-J1/SW-k1: the first open failed. An open failure is NOT proof of
        // corruption — a transient I/O error, file lock, or storage hiccup
        // fails openReadOnly exactly the same way, and SQLite's open carries
        // no reliable transient-vs-corrupt code on this path, so the retry
        // below IS the distinguisher: wait briefly, then try once more. If
        // the retry succeeds, no quarantine happens and nothing is lost.
        if (quarantineRetryDelayMs > 0L) {
            runCatching { Thread.sleep(quarantineRetryDelayMs) }
        }
        val retried = runCatching {
            openReadOnly(dbFile)
        }.getOrNull()
        if (retried != null) {
            // The file opened on retry: confirm it is actually readable
            // before serving it. A full `PRAGMA quick_check` cannot run on a
            // file that fails to open at all — the open is its precondition —
            // which is why it is not the first probe; but once the retry
            // open succeeds it is the real corruption check, and it runs
            // only on this failure path, never on a normal open. Cost is a
            // full scan of the asset (seconds on a 300 MB lexicon), paid
            // only when the first open already failed.
            val intact = runCatching {
                retried.rawQuery("PRAGMA quick_check", null).use { cursor ->
                    cursor.moveToFirst() && cursor.getString(0) == "ok" && !cursor.moveToNext()
                }
            }.getOrDefault(false)
            if (intact) {
                db = retried
                rearmStaleQuarantineNotice()
                return retried
            }
            runCatching { retried.close() }
            quarantine(dbFile, reason = "failed the SQLite integrity check after a retry")
        } else {
            // The retry open failed too, so no integrity probe can run: the
            // probe needs an open handle, and the file would not open. The
            // notice says so honestly ("could not be opened") instead of
            // claiming a corruption verdict the code never measured.
            quarantine(dbFile, reason = "could not be opened after a retry")
        }
        // The installed bytes are about to change (seed reinstall): drop every
        // cache built from the quarantined DB and bump the generation so
        // collecting VMs reload from the seed instead of serving stale
        // token-index / daily-pick / prefix-count state from the old file.
        invalidateLocked()
        if (!installBundledSeed(dbFile)) return null
        return runCatching {
            openReadOnly(dbFile)
        }.getOrNull().also { db = it }
    }

    /**
     * Moves the installed file to `lexicon.db.bad` and arms the one pending
     * quarantine notice so the splash, dossier banner, and Settings can tell
     * the user their download was set aside and the starter seed restored
     * (SW-J1/SW-k1). A previous `.bad` is replaced: only the latest
     * quarantined copy is kept.
     */
    private fun quarantine(dbFile: File, reason: String) {
        val quarantinedBytes = if (dbFile.exists()) dbFile.length() else 0L
        logWarn("Installed lexicon $reason; quarantining and reinstalling bundled seed")
        runCatching { moveAtomically(dbFile, File(context.filesDir, "lexicon.db.bad")) }
        pendingQuarantine = QuarantineEvent(quarantinedBytes = quarantinedBytes, reason = reason)
    }

    /**
     * A `lexicon.db.bad` left over from an earlier session (quarantine
     * happened, app restarted before any re-download) re-arms the notice so
     * the user is still told their download was set aside. Runs only on the
     * cold-start open path, never while the DB is already open. The size is
     * known; the original reason is not, so the notice says so.
     */
    private fun rearmStaleQuarantineNotice() {
        if (pendingQuarantine != null) return
        val badFile = File(context.filesDir, "lexicon.db.bad")
        if (badFile.exists()) {
            pendingQuarantine = QuarantineEvent(
                quarantinedBytes = badFile.length(),
                reason = "could not be opened on an earlier launch",
            )
        }
    }

    /** Copies + validates the bundled asset via a synced temp file. Caller holds no lock contract beyond @Synchronized ensureOpen. */
    private fun installBundledSeed(dbFile: File): Boolean {
        // Copy to a temp file first so a failed copy is never mistaken for a valid DB.
        val tmp = File(context.filesDir, "lexicon.db.tmp")
        return runCatching {
            context.assets.open("lexicon.db").use { input ->
                tmp.outputStream().use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            // LC-m11: verify the bundled asset against its hash sidecar
            // (assets/lexicon.db.sha256) before the validation gate ever
            // sees it. A missing/unreadable sidecar warns and proceeds —
            // the gate still applies — but a present sidecar that
            // mismatches fails the install, so a corrupt or stale asset
            // can never land as lexicon.db.
            verifyBundledSeedHash(tmp)
            // Validate the bundled copy with the same gate as a downloaded asset
            // (M11) before it is ever served: a stale or wrong-schema asset must
            // fail startup, not silently become the lexicon. Validating the temp
            // file keeps a rejected copy from ever landing as lexicon.db.
            openReadOnly(tmp).use { candidate ->
                validateOpenDatabase(candidate, source = "Bundled")
            }
            // X-m13 (folded into R2): atomic move instead of plain renameTo
            // — the temp file was already fd.sync()d after the copy above,
            // so the move is the only remaining non-atomic step. Falls back
            // to a plain move where the filesystem does not support it.
            try {
                Files.move(
                    tmp.toPath(),
                    dbFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), dbFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        }.onFailure { error ->
            logWarn("Bundled lexicon asset could not be installed", error)
            tmp.delete()
        }.getOrDefault(false)
    }

    /** LC-m11: SHA-256 hex of [file], streamed so the asset is never held whole in memory. */
    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    /**
     * LC-m11: expected SHA-256 of the bundled asset from its sidecar
     * (`assets/lexicon.db.sha256`, one lowercase hex digest — the
     * `sha256sum` format, first whitespace-delimited token). Null when
     * the sidecar is absent or unreadable: a missing sidecar is a
     * warning, not a failure (older assets shipped without one), so
     * installation still proceeds on the validation gate alone.
     */
    private fun readBundledSeedHash(): String? = runCatching {
        context.assets.open("lexicon.db.sha256").use { input ->
            input.bufferedReader().readText().trim().split(Regex("\\s+")).firstOrNull()
                ?.lowercase(Locale.ROOT)?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
        }
    }.getOrNull()

    /**
     * LC-m11: fail the install when a present sidecar disagrees with the
     * copied bytes. The [check] throws inside [installBundledSeed]'s
     * runCatching, so the temp file is deleted and nothing lands.
     */
    private fun verifyBundledSeedHash(tmp: File) {
        val expected = readBundledSeedHash()
        if (expected == null) {
            logWarn("Bundled lexicon has no readable lexicon.db.sha256 sidecar; proceeding on the validation gate alone (LC-m11)")
            return
        }
        val actual = sha256Hex(tmp)
        check(actual == expected) {
            "Bundled lexicon hash mismatch: expected $expected, got $actual"
        }
    }

    /**
     * MC-M8: reverse-dictionary search with an [offset] into the
     * rank-ordered results — the paging half of the row (the limit half
     * already existed). The offset is a row offset, not a stable cursor
     * token: ranks shift when the lexicon is swapped, so a caller paging
     * across a swap re-evaluates from offset 0. Negative offsets coerce
     * to 0; a non-positive [limit] still returns empty.
     */
    fun reverseSearch(query: String, limit: Int = 15, offset: Int = 0): List<Pair<WordId, String>> {
        return timedRead("reverseSearch") {
        if (limit <= 0) return emptyList()
        // Clamp before any `limit * 8` candidate arithmetic: an unbounded or
        // overflowing caller limit must never widen the scan.
        val safeLimit = limit.coerceAtMost(MAX_REVERSE_SEARCH_LIMIT)
        val safeOffset = offset.coerceAtLeast(0)
        val database = ensureOpen() ?: return emptyList()
        // Parameter binding prevents SQL injection, while quoting every token prevents FTS5 operator injection.
        // NFC-compose the query so decomposed (NFD) input matches the stored
        // composed (NFC) lemma_lower in the synonym leg's equality probe.
        val rawTokens = normalizeLookupLemma(query.trim())
            .split(Regex("[\\s,.;:!?()\\[\\]{}\"]+"))
            .map { it.trim('\'', '-') }
            .filter { it.isNotBlank() }
        if (rawTokens.isEmpty()) return emptyList()
        // TQ-m10: quoting neutralizes the boolean operators (OR/AND/NEAR/
        // NOT), but SQLite still reads a trailing `*` inside a quoted
        // phrase as a prefix operator and `^` as a phrase-start anchor
        // (verified against SQLite 3.45.1: MATCH '"warm*"' returns the
        // warm row), so strip both before quoting — a token carries no
        // lexical `*`/`^`. Without the strip the "no operator injection"
        // claim above is false for exactly those two characters.
        val tokens = rawTokens.filter { it !in STOPWORDS }.ifEmpty { rawTokens }
            .map { it.replace("*", "").replace("^", "") }
            .filter { it.isNotBlank() }
            // Bound per-token SQL probes (synonym lookup + FTS groups) on
            // pathological long queries.
            .take(MAX_REVERSE_SEARCH_TOKENS)
        if (tokens.isEmpty()) return emptyList()
        val groups = tokens.map { token ->
            val synonyms = mutableListOf<String>()
            runCatching {
                database.rawQuery(
                    """SELECT DISTINCT w2.lemma_lower
                       FROM words w1
                       JOIN ontology_edges o ON o.src_word_id = w1.id AND o.rel_type = 'SYN'
                       JOIN words w2 ON w2.id = o.dst_word_id
                       WHERE w1.lemma_lower = ? AND o.source != 'oewn'
                         AND w2.lemma_lower GLOB '[a-z]*' AND w2.lemma_lower NOT GLOB '*[^a-z-]*'
                       ORDER BY w2.freq_rank ASC
                       LIMIT 8""",
                    arrayOf(token),
                ).use { c ->
                    while (c.moveToNext()) {
                        val syn = c.getString(0)
                        if (!syn.isNullOrBlank() && syn != token) synonyms += syn
                    }
                }
            }
            (listOf(token) + synonyms).distinct()
        }
        if (!supportsFts5(database)) return reverseSearchLike(database, groups, safeLimit, safeOffset)
        val ftsQuery = groups.joinToString(" AND ") { group ->
            val quoted = group.map { term -> "\"${term.replace("\"", "\"\"")}\"" }
            if (quoted.size == 1) quoted[0] else "(${quoted.joinToString(" OR ")})"
        }
        val candidateLimit = maxOf(safeLimit * 8, 200)
        val results = mutableListOf<Pair<WordId, String>>()
        runCatching {
            // Materialize the inner FTS5 bm25(lexicon_fts) scan with LIMIT so SQLite does not
            // flatten bm25() into the outer GROUP BY aggregate, then dedupe by lemma_lower
            // preferring lowercase common words via a single composite MIN() rank key.
            database.rawQuery(
                """SELECT m.word_id, w.lemma,
                          MIN(
                              (CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END) * 1000.0 +
                              m.fts_bm25 +
                              (w.freq_rank / 10000.0) +
                              (m.word_id * 1e-9)
                          ) AS rank_key
                   FROM (
                       SELECT word_id, bm25(lexicon_fts) AS fts_bm25
                       FROM lexicon_fts
                       WHERE lexicon_fts MATCH ?
                       ORDER BY rank
                       LIMIT ?
                   ) m
                   JOIN words w ON w.id = m.word_id
                   GROUP BY w.lemma_lower
                   ORDER BY rank_key ASC
                   LIMIT ? OFFSET ?""",
                arrayOf(ftsQuery, candidateLimit.toString(), safeLimit.toString(), safeOffset.toString()),
            ).use { c ->
                while (c.moveToNext()) results += WordId(c.getLong(0)) to c.getString(1).orEmpty()
            }
        }.onFailure {
            // If a connection's reported capability is stale, ordinary sense lookup
            // remains usable; a broken FTS query must not crash the search UI.
            return reverseSearchLike(database, groups, safeLimit, safeOffset)
        }
        return results
        }
    }

    private fun reverseSearchLike(
        database: LexiconDatabase,
        groups: List<List<String>>,
        limit: Int,
        offset: Int,
    ): List<Pair<WordId, String>> = runCatching {
        val where = groups.joinToString(" AND ") { group ->
            group.joinToString(" OR ", prefix = "(", postfix = ")") {
                "LOWER(s.definition) LIKE ? ESCAPE '\\'"
            }
        }
        val arguments = groups.flatten().map { term ->
            "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        } + limit.toString() + offset.toString()
        val results = mutableListOf<Pair<WordId, String>>()
        database.rawQuery(
            """SELECT w.id, w.lemma,
                      MIN(
                          (CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END) * 100000000000000 +
                          (CASE WHEN w.freq_rank < 0 THEN 0 WHEN w.freq_rank > 9999999 THEN 9999999 ELSE w.freq_rank END) * 10000000 +
                          w.id
                      ) AS rank_key
               FROM senses s JOIN words w ON w.id = s.word_id
               WHERE $where
               GROUP BY w.lemma_lower
               ORDER BY rank_key ASC
               LIMIT ? OFFSET ?""",
            arguments.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) results += WordId(cursor.getLong(0)) to cursor.getString(1).orEmpty()
        }
        results
    }.getOrDefault(emptyList())

    fun lookupDossier(lemma: String): WordDossier? {
        return timedRead("lookupDossier") {
        val database = ensureOpen() ?: return null
        database.rawQuery(
            """SELECT id, lemma, pos, ipa, syllable_text, syllable_count, stress_pattern, first_era, etymology_summary
               FROM words
               WHERE lemma_lower = ?
               ORDER BY CASE WHEN lemma = lemma_lower THEN 0 ELSE 1 END ASC, freq_rank ASC, id ASC
               LIMIT 1""",
            arrayOf(normalizeLookupLemma(lemma)),
        ).use { c ->
            if (!c.moveToFirst()) return null
            val wid = c.getLong(0)
            val senses = mutableListOf<WordSense>()
            database.rawQuery(
                "SELECT sense_order, definition, tags, example FROM senses WHERE word_id = ? ORDER BY sense_order",
                arrayOf(wid.toString()),
            ).use { sc ->
                while (sc.moveToNext()) {
                    senses += WordSense(
                        order = sc.getInt(0),
                        definition = sc.getString(1).orEmpty(),
                        tags = sc.getString(2)?.split("|")?.filter { it.isNotBlank() } ?: emptyList(),
                        example = sc.getString(3),
                    )
                }
            }
            val morphemes = mutableListOf<MorphemePart>()
            database.rawQuery(
                """SELECT m.form, m.kind, m.meaning
                   FROM word_morphemes wm JOIN morphemes m ON m.id = wm.morpheme_id
                   WHERE wm.word_id = ? ORDER BY wm.position""",
                arrayOf(wid.toString()),
            ).use { mc ->
                while (mc.moveToNext()) {
                    morphemes += MorphemePart(mc.getString(0).orEmpty(), mc.getString(1).orEmpty(), mc.getString(2))
                }
            }
            val doublets = mutableListOf<String>()
            database.rawQuery(
                // PF-m9 + SQ-m3: UNION ALL over the two orientations
                // instead of one OR-branch. The a-arm SEARCHes the PK
                // covering index (word_id_a = ?); the b-arm SEARCHes
                // idx_doublet_b (see etl/test_query_plans.py). The GROUP
                // BY dedupes a word reachable from both arms (or a
                // self-pair).
                """SELECT w.lemma,
                          MIN(
                              (CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END) * 100000000000000 +
                              (CASE WHEN w.freq_rank < 0 THEN 0 WHEN w.freq_rank > 9999999 THEN 9999999 ELSE w.freq_rank END) * 10000000 +
                              w.id
                          ) AS rank_key
                   FROM (
                       SELECT d.word_id_b AS other_id FROM doublet_pairs d WHERE d.word_id_a = ?
                       UNION ALL
                       SELECT d.word_id_a AS other_id FROM doublet_pairs d WHERE d.word_id_b = ?
                   ) p
                   JOIN words w ON w.id = p.other_id
                   GROUP BY w.lemma_lower
                   ORDER BY rank_key ASC""",
                arrayOf(wid.toString(), wid.toString()),
            ).use { dc ->
                while (dc.moveToNext()) doublets += dc.getString(0).orEmpty()
            }

            return WordDossier(
                id = WordId(wid),
                lemma = c.getString(1).orEmpty(),
                pos = c.getString(2).orEmpty(),
                ipa = c.getString(3),
                syllableText = c.getString(4),
                syllableCount = if (c.isNull(5)) null else c.getInt(5),
                stressPattern = c.getString(6),
                firstEra = c.getString(7),
                etymologySummary = c.getString(8),
                senses = senses,
                morphemes = morphemes,
                doublets = doublets,
            )
        }
        }
    }

    /**
     * PF-3: bulk syllable-count lookup — one `IN (...)` query per chunk
     * instead of one [lookupDossier] (a full dossier query: word row +
     * senses + morphemes + doublets) per lyric word. The lyric path
     * ([LyricSyllableCounter.countBulk]) only needs `syllable_count`, so
     * this is the narrow bulk API the N+1 actually needs; callers that
     * need full dossiers keep using [lookupDossier] per word.
     *
     * Ranking mirrors [lookupDossier]/[findRhymes]: same-lemma rows dedupe
     * by the repo's rank key (lowercase lemma, then freq_rank, then id),
     * relying on SQLite's MIN()-aggregate bare-column rule exactly as
     * [findRhymes] already does. Input is lowercased (Locale.ROOT),
     * blanked and deduped first; chunks of [MAX_BULK_LOOKUP_WORDS] keep
     * the bind count well under SQLite's variable limit. Words with no
     * row are absent from the map; words with a NULL syllable_count map
     * to null (unknown — the caller estimates). Returns empty without
     * touching the DB when the input is empty or the lexicon is closed.
     */
    fun lookupSyllableCounts(words: Collection<String>): Map<String, Int?> {
        val wanted = words.map { normalizeLookupLemma(it) }
            .filter { it.isNotBlank() }.toSet()
        if (wanted.isEmpty()) return emptyMap()
        return timedRead("lookupSyllableCounts") {
            val database = ensureOpen() ?: return emptyMap()
            val out = mutableMapOf<String, Int?>()
            for (chunk in wanted.chunked(MAX_BULK_LOOKUP_WORDS)) {
                val placeholders = chunk.joinToString(",") { "?" }
                database.rawQuery(
                    """SELECT lemma_lower, syllable_count,
                              MIN(
                                  (CASE WHEN lemma = lemma_lower THEN 0 ELSE 1 END) * 100000000000000 +
                                  (CASE WHEN freq_rank < 0 THEN 0 WHEN freq_rank > 9999999 THEN 9999999 ELSE freq_rank END) * 10000000 +
                                  id
                              ) AS rank_key
                       FROM words
                       WHERE lemma_lower IN ($placeholders)
                       GROUP BY lemma_lower""",
                    chunk.toTypedArray(),
                ).use { c ->
                    while (c.moveToNext()) {
                        out[c.getString(0).orEmpty()] = if (c.isNull(1)) null else c.getInt(1)
                    }
                }
            }
            out
        }
    }

    fun findRhymes(lemma: String, syllables: Int? = null, limit: Int = 60): List<RhymeMatch> {
        return timedRead("findRhymes") {
        // Non-positive limits are empty (never SQLite's -1 = "no limit");
        // positive limits clamp to the documented maximum.
        if (limit <= 0) return emptyList()
        val safeLimit = limit.coerceAtMost(MAX_RHYME_LIMIT)
        val database = ensureOpen() ?: return emptyList()
        var pri = ""
        var tail = ""
        var vow = ""
        database.rawQuery(
            """SELECT p.rhyme_key_primary, p.rhyme_key_tail, p.tail_vowels
               FROM phonetics p JOIN words w ON w.id = p.word_id
               WHERE w.lemma_lower = ?
               ORDER BY CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END ASC, w.freq_rank ASC, p.pron_variant ASC
               LIMIT 1""",
            arrayOf(normalizeLookupLemma(lemma)),
        ).use { c ->
            if (!c.moveToFirst()) return emptyList()
            pri = c.getString(0).orEmpty()
            tail = c.getString(1).orEmpty()
            vow = c.getString(2).orEmpty()
        }

        val sylFilter = if (syllables != null) "AND w.syllable_count = ?" else ""
        val arguments = mutableListOf(pri, tail, pri, tail, vow, normalizeLookupLemma(lemma))
        if (syllables != null) arguments += syllables.toString()
        arguments += safeLimit.toString()
        val out = mutableListOf<RhymeMatch>()
        database.rawQuery(
            """SELECT id, lemma, syllable_count, stress_pattern, tier,
                      MIN(
                          tier * 1000000000000000 +
                          is_upper * 100000000000000 +
                          freq_clamped * 10000000 +
                          id
                      ) AS rank_key
               FROM (
                   SELECT w.id AS id,
                          w.lemma AS lemma,
                          w.lemma_lower AS lemma_lower,
                          w.syllable_count AS syllable_count,
                          w.stress_pattern AS stress_pattern,
                          CASE WHEN p.rhyme_key_primary = ? THEN 1
                               WHEN p.rhyme_key_tail = ? THEN 2
                               ELSE 3 END AS tier,
                          CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END AS is_upper,
                          CASE WHEN w.freq_rank < 0 THEN 0
                               WHEN w.freq_rank > 9999999 THEN 9999999
                               ELSE w.freq_rank END AS freq_clamped
                   FROM phonetics p
                   JOIN words w ON w.id = p.word_id
                   WHERE (p.rhyme_key_primary = ? OR p.rhyme_key_tail = ? OR p.tail_vowels = ?)
                     AND w.lemma_lower != ?
                     $sylFilter
               )
               GROUP BY lemma_lower
               ORDER BY rank_key ASC
               LIMIT ?""",
            arguments.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) {
                val tier = when (c.getInt(4)) {
                    1 -> RhymeTier.PERFECT
                    2 -> RhymeTier.TAIL
                    else -> RhymeTier.SLANT
                }
                out += RhymeMatch(
                    wordId = WordId(c.getLong(0)),
                    lemma = c.getString(1).orEmpty(),
                    syllableCount = if (c.isNull(2)) null else c.getInt(2),
                    stressPattern = c.getString(3),
                    tier = tier,
                )
            }
        }
        return out
        }
    }

    fun traceEtymology(wordId: WordId): List<EtymologyNode> {
        return timedRead("traceEtymology") {
        val database = ensureOpen() ?: return emptyList()
        val out = mutableListOf<EtymologyNode>()
        database.rawQuery(
            // KG-P1: `path` + instr() cycle guard. UNION ALL dedupes nothing
            // across depths (same node at a different depth is a different
            // row), so without the guard a cyclic edge set re-walks forever
            // up to the depth cap, materializing duplicates. Depth stays 10:
            // etymology chains run word -> ... -> PIE and the seed test pins
            // a 3-hop chain the book's < 3 would truncate. LIMIT 100 bounds
            // materialization; Kotlin-side dedup (min depth per node) stays.
            """WITH RECURSIVE lineage(node_id, parent_id, rel_type, depth, path) AS (
                   SELECT e.child_id, e.parent_id, e.rel_type, 1, ',' || e.child_id || ',' || e.parent_id || ','
                   FROM etymology_edges e
                   JOIN etymology_nodes n ON n.id = e.child_id
                   WHERE n.word_id = ?
                   UNION ALL
                   SELECT e.child_id, e.parent_id, e.rel_type, l.depth + 1, l.path || e.parent_id || ','
                   FROM etymology_edges e
                   JOIN lineage l ON e.child_id = l.parent_id
                   WHERE l.depth < 10 AND instr(l.path, ',' || e.parent_id || ',') = 0
               )
               SELECT p.id, l.depth, l.rel_type, p.lang_code, p.era_label, p.lemma, p.gloss, p.word_id
               FROM lineage l JOIN etymology_nodes p ON p.id = l.parent_id
               LIMIT 100""",
            arrayOf(wordId.value.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out += EtymologyNode(
                    id = EtymologyNodeId(c.getLong(0)),
                    depth = c.getInt(1),
                    relType = c.getString(2).orEmpty(),
                    langCode = c.getString(3).orEmpty(),
                    eraLabel = c.getString(4).orEmpty(),
                    lemma = c.getString(5).orEmpty(),
                    gloss = c.getString(6),
                    wordId = if (c.isNull(7)) null else WordId(c.getLong(7)),
                )
            }
        }
        // Converging DAGs can reach the same ancestor at several depths; keep the
        // shallowest occurrence so UI lists keyed by node id never see duplicates.
        return out.groupBy { it.id }.values
            .map { nodes -> nodes.minByOrNull { it.depth }!! }
            .sortedWith(compareBy<EtymologyNode>({ it.depth }, { it.id.value }))
        }
    }

    fun getOntology(wordId: WordId, relation: String): List<OntologyNeighbor> {
        return timedRead("getOntology") {
        val database = ensureOpen() ?: return emptyList()
        val out = mutableListOf<OntologyNeighbor>()
        database.rawQuery(
            """SELECT id, lemma, rel_type,
                      MIN(
                          is_upper * 100000000000000 +
                          freq_clamped * 10000000 +
                          id
                      ) AS rank_key
               FROM (
                   SELECT w.id AS id,
                          w.lemma AS lemma,
                          w.lemma_lower AS lemma_lower,
                          o.rel_type AS rel_type,
                          CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END AS is_upper,
                          CASE WHEN w.freq_rank < 0 THEN 0
                               WHEN w.freq_rank > 9999999 THEN 9999999
                               ELSE w.freq_rank END AS freq_clamped
                   FROM ontology_edges o
                   JOIN words w ON w.id = o.dst_word_id
                   WHERE o.src_word_id = ? AND o.rel_type = ?
               )
               GROUP BY lemma_lower
               ORDER BY rank_key ASC
               LIMIT 40""",
            arrayOf(wordId.value.toString(), relation),
        ).use { c ->
            while (c.moveToNext()) {
                out += OntologyNeighbor(WordId(c.getLong(0)), c.getString(1).orEmpty(), c.getString(2).orEmpty())
            }
        }
        return out
        }
    }

    // ------------------------------------------------------------------
    // L3 (backlinks): the inverse of the forward links above. Backlinks
    // cover the stored edges only — ontology + etymology + doublet
    // (DQ6). Rhyme is deliberately NOT a leg: rhymes are computed by
    // phonetics key equality, not stored edges, and phonetic similarity
    // is not a reference — the dossier already has its own Rhymes
    // section. Every function below mirrors the getOntology shape
    // (timedRead, ensureOpen() null -> empty, arrayOf(...) text binds,
    // .use { } cursor).
    // ------------------------------------------------------------------

    /**
     * L3: the word ids a backlink to [wordId] may target. There is no
     * alias table in the lexicon schema, so the alias set is the only
     * alias-like data that exists (DQ3): every word id sharing the
     * word's `lemma_lower` (multi-POS spellings of the same lemma) plus
     * the word's SYN neighbours in both directions. Callers feed the
     * returned set into the inverse join in [getBacklinks] /
     * [getUnlinkedMentions] / [getBacklinkCount] instead of the single id.
     */
    fun resolveBacklinkTargetIds(wordId: WordId): Set<WordId> {
        return timedRead("resolveBacklinkTargetIds") {
            val database = ensureOpen() ?: return emptySet()
            resolveBacklinkTargetIdsLocked(database, wordId)
        }
    }

    /**
     * [resolveBacklinkTargetIds] without the [timedRead] wrapper: the
     * backlink queries call this inside their own timedRead (each source
     * manages its own locking; timedRead never nests — see
     * [searchCascade]).
     */
    private fun resolveBacklinkTargetIdsLocked(database: LexiconDatabase, wordId: WordId): Set<WordId> {
        return sameLemmaWordIdsLocked(database, wordId) + synNeighbourIdsLocked(database, wordId)
    }

    /** The word's SYN neighbours in both directions (the alias half of DQ3). */
    private fun synNeighbourIdsLocked(database: LexiconDatabase, wordId: WordId): Set<WordId> {
        val out = mutableSetOf<WordId>()
        val idArg = wordId.value.toString()
        database.rawQuery(
            """SELECT dst_word_id FROM ontology_edges WHERE src_word_id = ? AND rel_type = 'SYN'
               UNION
               SELECT src_word_id FROM ontology_edges WHERE dst_word_id = ? AND rel_type = 'SYN'""",
            arrayOf(idArg, idArg),
        ).use { c ->
            while (c.moveToNext()) out += WordId(c.getLong(0))
        }
        return out
    }

    /**
     * The word's own ids: every `words.id` sharing its `lemma_lower`
     * (multi-POS spellings of one lemma). This is the self set for the
     * backlink queries — an edge from one spelling/POS of the word to
     * another is still the word referring to itself. SYN neighbours are
     * NOT self: they are distinct words that merely count as alias
     * targets for incoming edges, so they stay eligible referrers (a
     * SYN neighbour that links to the word is a genuine backlink).
     */
    private fun sameLemmaWordIdsLocked(database: LexiconDatabase, wordId: WordId): Set<WordId> {
        val out = mutableSetOf<WordId>()
        database.rawQuery(
            """SELECT id FROM words
               WHERE lemma_lower = (SELECT lemma_lower FROM words WHERE id = ?)""",
            arrayOf(wordId.value.toString()),
        ).use { c ->
            while (c.moveToNext()) out += WordId(c.getLong(0))
        }
        return out
    }

    /** Sorted target ids as `?, ?, ...` placeholders plus their bound args. */
    private fun backlinkTargetBinds(targets: Set<WordId>): Pair<String, List<String>> {
        val sorted = targets.sortedBy { it.value }
        return sorted.joinToString(",") { "?" } to sorted.map { it.value.toString() }
    }

    /** ` AND <column> NOT IN (?, ...)` for a non-empty exclusion set, else "". */
    private fun excludedClause(excluded: Set<WordId>, column: String): String =
        if (excluded.isEmpty()) "" else " AND $column NOT IN (${excluded.joinToString(",") { "?" }})"

    /**
     * L3: the stored forward edges pointing at a target id, as
     * (referrer id, rel_type) rows. Three legs, one per stored edge
     * kind — ontology (any rel_type), etymology (a child node of one of
     * the target's nodes; `etymology_edges` point child -> parent, so
     * the referrer is the child node's word), and doublet (the other
     * side of the pair, rel_type 'DOUBLET' — `doublet_pairs` carries no
     * rel_type of its own). [targetPlaceholders] is interpolated five
     * times (once per IN list); callers pass the matching args five
     * times, in order. The doublet leg's CASE is wrapped in
     * CAST(... AS INTEGER): a bare CASE has no column affinity, so a
     * TEXT-bound id ('15') never equals the INTEGER it produces and
     * the relation lookup (Q2, `u.src_id IN (...)`) silently drops
     * every doublet referrer. CAST gives the leg INTEGER affinity, so
     * the text binds convert (verified against a SQLite fixture).
     */
    private fun backlinkEdgeUnionSql(targetPlaceholders: String): String = """
        SELECT o.src_word_id AS src_id, o.rel_type AS rel_type
        FROM ontology_edges o
        WHERE o.dst_word_id IN ($targetPlaceholders)
        UNION ALL
        SELECT n.word_id AS src_id, e.rel_type AS rel_type
        FROM etymology_edges e
        JOIN etymology_nodes p ON p.id = e.parent_id
        JOIN etymology_nodes n ON n.id = e.child_id
        WHERE p.word_id IN ($targetPlaceholders) AND n.word_id IS NOT NULL
        UNION ALL
        SELECT CAST(CASE WHEN d.word_id_a IN ($targetPlaceholders) THEN d.word_id_b ELSE d.word_id_a END AS INTEGER) AS src_id, 'DOUBLET' AS rel_type
        FROM doublet_pairs d
        WHERE d.word_id_a IN ($targetPlaceholders) OR d.word_id_b IN ($targetPlaceholders)
    """

    /**
     * L3: direct backlinks to [wordId] — one [BacklinkReferrer] per
     * referring word, `edgeCount` = its total stored edges into any
     * alias target, `relation` = the rel_type with the highest edge
     * count for that referrer (ties broken by rel_type ascending, so
     * the choice is deterministic). Ordered by edgeCount descending,
     * lemma ascending, at most 40 rows — the same bound as
     * [getOntology].
     *
     * Self-links are excluded against the word's own ids (see
     * [sameLemmaWordIdsLocked]), not against the whole expanded target
     * set. No hidden/deleted flag exists on any lexicon table, so the
     * stored hidden set is empty in v1 and "no hidden entry" holds
     * vacuously (DQ4); [excludedWordIds] is the caller-supplied
     * exclusion (per-word filter exclude list).
     *
     * Two queries, not one: the first takes the top 40 referrers by
     * total edge count with the LIMIT applied after GROUP BY so the
     * counts are exact, and the second resolves the most frequent
     * rel_type for exactly those referrers. A single query would have
     * to materialize every (referrer, rel_type) pair unbounded to get
     * exact totals, and the window-function shape for it is not worth
     * the driver-version risk.
     */
    fun getBacklinks(wordId: WordId, excludedWordIds: Set<WordId> = emptySet()): List<BacklinkReferrer> {
        return timedRead("getBacklinks") {
            val database = ensureOpen() ?: return emptyList()
            val selfIds = sameLemmaWordIdsLocked(database, wordId)
            if (selfIds.isEmpty()) return emptyList()
            val targets = selfIds + synNeighbourIdsLocked(database, wordId)
            val (placeholders, targetArgs) = backlinkTargetBinds(targets)
            val unionArgs = targetArgs + targetArgs + targetArgs + targetArgs + targetArgs
            val selfArgs = selfIds.map { it.value.toString() }
            val selfPlaceholders = selfArgs.joinToString(",") { "?" }
            val excludedArgs = excludedWordIds.map { it.value.toString() }
            // (1) Top 40 referrers by total edge count.
            val top = mutableListOf<Triple<WordId, String, Int>>()
            database.rawQuery(
                """SELECT u.src_id, w.lemma, COUNT(*) AS edge_count
                   FROM (${backlinkEdgeUnionSql(placeholders)}) u
                   JOIN words w ON w.id = u.src_id
                   WHERE u.src_id NOT IN ($selfPlaceholders)${excludedClause(excludedWordIds, "u.src_id")}
                   GROUP BY u.src_id, w.lemma
                   ORDER BY edge_count DESC, w.lemma ASC
                   LIMIT 40""",
                (unionArgs + selfArgs + excludedArgs).toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    top += Triple(WordId(c.getLong(0)), c.getString(1).orEmpty(), c.getInt(2))
                }
            }
            if (top.isEmpty()) return emptyList()
            // (2) The most frequent rel_type per top referrer. Rows arrive
            // cnt DESC, rel_type ASC, so the first row per referrer wins.
            val topIds = top.map { it.first }
            val topPlaceholders = topIds.joinToString(",") { "?" }
            val topArgs = topIds.map { it.value.toString() }
            val relationById = mutableMapOf<WordId, String>()
            database.rawQuery(
                """SELECT u.src_id, u.rel_type, COUNT(*) AS cnt
                   FROM (${backlinkEdgeUnionSql(placeholders)}) u
                   WHERE u.src_id IN ($topPlaceholders)
                   GROUP BY u.src_id, u.rel_type
                   ORDER BY cnt DESC, u.rel_type ASC""",
                (unionArgs + topArgs).toTypedArray(),
            ).use { c ->
                while (c.moveToNext()) {
                    val id = WordId(c.getLong(0))
                    if (id !in relationById) relationById[id] = c.getString(1).orEmpty()
                }
            }
            top.map { (id, lemma, edgeCount) ->
                BacklinkReferrer(id, lemma, relationById[id].orEmpty(), edgeCount)
            }
        }
    }

    /**
     * L3: cheap count-gate for the backlink sections — the number of
     * distinct words referring to [wordId] (lexicon stored edges only;
     * user edges are merged in the ViewModel). The sections render only
     * when this is positive, so a zero-count word pays no list-build
     * cost (DQ8).
     */
    fun getBacklinkCount(wordId: WordId): Int {
        return timedRead("getBacklinkCount") {
            val database = ensureOpen() ?: return 0
            val selfIds = sameLemmaWordIdsLocked(database, wordId)
            if (selfIds.isEmpty()) return 0
            val targets = selfIds + synNeighbourIdsLocked(database, wordId)
            val (placeholders, targetArgs) = backlinkTargetBinds(targets)
            val unionArgs = targetArgs + targetArgs + targetArgs + targetArgs + targetArgs
            val selfArgs = selfIds.map { it.value.toString() }
            val selfPlaceholders = selfArgs.joinToString(",") { "?" }
            var count = 0
            database.rawQuery(
                """SELECT COUNT(DISTINCT u.src_id)
                   FROM (${backlinkEdgeUnionSql(placeholders)}) u
                   WHERE u.src_id NOT IN ($selfPlaceholders)""",
                (unionArgs + selfArgs).toTypedArray(),
            ).use { c ->
                if (c.moveToFirst()) count = c.getInt(0)
            }
            count
        }
    }

    /**
     * L3: plain-text occurrences of [lemma] in other entries'
     * definitions that are not links yet. Found via the FTS5 index
     * (`lexicon_fts` covers lemma + definitions only), so mentions
     * inside examples are invisible to this query — a recorded
     * limitation, not widened with a LIKE scan (BUILD-NOTES §4). The
     * two lists are disjoint by construction: a source that already
     * links to the word (any stored edge kind, into any alias target)
     * is excluded here, as are the word itself, same-lemma other-POS
     * rows, and [excludedWordIds]. `snippet` is the FTS5
     * definitions-column snippet around the match (column 2: word_id
     * is 0, lemma is 1, definitions is 2). FTS5 columns carry no
     * affinity, so a TEXT-bound id never equals an INTEGER word_id:
     * the `<> ?` self-exclusion and the `excludedWordIds` clause
     * below CAST the column to INTEGER first, or exclusions silently
     * match nothing (verified against a SQLite fixture).
     *
     * An FTS5 failure (e.g. a lemma that tokenizes to nothing) returns
     * an empty list with a warning, never a LIKE fallback: the
     * definitions-only scope above is the contract, and a text scan
     * would silently widen it.
     */
    fun getUnlinkedMentions(wordId: WordId, lemma: String, excludedWordIds: Set<WordId> = emptySet()): List<UnlinkedMention> {
        if (lemma.isBlank()) return emptyList()
        return timedRead("getUnlinkedMentions") {
            val database = ensureOpen() ?: return emptyList()
            val targets = resolveBacklinkTargetIdsLocked(database, wordId)
            if (targets.isEmpty()) return emptyList()
            val (placeholders, targetArgs) = backlinkTargetBinds(targets)
            val unionArgs = targetArgs + targetArgs + targetArgs + targetArgs + targetArgs
            val excludedArgs = excludedWordIds.map { it.value.toString() }
            // Quote the lemma as one FTS5 phrase (embedded quotes doubled,
            // same escape as reverseSearch's token quoting) so FTS5
            // operators in a lemma can never change the query shape.
            val phrase = "\"${normalizeLookupLemma(lemma).replace("\"", "\"\"")}\""
            val out = mutableListOf<UnlinkedMention>()
            runCatching {
                database.rawQuery(
                    """SELECT lexicon_fts.word_id, w.lemma,
                              snippet(lexicon_fts, 2, '<b>', '</b>', '…', 20)
                       FROM lexicon_fts
                       JOIN words w ON w.id = lexicon_fts.word_id
                       WHERE lexicon_fts MATCH ?
                         AND CAST(lexicon_fts.word_id AS INTEGER) <> ?
                         AND w.lemma_lower <> ?
                         AND lexicon_fts.word_id NOT IN (
                             SELECT src_word_id FROM ontology_edges WHERE dst_word_id IN ($placeholders))
                         AND lexicon_fts.word_id NOT IN (
                             SELECT n.word_id
                             FROM etymology_edges e
                             JOIN etymology_nodes p ON p.id = e.parent_id
                             JOIN etymology_nodes n ON n.id = e.child_id
                             WHERE p.word_id IN ($placeholders) AND n.word_id IS NOT NULL)
                         AND lexicon_fts.word_id NOT IN (
                             SELECT CASE WHEN d.word_id_a IN ($placeholders) THEN d.word_id_b ELSE d.word_id_a END
                             FROM doublet_pairs d
                             WHERE d.word_id_a IN ($placeholders) OR d.word_id_b IN ($placeholders))
                         ${excludedClause(excludedWordIds, "CAST(lexicon_fts.word_id AS INTEGER)")}
                       LIMIT 40""",
                    (listOf(phrase, wordId.value.toString(), normalizeLookupLemma(lemma)) + unionArgs + excludedArgs).toTypedArray(),
                ).use { c ->
                    while (c.moveToNext()) {
                        out += UnlinkedMention(WordId(c.getLong(0)), c.getString(1).orEmpty(), c.getString(2).orEmpty())
                    }
                }
            }.onFailure { logWarn("Unlinked-mention FTS query failed for lemma \"$lemma\"", it) }
            out
        }
    }

    /**
     * L3: the effective references of [wordId] (DQ5) — the transitive
     * closure of its forward stored edges (ontology out-edges,
     * etymology parent words via its nodes, doublet partners on either
     * side; NOT rhyme) plus, through the same closure, the effective
     * references of each etymology-ancestor word: an ancestor word is
     * itself reached by a forward etymology edge, so one breadth-first
     * walk over the combined forward relation computes the union
     * directly. Traversal never includes, and never expands through, an
     * [excludedWordIds] word — so references under an excluded unit do
     * not satisfy includes for ancestors — and stops at
     * [MAX_EFFECTIVE_REFERENCE_NODES] visited nodes. The word itself is
     * the traversal root, never one of its own references. The visited
     * set is also the cycle guard: a cyclic edge set terminates because
     * a visited id is never queued twice.
     */
    fun getEffectiveReferences(wordId: WordId, excludedWordIds: Set<WordId> = emptySet()): Set<WordId> {
        return timedRead("getEffectiveReferences") {
            val database = ensureOpen() ?: return emptySet()
            val visited = mutableSetOf(wordId)
            val out = mutableSetOf<WordId>()
            val frontier = ArrayDeque<WordId>()
            frontier += wordId
            while (frontier.isNotEmpty() && visited.size < MAX_EFFECTIVE_REFERENCE_NODES) {
                val current = frontier.removeFirst()
                val arg = current.value.toString()
                database.rawQuery(
                    """SELECT dst_word_id FROM ontology_edges WHERE src_word_id = ?
                       UNION ALL
                       SELECT pn.word_id
                       FROM etymology_nodes n
                       JOIN etymology_edges e ON e.child_id = n.id
                       JOIN etymology_nodes pn ON pn.id = e.parent_id
                       WHERE n.word_id = ? AND pn.word_id IS NOT NULL
                       UNION ALL
                       SELECT CASE WHEN word_id_a = ? THEN word_id_b ELSE word_id_a END
                       FROM doublet_pairs
                       WHERE word_id_a = ? OR word_id_b = ?""",
                    arrayOf(arg, arg, arg, arg, arg),
                ).use { c ->
                    while (c.moveToNext()) {
                        val next = WordId(c.getLong(0))
                        if (next in visited || next in excludedWordIds) continue
                        if (visited.size >= MAX_EFFECTIVE_REFERENCE_NODES) break
                        visited += next
                        out += next
                        frontier += next
                    }
                }
            }
            out
        }
    }

    /**
     * Walks DOWNWARD from any ancestor/PIE node to all linked modern English words.
     * etymology_edges point child -> parent, so descendants are joined on parent_id.
     *
     * PF-2 (PF-M15): [limit] bounds the materialization in SQL — applied
     * after GROUP BY / ORDER BY so dedup happens first. The default 100
     * bounds the previously unbounded callers; callers that used to
     * truncate in Kotlin pass their old counts instead. The cycle guard
     * for this CTE is KG-P1's, not this plan's.
     */
    fun findRootCousins(etymNodeId: EtymologyNodeId, maxDepth: Int = 10, limit: Int = DEFAULT_COUSIN_LIMIT): List<EtymologyNode> {
        if (limit <= 0) return emptyList()
        val safeLimit = limit.coerceAtMost(MAX_COUSIN_LIMIT)
        val safeDepth = maxDepth.coerceIn(0, MAX_COUSIN_DEPTH)
        return timedRead("findRootCousins") {
        val database = ensureOpen() ?: return emptyList()
        val out = mutableListOf<EtymologyNode>()
        database.rawQuery(
            // KG-P1: `path` + instr() cycle guard (see traceEtymology above).
            // `limit` applies after GROUP BY so lemma dedup happens first.
            """WITH RECURSIVE descendants(node_id, rel_type, depth, path) AS (
                   SELECT ?, '', 0, ',' || ? || ','
                   UNION ALL
                   SELECT e.child_id, e.rel_type, d.depth + 1, d.path || e.child_id || ','
                   FROM etymology_edges e JOIN descendants d ON e.parent_id = d.node_id
                   WHERE d.depth < ? AND instr(d.path, ',' || e.child_id || ',') = 0
               )
               SELECT id, depth, rel_type, lang_code, era_label, lemma, gloss, word_id,
                      MIN(
                          depth * 1000000000000000 +
                          is_upper * 100000000000000 +
                          freq_clamped * 10000000 +
                          id
                      ) AS rank_key
               FROM (
                   SELECT n.id AS id,
                          d.depth AS depth,
                          d.rel_type AS rel_type,
                          n.lang_code AS lang_code,
                          n.era_label AS era_label,
                          COALESCE(w.lemma, n.lemma) AS lemma,
                          COALESCE(w.lemma_lower, LOWER(n.lemma)) AS lemma_lower,
                          n.gloss AS gloss,
                          n.word_id AS word_id,
                          CASE WHEN COALESCE(w.lemma, n.lemma) = COALESCE(w.lemma_lower, LOWER(n.lemma)) THEN 0 ELSE 1 END AS is_upper,
                          CASE WHEN COALESCE(w.freq_rank, 999999) < 0 THEN 0
                               WHEN COALESCE(w.freq_rank, 999999) > 9999999 THEN 9999999
                               ELSE COALESCE(w.freq_rank, 999999) END AS freq_clamped
                   FROM descendants d
                   JOIN etymology_nodes n ON n.id = d.node_id
                   LEFT JOIN words w ON w.id = n.word_id
                   WHERE d.depth > 0 AND n.word_id IS NOT NULL
               )
               GROUP BY lemma_lower
               ORDER BY rank_key ASC, lemma_lower ASC
               LIMIT ?""",
            arrayOf(etymNodeId.value.toString(), etymNodeId.value.toString(), safeDepth.toString(), safeLimit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out += EtymologyNode(
                    id = EtymologyNodeId(c.getLong(0)),
                    depth = c.getInt(1),
                    relType = c.getString(2).orEmpty(),
                    langCode = c.getString(3).orEmpty(),
                    eraLabel = c.getString(4).orEmpty(),
                    lemma = c.getString(5).orEmpty(),
                    gloss = c.getString(6),
                    wordId = if (c.isNull(7)) null else WordId(c.getLong(7)),
                )
            }
        }
        return out
        }
    }

    // ------------------------------------------------------------------
    // REA Q4 — Cheapest-token-first multi-word search.
    //
    // Design source: QuickDic (rdoeffinger/Dictionary, Apache-2.0,
    // `Dictionary/Index.java` — `multiWordSearch` :457,
    // `getUpperBoundOnRowsStartingWith` :429, `MAX_SEARCH_ROWS` :425,
    // `RowMatchType.java`), pinned at commit
    // 0f837292e3d125877afb5eabb4b948e8fe4d43b9. Attribution kept per
    // Apache-2.0 §4(a): the design below is an ADAPTATION of QuickDic's
    // query-planning design, not a code lift — QuickDic searches a
    // memory-mapped binary sorted-token index with no SQLite at all, while
    // LexiForge's lexicon is SQLite/FTS5. What transfers is the planning:
    // per-token prefix row-count upper bounds (memoized, capped), the
    // rarest token as the scan prefix, a zero-row token short-circuiting
    // to empty, a single forward scan, and hits bucketed
    // TITLE > ORDERED > BAG_OF_WORDS, deduped by row key, each bucket
    // length-ordered. Row classification follows QuickDic's
    // `PairEntry.Row.matches()`: every token must appear in the row text
    // (else NO_MATCH), ORDERED when the tokens appear in order with only
    // whitespace between them, BAG_OF_WORDS otherwise; TITLE is reserved
    // for the headword that IS the whole query.
    //
    // Adaptations, stated plainly:
    // - The "sorted index" is the FTS5 table: a prefix is an FTS5
    //   `lemma : tok*` query, and the row-count upper bound is a
    //   `LIMIT 1001` probe instead of a scan over index entries. The
    //   porter tokenizer stems both indexed terms and the query prefix,
    //   so a prefix count is a superset upper bound (e.g. `sadness*`
    //   also matches `sad`), never an under-count — the Kotlin
    //   classifier below is the precise filter, the FTS5 scan the coarse
    //   net.
    // - The scan is bounded by `ORDER BY rank LIMIT 1000` on the FTS5
    //   side: QuickDic scans the whole prefix range of its mmap file
    //   (cheap); an unbounded FTS5 prefix scan over a 933k-word lexicon
    //   is not. Only the first 1,000 rank-ordered candidates are
    //   classified.
    // - Dedup is by `lemma_lower` (this repo's convention, cf.
    //   `findRhymes`/`reverseSearch`) rather than QuickDic's row key,
    //   and the TITLE hit is deduped against the scan — QuickDic never
    //   sees its title row in the scan (it skips the token row), while
    //   our FTS5 scan would return the same word again.
    // - Bucket length-ordering uses lemma length, then lemma, then id:
    //   QuickDic orders by raw row-text length; a LexiForge row's raw
    //   text is lemma + all definitions, whose length would let a
    //   long-winded definition outrank a short headword.
    // - FTS5 prefix tokens are reduced to their alphanumeric skeleton
    //   (`ftsPrefixToken`): an apostrophe or other punctuation inside a
    //   token would otherwise make the `lemma : ...` query a syntax
    //   error. The exact-match TITLE path still uses the full token, so
    //   `o'clock` is findable exactly even though its prefix scan uses
    //   `oclock*`.
    // - When FTS5 is unavailable (or the FTS query throws — e.g. a stale
    //   capability report), the same planning runs over a LIKE fallback
    //   (`searchMultiWordLike`, same shape as `reverseSearchLike`):
    //   prefix counts and candidates from `words` + a `senses` join.
    //   An interrupted search returns empty, mirroring QuickDic (whose
    //   interrupt paths return the still-empty result list).
    // ------------------------------------------------------------------

    /**
     * Cheapest-token-first multi-word search (Q4).
     *
     * Splits [query] into tokens (same tokenization as [reverseSearch],
     * stopwords dropped unless the query is all stopwords), picks the
     * token with the fewest prefix rows as the scan prefix, and returns
     * at most [limit] hits bucketed TITLE > ORDERED > BAG_OF_WORDS.
     * A token with no prefix rows short-circuits to empty — no scan runs.
     * [interrupted] (an [AtomicBoolean]) aborts the search and yields
     * empty, as in QuickDic; null means uninterrupted.
     */
    fun searchMultiWord(query: String, limit: Int = 15, interrupted: AtomicBoolean? = null): List<MultiWordHit> {
        if (limit <= 0) return emptyList()
        val queryLower = query.trim().lowercase(Locale.ROOT)
        val rawTokens = queryLower
            .split(Regex("[\\s,.;:!?()\\[\\]{}\"]+"))
            .map { it.trim('\'', '-') }
            .filter { it.isNotBlank() }
        if (rawTokens.isEmpty()) return emptyList()
        val tokens = rawTokens.filter { it !in STOPWORDS }.ifEmpty { rawTokens }
            .map { normalizeSearchToken(it) }.filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val rawQueryTokens = rawTokens.filter { it !in STOPWORDS }.ifEmpty { rawTokens }
        if (interrupted?.get() == true) return emptyList()
        return timedRead("searchMultiWord") {
            val database = ensureOpen() ?: return emptyList()
            if (!supportsFts5(database)) {
                return searchMultiWordLike(database, queryLower, rawQueryTokens, tokens, limit, interrupted)
            }
            try {
                searchMultiWordFts(database, queryLower, tokens, limit, interrupted)
            } catch (error: Throwable) {
                // A stale FTS5 capability report must not crash search UI;
                // the LIKE fallback keeps ordinary search usable.
                logWarn("FTS5 multi-word search failed, falling back to LIKE", error)
                searchMultiWordLike(database, queryLower, rawQueryTokens, tokens, limit, interrupted)
            }
        }
    }

    private fun searchMultiWordFts(
        database: LexiconDatabase,
        queryLower: String,
        tokens: List<String>,
        limit: Int,
        interrupted: AtomicBoolean?,
    ): List<MultiWordHit> {
        var bestPrefix: String? = null
        var leastRows = Int.MAX_VALUE
        for (token in tokens.distinct()) {
            if (interrupted?.get() == true) return emptyList()
            val numRows = prefixRowCountUpperBound(database, token, interrupted)
            if (numRows == -1) return emptyList()
            if (numRows == 0) return emptyList()
            if (numRows < leastRows) {
                leastRows = numRows
                bestPrefix = token
            }
        }
        val scanPrefix = bestPrefix ?: tokens[0]
        val titleHit = findMultiWordTitleHit(database, queryLower, normalizeSearchToken(queryLower))
        val candidates = multiWordFtsCandidates(database, scanPrefix, interrupted) ?: return emptyList()
        return bucketMultiWordHits(titleHit, candidates, tokens, limit, interrupted)
    }

    private fun searchMultiWordLike(
        database: LexiconDatabase,
        queryLower: String,
        rawTokens: List<String>,
        tokens: List<String>,
        limit: Int,
        interrupted: AtomicBoolean?,
    ): List<MultiWordHit> {
        var bestPrefix: String? = null
        var leastRows = Int.MAX_VALUE
        for (token in rawTokens.distinct()) {
            if (interrupted?.get() == true) return emptyList()
            val escaped = escapeLikeToken(token)
            var count = 0
            database.rawQuery(
                "SELECT id FROM words WHERE lemma_lower LIKE ? ESCAPE '\\' LIMIT ?",
                arrayOf("$escaped%", (MAX_MULTI_WORD_SEARCH_ROWS + 1).toString()),
            ).use { c ->
                while (c.moveToNext()) {
                    if (interrupted?.get() == true) return emptyList()
                    count++
                }
            }
            if (count == 0) return emptyList()
            if (count < leastRows) {
                leastRows = count
                bestPrefix = token
            }
        }
        val scanPrefix = bestPrefix ?: rawTokens[0]
        val titleHit = findMultiWordTitleHit(database, queryLower, normalizeSearchToken(queryLower))
        val candidates = multiWordLikeCandidates(database, scanPrefix, interrupted) ?: return emptyList()
        return bucketMultiWordHits(titleHit, candidates, tokens, limit, interrupted)
    }

    /**
     * QuickDic `getUpperBoundOnRowsStartingWith`: the number of rows
     * under a token's prefix, memoized in [prefixRowCountMemo] and capped
     * at [MAX_MULTI_WORD_SEARCH_ROWS] + 1 (the over-cap sentinel).
     * Returns -1 when [interrupted] fires mid-probe.
     */
    private fun prefixRowCountUpperBound(
        database: LexiconDatabase,
        token: String,
        interrupted: AtomicBoolean?,
    ): Int {
        prefixRowCountMemo[token]?.let { return it }
        val ftsToken = ftsPrefixToken(token)
        if (ftsToken.isEmpty()) return 0
        var count = 0
        database.rawQuery(
            "SELECT word_id FROM lexicon_fts WHERE lexicon_fts MATCH ? LIMIT ?",
            arrayOf("lemma : $ftsToken*", (MAX_MULTI_WORD_SEARCH_ROWS + 1).toString()),
        ).use { c ->
            while (c.moveToNext()) {
                if (interrupted?.get() == true) return -1
                count++
            }
        }
        val capped = minOf(count, MAX_MULTI_WORD_SEARCH_ROWS + 1)
        prefixRowCountMemo[token] = capped
        return capped
    }

    /**
     * QuickDic's exact-match check: the headword that IS the whole query
     * is the TITLE hit. The second `OR` arm covers a query whose
     * normalized form differs from the stored `lemma_lower` (e.g. `cafe`
     * vs `café`); the Kotlin comparison below is the precise gate.
     */
    private fun findMultiWordTitleHit(
        database: LexiconDatabase,
        queryLower: String,
        normalizedQuery: String,
    ): MultiWordHit? {
        database.rawQuery(
            """SELECT id, lemma FROM words
               WHERE lemma_lower = ? OR lemma_lower = ?
               ORDER BY CASE WHEN lemma = lemma_lower THEN 0 ELSE 1 END ASC, freq_rank ASC, id ASC
               LIMIT 1""",
            // First arm is NFC-composed: a decomposed (NFD) query lowercased
            // still differs from the stored composed lemma_lower, which
            // silently downgraded TITLE hits to scan hits before.
            arrayOf(normalizeLookupLemma(queryLower), normalizedQuery),
        ).use { c ->
            if (!c.moveToFirst()) return null
            val lemma = c.getString(1).orEmpty()
            if (normalizeSearchToken(lemma) != normalizedQuery) return null
            return MultiWordHit(WordId(c.getLong(0)), lemma, MultiWordMatchType.TITLE)
        }
    }

    /**
     * The single forward scan (FTS5 side): the rarest token's prefix
     * rows, rank-ordered, deduped by `lemma_lower` preferring the
     * lowercase lemma (this repo's `MIN()` rank-key idiom, cf.
     * `findRhymes`). Bare `m.*` columns come from the MIN-rank_key row
     * per SQLite's bare-column rule.
     */
    private fun multiWordFtsCandidates(
        database: LexiconDatabase,
        scanPrefix: String,
        interrupted: AtomicBoolean?,
    ): List<MultiWordCandidate>? {
        val ftsToken = ftsPrefixToken(scanPrefix)
        if (ftsToken.isEmpty()) return emptyList()
        val out = mutableListOf<MultiWordCandidate>()
        database.rawQuery(
            """SELECT m.word_id, w.lemma, m.definitions,
                      MIN(
                          (CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END) * 100000000000000 +
                          (CASE WHEN w.freq_rank < 0 THEN 0 WHEN w.freq_rank > 9999999 THEN 9999999 ELSE w.freq_rank END) * 10000000 +
                          w.id
                      ) AS rank_key
               FROM (
                   SELECT word_id, definitions FROM lexicon_fts
                   WHERE lexicon_fts MATCH ?
                   ORDER BY rank
                   LIMIT ?
               ) m
               JOIN words w ON w.id = m.word_id
               GROUP BY w.lemma_lower
               ORDER BY rank_key ASC""",
            arrayOf("lemma : $ftsToken*", MAX_MULTI_WORD_SEARCH_ROWS.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                if (interrupted?.get() == true) return null
                out += MultiWordCandidate(WordId(c.getLong(0)), c.getString(1).orEmpty(), c.getString(2).orEmpty())
            }
        }
        return out
    }

    /**
     * The single forward scan (LIKE side): same shape as the FTS5 scan,
     * but candidates come from a `lemma_lower LIKE 'prefix%'` probe with
     * definitions concatenated from `senses`.
     */
    private fun multiWordLikeCandidates(
        database: LexiconDatabase,
        scanPrefix: String,
        interrupted: AtomicBoolean?,
    ): List<MultiWordCandidate>? {
        val escaped = escapeLikeToken(scanPrefix.lowercase(Locale.ROOT))
        val out = mutableListOf<MultiWordCandidate>()
        database.rawQuery(
            """SELECT m.word_id, w.lemma, m.definitions,
                      MIN(
                          (CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END) * 100000000000000 +
                          (CASE WHEN w.freq_rank < 0 THEN 0 WHEN w.freq_rank > 9999999 THEN 9999999 ELSE w.freq_rank END) * 10000000 +
                          w.id
                      ) AS rank_key
               FROM (
                   SELECT w2.id AS word_id, GROUP_CONCAT(s.definition, ' ') AS definitions
                   FROM words w2 LEFT JOIN senses s ON s.word_id = w2.id
                   WHERE w2.lemma_lower LIKE ? ESCAPE '\'
                   GROUP BY w2.id
                   LIMIT ?
               ) m
               JOIN words w ON w.id = m.word_id
               GROUP BY w.lemma_lower
               ORDER BY rank_key ASC""",
            arrayOf("$escaped%", MAX_MULTI_WORD_SEARCH_ROWS.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                if (interrupted?.get() == true) return null
                out += MultiWordCandidate(WordId(c.getLong(0)), c.getString(1).orEmpty(), c.getString(2).orEmpty())
            }
        }
        return out
    }

    /**
     * Buckets the scanned candidates TITLE > ORDERED > BAG_OF_WORDS
     * (QuickDic's `matches` map, filled in `RowMatchType` order), deduped
     * by `lemma_lower` with the TITLE hit winning, each bucket
     * length-ordered, then truncated to [limit].
     */
    private fun bucketMultiWordHits(
        titleHit: MultiWordHit?,
        candidates: List<MultiWordCandidate>,
        tokens: List<String>,
        limit: Int,
        interrupted: AtomicBoolean?,
    ): List<MultiWordHit> {
        val orderedPattern = Pattern.compile(tokens.joinToString("[\\s]*") { Pattern.quote(it) })
        val seenLemmas = mutableSetOf<String>()
        titleHit?.let { seenLemmas += it.lemma.lowercase(Locale.ROOT) }
        val ordered = mutableListOf<MultiWordHit>()
        val bag = mutableListOf<MultiWordHit>()
        var matchCount = 0
        for (candidate in candidates) {
            if (matchCount >= MAX_MULTI_WORD_SEARCH_ROWS) break
            if (interrupted?.get() == true) return emptyList()
            val lemmaLower = candidate.lemma.lowercase(Locale.ROOT)
            if (lemmaLower in seenLemmas) continue
            val text = normalizeSearchToken(candidate.lemma) + " " +
                normalizeSearchToken(candidate.definitions)
            val type = classifyMultiWordRow(text, tokens, orderedPattern) ?: continue
            seenLemmas += lemmaLower
            (if (type == MultiWordMatchType.ORDERED) ordered else bag) +=
                MultiWordHit(candidate.wordId, candidate.lemma, type)
            matchCount++
        }
        val byLength = compareBy<MultiWordHit>({ it.lemma.length }, { it.lemma }, { it.wordId.value })
        return (listOfNotNull(titleHit) + ordered.sortedWith(byLength) + bag.sortedWith(byLength)).take(limit)
    }

    /**
     * QuickDic `PairEntry.Row.matches()`: every token must appear in the
     * row text (else NO_MATCH, here null); ORDERED when the tokens appear
     * in order with only whitespace between them, BAG_OF_WORDS otherwise.
     */
    private fun classifyMultiWordRow(
        text: String,
        tokens: List<String>,
        orderedPattern: Pattern,
    ): MultiWordMatchType? {
        for (token in tokens) {
            if (!text.contains(token)) return null
        }
        return if (orderedPattern.matcher(text).find()) MultiWordMatchType.ORDERED
        else MultiWordMatchType.BAG_OF_WORDS
    }

    // ------------------------------------------------------------------
    // REA Q3 — Sorted-token index with persisted normalizer rules.
    //
    // Design source: QuickDic (rdoeffinger/Dictionary, Apache-2.0,
    // `Dictionary/Index.java` — `findExact` :285,
    // `findInsertionPointIndex` :324, `windBackCase` :411,
    // `normalizeToken` :574), pinned at commit
    // 0f837292e3d125877afb5eabb4b948e8fe4d43b9. Attribution kept per
    // Apache-2.0 §4(a): the design below is an ADAPTATION of QuickDic's
    // sorted-token index, not a code lift — QuickDic's index is a
    // memory-mapped list of binary-format `IndexEntry` records (token /
    // normalized token / startRow / numRows) searched with an ICU
    // collator; LexiForge's index is a lazily built, cached snapshot of
    // the `words.lemma_lower` column, searched with a binary
    // dash-insensitive comparator. What transfers is the machinery:
    // normalizer rules persisted with the index, `findExact` binary
    // search, insertion-point search with dash-insensitive compare,
    // neighbour-probe hacks for broken sort order, wind-back to the
    // first equal token, a forward scan for the exact original token
    // when normalization changed it, and interruption via
    // `AtomicBoolean`.
    //
    // Adaptations, stated plainly:
    // - The sort comparator is binary (`String.compareTo`) on NFKD-
    //   stripped lowercase tokens, not an ICU `Collator`: the lexicon's
    //   `lemma_lower` column is already lowercase, and SQLite's own
    //   `ORDER BY lemma_lower` is BINARY, so the snapshot's order agrees
    //   with the database's order for the ASCII-dominant headwords.
    //   (A collator would disagree with the stored order and break the
    //   binary-search invariant the whole design rests on.)
    // - The index holds tokens only, not row ranges: the "rows" behind a
    //   token are fetched with ordinary SQL (`lookupToken`'s exact
    //   lookup, Q4's FTS5 scan) instead of QuickDic's `startRow` /
    //   `numRows` offsets into a row list.
    // - `findMatchLen` is a plain common-prefix length; QuickDic's
    //   version binary-searches the prefix length with the collator.
    // - One guard QuickDic lacks: when the token sorts past the end of
    //   the index AND normalization changed it, QuickDic reads
    //   `sortedIndexEntries.get(start)` at `start == size` and throws;
    //   the forward scan here is skipped in that case (the insertion
    //   point is already the last entry).
    // - The interrupt contract is `null` (no result) rather than
    //   QuickDic's `-1` sentinel, at the public boundary; the index
    //   itself still returns `-1` internally, mirroring QuickDic.
    // ------------------------------------------------------------------

    /**
     * Exact-first token lookup (Q3).
     *
     * `Exact` when the token is in the index (the returned lemma is the
     * stored headword, preferring the lowercase twin); `Nearest` with the
     * insertion-point headword otherwise; `NotFound` when the query is
     * blank or the lexicon holds no tokens at all. Returns `null` when
     * [interrupted] fires — interruption is "no result", not "not
     * found". The local-first fan-out of the W7 cascade (next PR) is
     * built on this.
     */
    fun lookupToken(token: String, interrupted: AtomicBoolean? = null): TokenLookup? {
        if (token.isBlank()) return TokenLookup.NotFound
        if (interrupted?.get() == true) return null
        val index = tokenIndex()
        if (interrupted?.get() == true) return null
        val exact = index.findExact(token)
        if (exact != null) {
            val found = timedRead("lookupTokenExact") {
                val database = ensureOpen() ?: return TokenLookup.Nearest(exact.token)
                database.rawQuery(
                    """SELECT id, lemma FROM words WHERE lemma_lower = ?
                       ORDER BY CASE WHEN lemma = lemma_lower THEN 0 ELSE 1 END ASC, freq_rank ASC, id ASC
                       LIMIT 1""",
                    arrayOf(exact.token),
                ).use { c ->
                    if (c.moveToFirst()) TokenLookup.Exact(WordId(c.getLong(0)), c.getString(1).orEmpty())
                    else TokenLookup.Nearest(exact.token)
                }
            }
            return found
        }
        if (index.size == 0) return TokenLookup.NotFound
        val nearest = index.findInsertionPoint(token, interrupted) ?: return null
        return TokenLookup.Nearest(nearest.token)
    }

    /**
     * The sorted-token snapshot for the installed lexicon, built lazily
     * on first use and cached until the next swap ([invalidateLocked]).
     * Tests use this to exercise `findExact` / `findInsertionPoint`
     * directly, including on deliberately mis-sorted lists (the index
     * class takes its entries as given; only this loader sorts).
     */
    internal fun tokenIndex(): SortedTokenIndex {
        cachedTokenIndex?.let { return it }
        return timedRead("tokenIndex") {
            cachedTokenIndex?.let { return it }
            val database = ensureOpen()
            val index = if (database == null) SortedTokenIndex(emptyList(), NORMALIZER_RULES)
            else loadSortedTokenIndex(database)
            cachedTokenIndex = index
            index
        }
    }

    /**
     * Builds the snapshot: `DISTINCT lemma_lower`, normalized per token,
     * sorted by the index comparator (dash-insensitive, then tiebreak).
     * The sort comparator is a refinement of the search comparator
     * (equal under the search comparator stays grouped), so the binary
     * search invariant holds. The stored `normalizer_rules` row, when
     * present and different from [NORMALIZER_RULES], is kept on the index
     * and warned about — the reader cannot execute arbitrary ICU rules,
     * so a mismatch means the ETL and the app disagree about
     * normalization, and the app proceeds with its built-in rules.
     */
    private fun loadSortedTokenIndex(database: LexiconDatabase): SortedTokenIndex {
        val storedRules = readNormalizerRules(database)
        if (storedRules != null && storedRules != NORMALIZER_RULES) {
            logWarn(
                "Lexicon normalizer_rules differ from the built-in rules " +
                    "($NORMALIZER_RULES): stored=$storedRules; using built-in normalization",
            )
        }
        // Stream straight into entries (no intermediate token list), reusing
        // the token instance when normalization is the identity — the ASCII
        // majority — so the cached snapshot retains one string per token
        // instead of two. The sort keys on the dash-stripped normalized form
        // (computed per comparison; replace() is a no-op scan for the
        // dashless majority), then the raw token — identical ordering to
        // SortedTokenIndex.compareTokens.
        val entries = mutableListOf<SortedTokenEntry>()
        database.rawQuery("SELECT DISTINCT lemma_lower FROM words", null).use { c ->
            while (c.moveToNext()) {
                val token = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                val normalized = normalizeSearchToken(token)
                entries += SortedTokenEntry(token, if (normalized == token) token else normalized)
            }
        }
        entries.sortWith(
            compareBy(
                { it.normalizedToken.replace("-", "") },
                { it.token },
            ),
        )
        return SortedTokenIndex(entries, storedRules ?: NORMALIZER_RULES)
    }

    /**
     * Q3: the normalizer rules persisted with the index
     * (`db_meta.normalizer_rules`, written by the ETL — follow-up, not
     * this PR). Null when the row is absent; the caller falls back to
     * [NORMALIZER_RULES]. A missing `db_meta` table (a fixture DB that
     * predates the row) reads as absent, not as an error.
     */
    private fun readNormalizerRules(database: LexiconDatabase): String? =
        runCatching {
            database.rawQuery(
                "SELECT value FROM db_meta WHERE key = 'normalizer_rules'",
                null,
            ).use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull()

    // ------------------------------------------------------------------
    // REA W7 — Search orchestration: local-first cascade.
    //
    // Design source: Wikipedia Android (wikimedia/apps-android-wikipedia,
    // Apache-2.0, `search/StandardSearchRepository.kt` — fan-out :33–45,
    // cascade :46–60, cross-language :63–84; and
    // `readinglist/db/ReadingListPageDao.kt` :87, :170–185), pinned at
    // commit 5e9511da022927faf2152d876c1bcdf0c467e216. Attribution kept
    // per Apache-2.0 §4(a): the design below is an ADAPTATION of
    // Wikipedia's search orchestration, not a code lift — Wikipedia's
    // stages are remote MediaWiki API calls (`prefixsearch` /
    // full-text) over tabs, history, and reading lists; LexiForge's
    // stages are offline FTS5 queries over its own lexicon. What
    // transfers is the orchestration: local-first fan-out (top-1 per
    // source) → prefix search → full-text top-up only while under the
    // batch size → cross-language counts only on a total miss; dedup by
    // title; typed result kinds.
    //
    // Adaptations, stated plainly:
    // - Fan-out sources are the Repository's own: the exact lemma (the
    //   dossier hit, via Q3 `lookupToken`) and the accent-stripped LIKE
    //   coarse net + precise Kotlin filter (Wikipedia's reading-list
    //   search idea, over `words`). Studio/history fan-out belongs to
    //   the DossierViewModel layer, not this Repository — that wiring is
    //   a follow-up for the DossierViewModel worker, noted in the PR.
    // - Prefix search is FTS5 `lemma : tok*` (unquoted for a single
    //   token — a quoted `"tok*"` only matches complete stemmed terms,
    //   verified against SQLite 3.45.1; the unquoted form matches
    //   partial stems) or `lemma : "tok1 tok2*"` for a multi-word query.
    // - Full-text is an FTS5 `"tok1" AND "tok2"` match over lemma +
    //   definitions (every token quoted, as in `reverseSearch`, so user
    //   input cannot inject FTS5 operators).
    // - Cross-language counts are one grouped prefix-count query over
    //   `etymology_nodes` (`lang_code`, `lemma`) instead of one API call
    //   per app language; only languages with hits are reported (there
    //   is no "current language" to report a zero for).
    // - Dedup is by NORMALIZED `lemma_lower`, not the raw title:
    //   `cafe` and `café` are the same search hit. Wikipedia dedups by
    //   the raw title; the lexicon's normalization makes the normalized
    //   key the right one here.
    // - The returned list is capped at [batchSize]: each stage takes
    //   only the remaining slots. Wikipedia lets prefix results push
    //   the list past the batch size (its UI pages by it); the
    //   Repository promises at most `batchSize` hits.
    // - FTS5-unavailable (or a thrown FTS query — e.g. a pathological
    //   term) falls back to LIKE stages, same shape as Q4's fallback.
    //   An interrupted search keeps the hits accumulated so far (the
    //   local-first hits are already correct) instead of discarding
    //   them as Q4 does; counts are skipped on interrupt.
    // ------------------------------------------------------------------

    /**
     * Local-first search cascade (W7).
     *
     * Fan-out (exact lemma + LIKE net, top-1 each, only for terms of
     * length ≥ 2) → FTS5 prefix → FTS5 full-text top-up while under
     * [batchSize] → cross-language `etymology_nodes` counts only when
     * nothing was found. At most [batchSize] hits, deduped by normalized
     * lemma, typed EXACT / PREFIX / FULL_TEXT. [interrupted] aborts
     * between stages and yields the hits accumulated so far.
     */
    fun searchCascade(query: String, batchSize: Int = 20, interrupted: AtomicBoolean? = null): CascadeResults {
        if (batchSize <= 0) return CascadeResults(emptyList(), emptyList())
        // NFC-compose (not just lowercase): LIKE-stage prefix probes compare
        // against stored composed lemma_lower, so decomposed input must be
        // composed first or every LIKE stage misses silently.
        val term = normalizeLookupLemma(query.trim())
        if (term.isBlank()) return CascadeResults(emptyList(), emptyList())
        val normalized = normalizeSearchToken(term)
        if (normalized.isBlank()) return CascadeResults(emptyList(), emptyList())
        if (interrupted?.get() == true) return CascadeResults(emptyList(), emptyList())
        val results = mutableListOf<CascadeHit>()
        val seenLemmas = mutableSetOf<String>()
        // Local-first fan-out (FTS-independent; each source manages its
        // own locking — lookupToken via tokenIndex(), the LIKE net via
        // its own timedRead — so this never nests inside the timedRead
        // below).
        if (term.length >= 2) {
            cascadeFanOut(term, normalized, results, seenLemmas, interrupted)
            if (interrupted?.get() == true) return CascadeResults(results, emptyList())
        }
        return timedRead("searchCascade") {
            val database = ensureOpen() ?: return CascadeResults(results, emptyList())
            if (!supportsFts5(database)) {
                cascadeLikeStages(database, term, normalized, batchSize, results, seenLemmas, interrupted)
            } else {
                try {
                    cascadeFtsStages(database, normalized, batchSize, results, seenLemmas, interrupted)
                } catch (error: Throwable) {
                    logWarn("FTS5 cascade search failed, falling back to LIKE", error)
                    cascadeLikeStages(database, term, normalized, batchSize, results, seenLemmas, interrupted)
                }
            }
            val counts = if (results.isEmpty() && interrupted?.get() != true) {
                crossLanguageCounts(database, term)
            } else {
                emptyList()
            }
            CascadeResults(results, counts)
        }
    }

    /**
     * Wikipedia's local-first fan-out, top-1 per source: the exact lemma
     * (the dossier hit, via Q3 [lookupToken]) and the accent-stripped
     * LIKE coarse net + precise Kotlin filter (the reading-list search
     * idea). Studio/history sources live outside this Repository — see
     * the section header.
     */
    private fun cascadeFanOut(
        term: String,
        normalized: String,
        results: MutableList<CascadeHit>,
        seenLemmas: MutableSet<String>,
        interrupted: AtomicBoolean?,
    ) {
        when (val exact = lookupToken(term, interrupted)) {
            is TokenLookup.Exact -> {
                val key = normalizeSearchToken(exact.lemma.lowercase(Locale.ROOT))
                if (seenLemmas.add(key)) {
                    results += CascadeHit(exact.wordId, exact.lemma, CascadeResultKind.EXACT)
                }
            }
            else -> { /* Nearest / NotFound / interrupted: no fan-out hit from this source */ }
        }
        if (interrupted?.get() == true) return
        val likeHit = timedRead("searchCascadeFanOut") {
            val database = ensureOpen() ?: return@timedRead null
            fanOutLikeNet(database, term, normalized)
        }
        likeHit?.let { hit ->
            val key = normalizeSearchToken(hit.lemma.lowercase(Locale.ROOT))
            if (seenLemmas.add(key)) results += hit
        }
    }

    /**
     * Wikipedia `ReadingListPageDao.findPageForSearchQueryInAnyList`:
     * an indexed prefix-range net over `lemma_lower` (`>= term AND
     * < term + U+10FFFF`, SEARCH on `idx_words_lemma` — replacing the old
     * `UPPER(...) LIKE '%term%'` full scan), then a precise Kotlin filter
     * (accent-insensitive containment), take 1. The SQL net is
     * accent-blind — `cafe` never returns `café` at the SQL level — so
     * the accent-exact case is covered by the [lookupToken] fan-out
     * source, not this one. Classified EXACT when the normalized lemma
     * equals the term, PREFIX when it starts with it; mid-word
     * containment is dropped (it is neither kind — a substring-search
     * surface, not this cascade).
     */
    private fun fanOutLikeNet(database: LexiconDatabase, term: String, normalized: String): CascadeHit? {
        // Indexed prefix range instead of the old UPPER(...) LIKE '%term%'
        // full scan + temp sort (~350ms on the shipped slim): the Kotlin
        // gate below only ever keeps exact/prefix-normalized hits, and a
        // raw-term prefix range over idx_words_lemma (verified: SEARCH,
        // ~3ms) is a superset of the accent-exact cases the lookupToken
        // fan-out source already covers. Upper bound is term + U+10FFFF,
        // the largest obtainable code point prefix.
        database.rawQuery(
            """SELECT id, lemma, lemma_lower FROM words
               WHERE lemma_lower >= ? AND lemma_lower < ?
               ORDER BY CASE WHEN lemma = lemma_lower THEN 0 ELSE 1 END ASC, freq_rank ASC, id ASC
               LIMIT 5""",
            arrayOf(term, term + "\uDBFF\uDFFF"),
        ).use { c ->
            while (c.moveToNext()) {
                val lemma = c.getString(1).orEmpty()
                val lemmaNormalized = normalizeSearchToken(c.getString(2).orEmpty())
                if (!lemmaNormalized.contains(normalized)) continue
                val kind = when {
                    lemmaNormalized == normalized -> CascadeResultKind.EXACT
                    lemmaNormalized.startsWith(normalized) -> CascadeResultKind.PREFIX
                    else -> continue
                }
                return CascadeHit(WordId(c.getLong(0)), lemma, kind)
            }
        }
        return null
    }

    /** Prefix search, then full-text top-up while under [batchSize] (FTS5 side). */
    private fun cascadeFtsStages(
        database: LexiconDatabase,
        normalized: String,
        batchSize: Int,
        results: MutableList<CascadeHit>,
        seenLemmas: MutableSet<String>,
        interrupted: AtomicBoolean?,
    ) {
        if (interrupted?.get() == true) return
        val remainingPrefix = batchSize - results.size
        if (remainingPrefix <= 0) return
        val prefixMatch = cascadePrefixMatch(normalized) ?: return
        val prefixRows = cascadeFtsRows(database, prefixMatch, interrupted) ?: return
        addCascadeHits(prefixRows, CascadeResultKind.PREFIX, results, seenLemmas, remainingPrefix)
        if (results.size >= batchSize || interrupted?.get() == true) return
        val fullTextMatch = cascadeFullTextMatch(normalized) ?: return
        val fullTextRows = cascadeFtsRows(database, fullTextMatch, interrupted) ?: return
        addCascadeHits(fullTextRows, CascadeResultKind.FULL_TEXT, results, seenLemmas, batchSize - results.size)
    }

    /** Prefix search, then full-text top-up while under [batchSize] (LIKE side). */
    private fun cascadeLikeStages(
        database: LexiconDatabase,
        term: String,
        normalized: String,
        batchSize: Int,
        results: MutableList<CascadeHit>,
        seenLemmas: MutableSet<String>,
        interrupted: AtomicBoolean?,
    ) {
        if (interrupted?.get() == true) return
        val remainingPrefix = batchSize - results.size
        if (remainingPrefix <= 0) return
        val prefixRows = cascadeLikePrefixRows(database, term, interrupted) ?: return
        addCascadeHits(prefixRows, CascadeResultKind.PREFIX, results, seenLemmas, remainingPrefix)
        if (results.size >= batchSize || interrupted?.get() == true) return
        val fullTextRows = cascadeLikeFullTextRows(database, term, interrupted) ?: return
        addCascadeHits(fullTextRows, CascadeResultKind.FULL_TEXT, results, seenLemmas, batchSize - results.size)
    }

    /**
     * The FTS5 prefix query for [normalized]. A single token uses the
     * unquoted form (`lemma : tok*`) — a quoted `"tok*"` only matches
     * complete stemmed terms, while the unquoted form matches partial
     * stems (verified against SQLite 3.45.1). A multi-word query uses
     * the quoted phrase-prefix (`lemma : "tok1 tok2*"`). Tokens are
     * reduced to their alphanumeric skeletons first, as in Q4.
     */
    private fun cascadePrefixMatch(normalized: String): String? {
        val skeletons = normalized.split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .map { ftsPrefixToken(it) }
            .filter { it.isNotEmpty() }
        if (skeletons.isEmpty()) return null
        return if (skeletons.size == 1) {
            "lemma : ${skeletons[0]}*"
        } else {
            "lemma : \"${skeletons.joinToString(" ")}*\""
        }
    }

    /**
     * The FTS5 full-text query for [normalized]: every token quoted and
     * ANDed, as in [reverseSearch], so user input cannot inject FTS5
     * operators. Null when nothing tokenizable remains.
     */
    private fun cascadeFullTextMatch(normalized: String): String? {
        val tokens = normalized.split(Regex("[\\s,.;:!?()\\[\\]{}\"]+"))
            .map { it.trim('\'', '-') }
            // Same strip as reverseSearch (TQ-m10): SQLite reads a trailing
            // `*` inside a quoted phrase as a prefix operator and `^` as a
            // phrase-start anchor, so quoting alone does not neutralize them.
            .map { it.replace("*", "").replace("^", "") }
            .filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        return tokens.joinToString(" AND ") { "\"${it.replace("\"", "\"\"")}\"" }
    }

    /**
     * One FTS5 stage: rank-ordered rows for a MATCH query, deduped by
     * `lemma_lower` preferring the lowercase lemma (this repo's `MIN()`
     * rank-key idiom, cf. `findRhymes`). Fetches up to
     * [CASCADE_STAGE_FETCH_CAP] rows — the caller trims to the remaining
     * NEW hits, so already-seen lemmas can never starve the stage (see
     * the constant's doc).
     */
    private fun cascadeFtsRows(
        database: LexiconDatabase,
        match: String,
        interrupted: AtomicBoolean?,
    ): List<Pair<WordId, String>>? {
        val out = mutableListOf<Pair<WordId, String>>()
        database.rawQuery(
            """SELECT m.word_id, w.lemma,
                      MIN(
                          (CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END) * 100000000000000 +
                          (CASE WHEN w.freq_rank < 0 THEN 0 WHEN w.freq_rank > 9999999 THEN 9999999 ELSE w.freq_rank END) * 10000000 +
                          w.id
                      ) AS rank_key
               FROM (
                   SELECT word_id FROM lexicon_fts
                   WHERE lexicon_fts MATCH ?
                   ORDER BY rank
                   LIMIT ?
               ) m
               JOIN words w ON w.id = m.word_id
               GROUP BY w.lemma_lower
               ORDER BY rank_key ASC""",
            arrayOf(match, CASCADE_STAGE_FETCH_CAP.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                if (interrupted?.get() == true) return null
                out += WordId(c.getLong(0)) to c.getString(1).orEmpty()
            }
        }
        return out
    }

    /** LIKE prefix stage: `lemma_lower LIKE 'term%'`, lowercase-first. */
    private fun cascadeLikePrefixRows(
        database: LexiconDatabase,
        term: String,
        interrupted: AtomicBoolean?,
    ): List<Pair<WordId, String>>? {
        val escaped = escapeLikeToken(term)
        val out = mutableListOf<Pair<WordId, String>>()
        database.rawQuery(
            """SELECT id, lemma FROM words
               WHERE lemma_lower LIKE ? ESCAPE '\'
               ORDER BY CASE WHEN lemma = lemma_lower THEN 0 ELSE 1 END ASC, freq_rank ASC, id ASC
               LIMIT ?""",
            arrayOf("$escaped%", CASCADE_STAGE_FETCH_CAP.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                if (interrupted?.get() == true) return null
                out += WordId(c.getLong(0)) to c.getString(1).orEmpty()
            }
        }
        return out
    }

    /** LIKE full-text stage: sense definitions containing the term. */
    private fun cascadeLikeFullTextRows(
        database: LexiconDatabase,
        term: String,
        interrupted: AtomicBoolean?,
    ): List<Pair<WordId, String>>? {
        val escaped = escapeLikeToken(term)
        val out = mutableListOf<Pair<WordId, String>>()
        database.rawQuery(
            """SELECT m.word_id, w.lemma,
                      MIN(
                          (CASE WHEN w.lemma = w.lemma_lower THEN 0 ELSE 1 END) * 100000000000000 +
                          (CASE WHEN w.freq_rank < 0 THEN 0 WHEN w.freq_rank > 9999999 THEN 9999999 ELSE w.freq_rank END) * 10000000 +
                          w.id
                      ) AS rank_key
               FROM (
                   SELECT s.word_id AS word_id FROM senses s
                   WHERE LOWER(s.definition) LIKE ? ESCAPE '\'
                   LIMIT ?
               ) m
               JOIN words w ON w.id = m.word_id
               GROUP BY w.lemma_lower
               ORDER BY rank_key ASC""",
            arrayOf("%$escaped%", CASCADE_STAGE_FETCH_CAP.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                if (interrupted?.get() == true) return null
                out += WordId(c.getLong(0)) to c.getString(1).orEmpty()
            }
        }
        return out
    }

    /**
     * Appends up to [maxAdd] of [rows] as [kind] hits, deduped by
     * normalized lemma (first occurrence wins). Rows past [maxAdd] new
     * hits are ignored, so a stage never pushes the list past the batch
     * size.
     */
    private fun addCascadeHits(
        rows: List<Pair<WordId, String>>,
        kind: CascadeResultKind,
        results: MutableList<CascadeHit>,
        seenLemmas: MutableSet<String>,
        maxAdd: Int,
    ) {
        var added = 0
        for ((wordId, lemma) in rows) {
            if (added >= maxAdd) return
            val key = normalizeSearchToken(lemma.lowercase(Locale.ROOT))
            if (seenLemmas.add(key)) {
                results += CascadeHit(wordId, lemma, kind)
                added++
            }
        }
    }

    /**
     * Wikipedia's cross-language counts, on a total miss only: one
     * grouped prefix-count query over `etymology_nodes`, reporting only
     * languages with hits. The counts are approximate by design (a
     * prefix LIKE over headwords, not a full search per language).
     */
    private fun crossLanguageCounts(database: LexiconDatabase, term: String): List<Pair<String, Int>> {
        // The prefix LIKE over etymology_nodes.lemma has no usable index on
        // shipped assets (autoindex is (lang_code, lemma)), so this is a
        // covering-index scan of every node. Short terms are the expensive,
        // near-useless cases (a 1-2 char prefix "matches" most of the
        // graph); skip them. Proper fix is a lemma index, which rides the
        // OE-D5 asset rebuild.
        if (term.length < 3) return emptyList()
        val escaped = escapeLikeToken(term)
        val out = mutableListOf<Pair<String, Int>>()
        database.rawQuery(
            """SELECT lang_code, COUNT(*) FROM etymology_nodes
               WHERE lemma LIKE ? ESCAPE '\'
               GROUP BY lang_code ORDER BY lang_code ASC""",
            arrayOf("$escaped%"),
        ).use { c ->
            while (c.moveToNext()) {
                val count = c.getLong(1).toInt()
                if (count > 0) out += (c.getString(0).orEmpty() to count)
            }
        }
        return out
    }
}


/**
 * Q4 (REA pass 2, QuickDic `RowMatchType.java`): which bucket a
 * multi-word hit landed in. TITLE is the headword that IS the whole
 * query; ORDERED is every token present, in order; BAG_OF_WORDS is
 * every token present, in any order.
 */
enum class MultiWordMatchType { TITLE, ORDERED, BAG_OF_WORDS }

/** One [LexiconRepository.searchMultiWord] hit. */
data class MultiWordHit(
    val wordId: WordId,
    val lemma: String,
    val matchType: MultiWordMatchType,
)

/** One scanned candidate row: the word plus the text it is matched against. */
private data class MultiWordCandidate(
    val wordId: WordId,
    val lemma: String,
    val definitions: String,
)

/**
 * OE-m3: exact-lookup normalization — canonical composition (NFC) +
 * ROOT lowercase, so a lemma typed in decomposed (NFD) form finds the
 * stored composed form. The ETL stores `lemma_lower` with Python
 * `str.lower()`, which preserves the source's normalization form (NFC
 * in practice), so the reader must compose, not the writer. This fixes
 * the *form* (NFC vs NFD); accent-stripping (`café` vs `cafe`) is NOT
 * this fix — that is [normalizeSearchToken]'s job on the search paths.
 */
private fun normalizeLookupLemma(lemma: String): String =
    Normalizer.normalize(lemma, Normalizer.Form.NFC).lowercase(Locale.ROOT)

/**
 * Shared search normalizer (Q4; formalized with persisted rules in Q3):
 * NFKD decomposition with combining marks stripped, then lowercased.
 * This is the Kotlin-side equivalent of QuickDic's ICU transliterator
 * normalization (`Index.normalizeToken`): `café` and `cafe` are the same
 * token for matching purposes. The FTS5 porter tokenizer stems indexed
 * terms separately; this normalizer is what the Kotlin classifier and
 * the exact-match checks compare on.
 */
private fun normalizeSearchToken(token: String): String {
    val decomposed = Normalizer.normalize(token, Normalizer.Form.NFKD)
    val stripped = StringBuilder(decomposed.length)
    var i = 0
    while (i < decomposed.length) {
        val codePoint = decomposed.codePointAt(i)
        when (Character.getType(codePoint)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
                -> { /* combining mark: drop it */ }
            else -> stripped.appendCodePoint(codePoint)
        }
        i += Character.charCount(codePoint)
    }
    return stripped.toString().lowercase(Locale.ROOT)
}

/**
 * Alphanumeric skeleton of a normalized token for an FTS5
 * `lemma : tok*` prefix query. FTS5 query syntax has no quoting
 * escape for a `*` inside a token, so punctuation is dropped from the
 * prefix (the Kotlin classifier still matches on the full token).
 */
private fun ftsPrefixToken(token: String): String =
    token.filter { it.isLetterOrDigit() }

/** LIKE-wildcard escaping, same shape as `LexiconRepository.reverseSearchLike`. */
private fun escapeLikeToken(term: String): String =
    term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

/** One entry of the Q3 sorted-token index: the stored token and its normalized form. */
internal data class SortedTokenEntry(
    val token: String,
    val normalizedToken: String,
)

/** Result of [LexiconRepository.lookupToken]. */
sealed interface TokenLookup {
    /** The token is in the index; [lemma] is the stored headword. */
    data class Exact(val wordId: WordId, val lemma: String) : TokenLookup
    /** Not an exact hit; [lemma] is the insertion-point headword. */
    data class Nearest(val lemma: String) : TokenLookup
    /** Blank query, or a lexicon with no tokens at all. */
    data object NotFound : TokenLookup
}

/**
 * Q3 (REA pass 2, QuickDic `Dictionary/Index.java`): a sorted-token
 * index with binary search, dash-insensitive compare, neighbour-probe
 * robustness for broken sort order, wind-back to the first equal token,
 * and a forward scan for the exact original token when normalization
 * changed it.
 *
 * The constructor takes [entries] as given — the production loader
 * ([LexiconRepository.loadSortedTokenIndex]) sorts them with
 * [compareTokens]; tests may pass a deliberately mis-sorted list to
 * exercise the neighbour probes. Entries are compared on
 * [SortedTokenEntry.normalizedToken]; [SortedTokenEntry.token] is the
 * stored headword returned to callers.
 */
internal class SortedTokenIndex(
    val entries: List<SortedTokenEntry>,
    val normalizerRules: String,
) {
    val size: Int get() = entries.size

    companion object {
        /**
         * QuickDic `NormalizeComparator.compareWithoutDash`: dashes are
         * ignored unless they break a tie — `well-known` and `wellknown`
         * compare equal without dashes, and the dashed form sorts first
         * on the tiebreak (`'-'` < `'k'`).
         */
        fun compareWithoutDash(a: String, b: String): Int =
            a.replace("-", "").compareTo(b.replace("-", ""))

        /** Sort/search comparator: dash-insensitive, then the full strings. */
        fun compareTokens(a: String, b: String): Int {
            val withoutDash = compareWithoutDash(a, b)
            if (withoutDash != 0) return withoutDash
            return a.compareTo(b)
        }
    }

    /** QuickDic `findExact`: binary search over the sorted entries. */
    fun findExact(token: String): SortedTokenEntry? {
        val normalized = normalizeSearchToken(token)
        var lo = 0
        var hi = entries.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val cmp = compareTokens(normalized, entries[mid].normalizedToken)
            when {
                cmp == 0 -> return entries[mid]
                cmp < 0 -> hi = mid - 1
                else -> lo = mid + 1
            }
        }
        return null
    }

    /** QuickDic `findInsertionPoint`: the entry at the insertion point, or null on interrupt. */
    fun findInsertionPoint(token: String, interrupted: AtomicBoolean? = null): SortedTokenEntry? {
        val index = findInsertionPointIndex(token, interrupted)
        return if (index == -1) null else entries[index]
    }

    private fun compareIdx(token: String, idx: Int): Int =
        compareWithoutDash(token, entries[idx].normalizedToken)

    private fun findMatchLen(a: String, b: String): Int {
        var len = 0
        val end = minOf(a.length, b.length)
        while (len < end && a[len] == b[len]) len++
        return len
    }

    /**
     * QuickDic `findInsertionPointIndex` :324, transcribed: normalize,
     * binary search with dash-insensitive compare, neighbour-probe hacks
     * when the midpoint disagrees with both neighbours (the sort order
     * is broken at that point), fix-up to the previous entry when it
     * matches longer, wind-back to the first of a run of equal normalized
     * tokens, and a forward scan for the exact original token when
     * normalization changed it. Returns -1 on interrupt (or when the
     * index is empty). The forward scan is skipped when the token sorts
     * past the end (`start == size`) — QuickDic reads past the end there;
     * the insertion point is already the last entry.
     */
    fun findInsertionPointIndex(token: String, interrupted: AtomicBoolean?): Int {
        if (entries.isEmpty()) return -1
        val origToken = token
        val normalized = normalizeSearchToken(token)
        var start = 0
        var end = entries.size
        while (start < end) {
            val mid = (start + end) / 2
            if (interrupted?.get() == true) return -1
            val midEntry = entries[mid]
            var comp = compareWithoutDash(normalized, midEntry.normalizedToken)
            if (comp == 0) comp = normalized.compareTo(midEntry.normalizedToken)
            if (comp == 0) {
                start = mid
                end = mid
                break
            } else if (comp < 0) {
                // Hack for robustness if sort order is broken.
                if (mid + 2 < end &&
                    compareIdx(normalized, mid + 1) > 0 &&
                    compareIdx(normalized, mid + 2) > 0
                ) {
                    start = mid
                } else {
                    end = mid
                }
            } else {
                // Hack for robustness if sort order is broken.
                if (mid - 2 >= start &&
                    compareIdx(normalized, mid - 1) < 0 &&
                    compareIdx(normalized, mid - 2) < 0
                ) {
                    end = mid + 1
                } else {
                    start = mid + 1
                }
            }
        }

        // If the word before is the better match, move our result to it.
        // This fixes up the binary search result if no match is found.
        if (start > 0 && start < entries.size) {
            val prev = entries[start - 1].normalizedToken
            val next = entries[start].normalizedToken
            if (findMatchLen(normalized, prev) >= findMatchLen(normalized, next)) start--
        }

        var result = minOf(start, entries.size - 1)
        result = windBackCase(entries[result].normalizedToken, result, interrupted)

        // If the search term was normalized, try to find an exact match first.
        // This only searches downward, so it is important that the previous
        // steps gave the very first potential candidate.
        if (!origToken.equals(normalized, ignoreCase = true) && start < entries.size) {
            val matchLen = findMatchLen(normalized, entries[start].normalizedToken)
            var scan = result
            while (scan >= 0 && scan < entries.size) {
                val entry = entries[scan]
                if (entry.token.equals(origToken, ignoreCase = true)) return scan
                if (matchLen > findMatchLen(normalized, entry.normalizedToken)) break
                if (interrupted?.get() == true) return start
                scan++
            }
        }

        return result
    }

    /** QuickDic `windBackCase` :411: back to the first of a run of equal normalized tokens. */
    private fun windBackCase(token: String, result: Int, interrupted: AtomicBoolean?): Int {
        var current = result
        while (current > 0 && entries[current - 1].normalizedToken == token) {
            current--
            if (interrupted?.get() == true) return current
        }
        return current
    }
}

/**
 * W7 (REA pass 2, Wikipedia `SearchResult.SearchResultType`): which
 * cascade stage produced a hit. EXACT is the fan-out's exact lemma;
 * PREFIX is an FTS5/LIKE prefix hit; FULL_TEXT is a definitions-text hit.
 */
enum class CascadeResultKind { EXACT, PREFIX, FULL_TEXT }

/** One [LexiconRepository.searchCascade] hit. */
data class CascadeHit(
    val wordId: WordId,
    val lemma: String,
    val kind: CascadeResultKind,
)

/**
 * [LexiconRepository.searchCascade] result: the hits (at most the
 * requested batch size, deduped by normalized lemma) plus the
 * per-language hit counts, populated only when nothing was found.
 */
data class CascadeResults(
    val results: List<CascadeHit>,
    val countsPerLanguageCode: List<Pair<String, Int>>,
)

/**
 * L3 (DQ5): pure filter test over a referrer's effective references.
 * Include is AND — every include term must be present; exclude is
 * NONE — no exclude term may be present. The traversal in
 * [LexiconRepository.getEffectiveReferences] already never descends
 * through an excluded word, so the exclude half is automatic there;
 * it is kept explicit here so the function is a complete statement of
 * the semantics and unit-testable without a database.
 */
internal fun matchesBacklinkFilter(
    effectiveReferences: Set<WordId>,
    include: Set<WordId>,
    exclude: Set<WordId>,
): Boolean = include.all { it in effectiveReferences } && exclude.none { it in effectiveReferences }
