// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// L3 (backlinks, DQ2): the Room database behind per-word backlink
// filter state and user-created edges. Fresh database, version 1 —
// there is no existing Room database to bump (the lexicon DB is a
// raw-SQLite read-only asset replaced wholesale on update, so
// user-created edges must NOT live in it; the Studio DB schema change
// is D3-gated), so there is no migration to carry. This follows the
// exact P4/W2 precedent (`ai/download/DownloadDatabase.kt`,
// `data/lexicon/OfflineCacheDatabase.kt`: "fresh database, no
// migrations to carry", `exportSchema = false`).
//
// Migration discipline: any future version bump MUST add a
// `Migration` object and a migration test (see the studio migration
// policy, docs/decisions/studio-room-migration-infra-d3.md) — never
// `fallbackToDestructiveMigration`, which would silently drop the
// user's edges and filters. The tested path for v1 is schema creation
// + the DAO round-trip in `UserLexiconDatabaseTest` (in-memory Room
// under Robolectric).
//
// `relType` for a converted mention is 'LINK' (a reference, not a
// synonym; the lexicon `ontology_edges` domain has no reference type).
// Filter lists are stored unit-separator-joined (`lemma_lower`,
// stable across lexicon rebuilds, unlike word ids); see
// [joinLemmaList] / [splitLemmaList].

package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** One user-created edge between two lexicon words. */
@Entity(
    tableName = "user_edges",
    indices = [Index(value = ["srcWordId", "dstWordId", "relType"], unique = true)],
)
data class UserEdge(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val srcWordId: Long,
    val dstWordId: Long,
    val srcLemma: String,
    val dstLemma: String,
    val relType: String,
    val createdAt: Long,
)

/** Per-word backlink filter state, keyed by `lemma_lower`. */
@Entity(tableName = "backlink_filters")
data class BacklinkFilter(
    @PrimaryKey val wordLemma: String,
    val includeLemmas: String,
    val excludeLemmas: String,
    val updatedAt: Long,
)

/** Unit separator: the join character for [BacklinkFilter] lemma lists. */
internal const val LEMMA_LIST_SEPARATOR = '\u001F'

/** Joins a normalised, deduped lemma list for storage in [BacklinkFilter]. */
internal fun joinLemmaList(lemmas: Collection<String>): String =
    lemmas.joinToString(LEMMA_LIST_SEPARATOR.toString())

/** Splits a stored [BacklinkFilter] lemma list; an empty column is no lemmas. */
internal fun splitLemmaList(joined: String): List<String> =
    if (joined.isEmpty()) emptyList() else joined.split(LEMMA_LIST_SEPARATOR)

@Dao
interface UserLexiconDao {
    /**
     * Inserts a user edge. IGNORE on the (src, dst, relType) unique
     * index: converting the same mention twice is a no-op, not a
     * duplicate row (returns -1 on conflict).
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEdge(edge: UserEdge): Long

    @Query("SELECT * FROM user_edges WHERE dstWordId = :dstWordId")
    suspend fun getEdgesForTarget(dstWordId: Long): List<UserEdge>

    @Query("SELECT * FROM user_edges")
    suspend fun getAllEdges(): List<UserEdge>

    @Delete
    suspend fun deleteEdge(edge: UserEdge)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFilter(filter: BacklinkFilter)

    @Query("SELECT * FROM backlink_filters WHERE wordLemma = :wordLemma LIMIT 1")
    suspend fun getFilter(wordLemma: String): BacklinkFilter?

    @Query("SELECT * FROM backlink_filters WHERE wordLemma = :wordLemma LIMIT 1")
    fun observeFilter(wordLemma: String): Flow<BacklinkFilter?>

    @Query("DELETE FROM backlink_filters WHERE wordLemma = :wordLemma")
    suspend fun deleteFilter(wordLemma: String)
}

@Database(
    entities = [UserEdge::class, BacklinkFilter::class],
    version = 1,
    exportSchema = false,
)
abstract class UserLexiconDatabase : RoomDatabase() {
    abstract fun userLexiconDao(): UserLexiconDao

    companion object {
        private const val DATABASE_NAME = "user_lexicon.db"

        @Volatile
        private var INSTANCE: UserLexiconDatabase? = null

        fun getInstance(context: Context): UserLexiconDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    UserLexiconDatabase::class.java,
                    DATABASE_NAME,
                ).build().also { INSTANCE = it }
            }
        }
    }
}
