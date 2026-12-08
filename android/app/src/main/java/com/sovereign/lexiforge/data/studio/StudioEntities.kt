// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.sovereign.lexiforge.data.lexicon.WordId

@Entity(tableName = "mind_maps")
data class MindMapEntity(
    @PrimaryKey(autoGenerate = true) val id: MapId = MapId(0),
    val title: String,
    val mode: String = "song", // "poem", "song", "study"
    val bpm: Int? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "map_nodes",
    foreignKeys = [ForeignKey(entity = MindMapEntity::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("mapId")],
)
data class MapNodeEntity(
    @PrimaryKey(autoGenerate = true) val id: MapNodeId = MapNodeId(0),
    val mapId: MapId,
    val wordId: WordId? = null,
    val label: String,
    val x: Float,
    val y: Float,
    val nodeType: String = "seed", // seed, rhyme, slant, synonym, root, imagery
    val colorHex: String = "#F2C14E",
    val note: String? = null,
)

@Entity(
    tableName = "map_edges",
    foreignKeys = [ForeignKey(entity = MindMapEntity::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("mapId")],
)
data class MapEdgeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mapId: MapId,
    val srcNodeId: MapNodeId,
    val dstNodeId: MapNodeId,
    val edgeType: String = "rhyme",
    val label: String? = null,
)

@Entity(
    tableName = "lyric_lines",
    foreignKeys = [ForeignKey(entity = MindMapEntity::class, parentColumns = ["id"], childColumns = ["mapId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("mapId")],
)
data class LyricLineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mapId: MapId,
    val lineOrder: Int,
    val text: String,
    val syllableCount: Int = 0,
    val rhymeGroup: String? = null,
)

// ---------------------------------------------------------------------------
// W3 — Studio collection save-queue state machine (REA pass 2, Wikipedia).
//
// Design adapted from the Wikipedia Android app's reading-list status state
// machine (`readinglist/database/ReadingListPage.kt`, Apache-2.0,
// wikimedia/apps-android-wikipedia @ 5e9511da): a row is a queued *intent*
// (save / delete / forced re-save), not just data, and `saving` is derived,
// never stored. The status constants keep Wikipedia's values so the mapping
// stays auditable against the source.
//
// What does NOT transfer: the account-sync half. Wikipedia's rows carry
// `dirty` / `remoteId` and a sync adapter; LexiForge is offline-first with
// no backend, so there is nothing to sync against. Likewise the `offline`
// flag's Wikipedia default (`Prefs.isDownloadingReadingListArticlesEnabled`)
// has no LexiForge equivalent — LexiForge is offline-first, so collections
// default to offline (`offline = true`).
//
// Persistence note: this state is deliberately a plain (non-entity) data
// class, so no Room schema changes here. Persisting it as `mind_maps`
// columns would need a StudioDatabase version bump + migration — a separate
// step. Until then the ViewModel holds the queue in memory and the DAO only
// executes the purge step ([StudioDao.deleteMap]).
// ---------------------------------------------------------------------------

/** Wikipedia `ReadingListPage` status values, kept verbatim for traceability. */
object StudioSaveStatus {
    /** Queued to save the word set offline. */
    const val QUEUE_FOR_SAVE = 0L
    /** Saved offline. */
    const val SAVED = 1L
    /** Queued for deletion; purged by [StudioDao.deleteMap] via purge. */
    const val QUEUE_FOR_DELETE = 2L
    /** Queued to re-save even though already saved (forced refresh). */
    const val QUEUE_FOR_FORCED_SAVE = 3L
}

/**
 * Save-queue state for one Studio collection (one mind map = one word set).
 *
 * The analogue of Wikipedia's `ReadingListPage` row minus its sync fields:
 * the row is a queued intent, and [saving] is derived from [offline] +
 * [status], never stored. Transitions return copies; illegal steps throw
 * [IllegalArgumentException] so a bad call is a loud programming error,
 * never a silently wrong row.
 */
data class StudioCollectionSaveState(
    val mapId: MapId,
    val offline: Boolean = true,
    val status: Long = StudioSaveStatus.QUEUE_FOR_SAVE,
    val mtime: Long = System.currentTimeMillis(),
    val atime: Long = mtime,
) {
    /** Derived, never stored — Wikipedia's `saving` formula, verbatim. */
    val saving: Boolean
        get() = offline && (status == StudioSaveStatus.QUEUE_FOR_SAVE ||
            status == StudioSaveStatus.QUEUE_FOR_FORCED_SAVE)

    /** Offline and fully saved (`saving` is false by construction). */
    val isSaved: Boolean
        get() = offline && status == StudioSaveStatus.SAVED

    val isQueuedForDelete: Boolean
        get() = status == StudioSaveStatus.QUEUE_FOR_DELETE

    fun queueForSave(): StudioCollectionSaveState {
        require(status != StudioSaveStatus.QUEUE_FOR_DELETE) {
            "Cannot re-queue a collection pending deletion; purge it first"
        }
        return copy(status = StudioSaveStatus.QUEUE_FOR_SAVE, mtime = System.currentTimeMillis())
    }

    fun markSaved(): StudioCollectionSaveState {
        require(
            status == StudioSaveStatus.QUEUE_FOR_SAVE ||
                status == StudioSaveStatus.QUEUE_FOR_FORCED_SAVE,
        ) { "Only a queued save can complete (status=$status)" }
        return copy(status = StudioSaveStatus.SAVED, mtime = System.currentTimeMillis())
    }

    fun queueForDelete(): StudioCollectionSaveState =
        copy(status = StudioSaveStatus.QUEUE_FOR_DELETE, mtime = System.currentTimeMillis())

    fun queueForForcedSave(): StudioCollectionSaveState {
        require(
            status == StudioSaveStatus.SAVED ||
                status == StudioSaveStatus.QUEUE_FOR_SAVE,
        ) { "Only a saved (or save-pending) collection can be forced to re-save (status=$status)" }
        return copy(status = StudioSaveStatus.QUEUE_FOR_FORCED_SAVE, mtime = System.currentTimeMillis())
    }

    fun setOffline(offline: Boolean): StudioCollectionSaveState = copy(offline = offline)
}

// ---------------------------------------------------------------------------
// W4 — Studio collection ordering (REA pass 2, Wikipedia).
//
// Design adapted from the Wikipedia Android app's reading-list ordering
// (`readinglist/database/ReadingList.kt`, Apache-2.0,
// wikimedia/apps-android-wikipedia @ 5e9511da): sort modes name/recent,
// accent-insensitive title comparison, the default list sticky on top
// regardless of sort mode, and `touch()` updating `atime`.
//
// Adaptations:
// - Wikipedia compares via Apache Commons `StringUtils.stripAccents`;
//   LexiForge has no commons-lang dependency, so accent stripping is done
//   with `java.text.Normalizer` (NFD + drop combining marks) — same result
//   for the Latin diacritics in word-set titles, no new dependency.
// - Wikipedia's recent sorts are kept verbatim, including the naming quirk
//   that RECENT_ASC is newest-first (rhs.mtime vs lhs.mtime) and RECENT_DESC
//   is oldest-first. An unknown sort mode throws here (Wikipedia silently
//   no-ops); a bad mode is a programming error, not a sort.
// - `atime`/`mtime` ride on the summary, not the Room entity: MindMapEntity
//   has only `updatedAt`, and adding columns needs a StudioDatabase version
//   bump + migration (same follow-up as the W3 queue persistence).
// ---------------------------------------------------------------------------

/** Title of the default Studio collection (the map StudioDao creates). */
const val DEFAULT_STUDIO_COLLECTION_TITLE = "LexiForge Studio"

/** Sortable view of one Studio collection (one mind map = one word set). */
data class StudioCollectionSummary(
    val mapId: MapId,
    val title: String,
    val mtime: Long,
    val atime: Long,
    val isDefault: Boolean,
) {
    /** Accent-stripped title, for accent-insensitive comparison. */
    val accentInvariantTitle: String get() = StudioCollectionSort.stripAccents(title)

    /** Wikipedia `ReadingList.touch()`: access time moves, modified time does not. */
    fun touch(): StudioCollectionSummary = copy(atime = System.currentTimeMillis())

    companion object {
        fun fromMap(map: MindMapEntity) = StudioCollectionSummary(
            mapId = map.id,
            title = map.title,
            mtime = map.updatedAt,
            atime = map.updatedAt,
            isDefault = map.title == DEFAULT_STUDIO_COLLECTION_TITLE,
        )
    }
}

/** Wikipedia `ReadingList.sort` modes + comparators, adapted to Studio collections. */
object StudioCollectionSort {
    const val SORT_BY_NAME_ASC = 0
    const val SORT_BY_NAME_DESC = 1
    const val SORT_BY_RECENT_ASC = 2
    const val SORT_BY_RECENT_DESC = 3

    /** NFD-decompose, then drop combining marks: é → e, ñ → n, ü → u. */
    fun stripAccents(value: String): String =
        java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "")

    fun sort(collections: MutableList<StudioCollectionSummary>, sortMode: Int) {
        when (sortMode) {
            SORT_BY_NAME_ASC -> collections.sortWith { lhs, rhs ->
                lhs.accentInvariantTitle.compareTo(rhs.accentInvariantTitle, ignoreCase = true)
            }
            SORT_BY_NAME_DESC -> collections.sortWith { lhs, rhs ->
                rhs.accentInvariantTitle.compareTo(lhs.accentInvariantTitle, ignoreCase = true)
            }
            // Wikipedia semantics, kept verbatim: RECENT_ASC is newest-first.
            SORT_BY_RECENT_ASC -> collections.sortWith { lhs, rhs -> rhs.mtime.compareTo(lhs.mtime) }
            SORT_BY_RECENT_DESC -> collections.sortWith { lhs, rhs -> lhs.mtime.compareTo(rhs.mtime) }
            else -> throw IllegalArgumentException("Unknown collection sort mode: $sortMode")
        }
        // Make the default collection sticky on top, regardless of sorting.
        collections.firstOrNull { it.isDefault }?.let {
            collections.remove(it)
            collections.add(0, it)
        }
    }
}
