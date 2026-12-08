// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// W2 (REA auto-copy — adapted from Wikipedia Android, Apache-2.0,
// wikimedia/apps-android-wikipedia @ 5e9511d,
// offline/db/OfflineObjectDao.kt): the refcounted offline-blob DAO.
// The query set and the @Transaction helpers are Wikipedia's shape;
// the LexiForge deltas are:
//
// - `addObject` takes the dossier word id directly. Wikipedia
//   resolves it from the page title via the reading-list DAO
//   (`getAllPageOccurrences`); LexiForge has no reading lists, and
//   the caller (RoomOfflineCacheStore) already resolved the lemma to
//   a word id through the repository, so the DAO stays free of a
//   cross-DAO dependency.
// - `deleteObjectsForPageId` becomes `deleteObjectsForWordId`, and
//   `getTotalBytesForPageId` becomes `getTotalBytesForWordId` — same
//   orphan-deletion and byte-total rules, keyed by word id.
// - The Commons-thumbnail resolution fallback on lookup is kept
//   verbatim: a `/commons/thumb/` URL that misses exactly is
//   re-searched by filename, so a different image resolution still
//   hits the cache.
// - File deletion is by the `.0`/`.1` pair, as in W1; the DAO never
//   deletes a row without also deleting its files when the row
//   becomes an orphan, and never deletes files for a row that still
//   has users.

package com.sovereign.lexiforge.data.lexicon

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import java.io.File

@Dao
interface OfflineObjectDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOfflineObject(obj: OfflineObject)

    @Update(onConflict = OnConflictStrategy.REPLACE)
    suspend fun updateOfflineObject(obj: OfflineObject)

    @Query("SELECT * FROM OfflineObject WHERE url = :url AND lang = :lang LIMIT 1")
    suspend fun getOfflineObject(url: String, lang: String): OfflineObject?

    @Query("SELECT * FROM OfflineObject WHERE url = :url LIMIT 1")
    suspend fun getOfflineObject(url: String): OfflineObject?

    @Query("SELECT * FROM OfflineObject WHERE url LIKE '%/' || :urlFragment || '/%' LIMIT 1")
    suspend fun searchForOfflineObject(urlFragment: String): OfflineObject?

    @Query("SELECT * FROM OfflineObject WHERE url LIKE '%' || :urlFragment || '%'")
    suspend fun searchForOfflineObjects(urlFragment: String): List<OfflineObject>

    @Query("SELECT * FROM OfflineObject WHERE usedByStr LIKE '%|' || :id || '|%'")
    suspend fun getFromUsedById(id: Long): List<OfflineObject>

    @Delete
    suspend fun deleteOfflineObject(obj: OfflineObject)

    @Transaction
    suspend fun findObject(url: String, lang: String?): OfflineObject? {
        var obj = if (lang.isNullOrEmpty()) getOfflineObject(url) else getOfflineObject(url, lang)

        // Couldn't find an exact match, so...
        // If we're trying to load an image from Commons, try to look for any other resolution.
        if (obj == null && url.contains("/commons/thumb/")) {
            val parts = url.split("/").toTypedArray()
            if (parts.size > 2) {
                val fileName = parts[parts.size - 2].replace("'".toRegex(), "%27")
                obj = searchForOfflineObject(fileName)
            }
        }
        return obj
    }

    @Transaction
    suspend fun addObject(url: String, lang: String, path: String, wordId: Long) {
        // First find this item if it already exists in the db.
        var obj = getOfflineObject(url, lang)

        var doInsert = false
        var doModify = false
        if (obj == null) {
            obj = OfflineObject(url = url, lang = lang, path = path, status = 0)
            doInsert = true
        }

        if (!obj.usedBy.contains(wordId)) {
            obj.addUsedBy(wordId)
            doModify = true
        }
        if (doInsert) {
            insertOfflineObject(obj)
        } else if (doModify) {
            // The path must not change under a live row: two different
            // files for one URL would orphan the first. Keep the first
            // path and the new refcount, exactly as Wikipedia does.
            updateOfflineObject(obj)
        }
    }

    @Transaction
    suspend fun deleteObjectsForWordId(ids: List<Long>) {
        ids.forEach { id ->
            getFromUsedById(id).forEach { obj ->
                if (obj.usedBy.contains(id)) {
                    obj.removeUsedBy(id)
                    if (obj.usedBy.isEmpty()) {
                        // The object is now an orphan, so remove it!
                        deleteOfflineObject(obj)
                        deleteFilesForObject(obj)
                    } else {
                        updateOfflineObject(obj)
                    }
                }
            }
        }
    }

    suspend fun getTotalBytesForWordId(id: Long): Long {
        var totalBytes: Long = 0
        try {
            totalBytes = getFromUsedById(id).sumOf { File("${it.path}.1").length() }
        } catch (_: Exception) {
            // A missing or unreadable file counts as 0 bytes, never as a
            // failed byte total: totals are display data.
        }
        return totalBytes
    }

    fun deleteFilesForObject(obj: OfflineObject) {
        try {
            val metadataFile = File(obj.path + ".0")
            val contentsFile = File(obj.path + ".1")
            metadataFile.delete()
            contentsFile.delete()
        } catch (_: Exception) {
            // ignore
        }
    }
}
