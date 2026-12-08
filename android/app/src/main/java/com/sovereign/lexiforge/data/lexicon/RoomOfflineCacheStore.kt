// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// W2 (REA auto-copy — Wikipedia refcounted offline blobs, Apache-2.0,
// wikimedia/apps-android-wikipedia @ 5e9511d,
// offline/db/OfflineObject.kt, offline/db/OfflineObjectDao.kt): the
// Room-backed [OfflineCacheStore] for the offline dossier-asset cache.
// It replaces W1's [FileOfflineCacheStore] in production; the
// interceptor never knows which store it has.
//
// How the pieces fit:
// - `find` answers from the `OfflineObject` table (indexed by URL +
//   language, with the Commons-thumbnail fallback in the DAO), then
//   reads the SHA-256 out of the `.0` metadata file — the row itself
//   carries no digest, and the interceptor re-verifies it before any
//   offline serve anyway (W1). A row whose files are gone is a miss,
//   not a hit.
// - `save` links the cached object to the dossier word that saved it:
//   the interceptor carries the lemma in the entry's `title`
//   (`X-Offline-Title`), and [wordIdForTitle] resolves it through
//   the repository. An entry with no resolvable word is still indexed
//   (unowned, empty `usedBy`) so it can be served offline; it becomes
//   collectable the moment a word links to it and later drops it.
// - `delete` removes the row and both files.
// - Refcounting itself lives in the DAO (`addObject` /
//   `deleteObjectsForWordId`): files are deleted only when the last
//   using word drops, never on a single drop.

package com.sovereign.lexiforge.data.lexicon

import com.sovereign.lexiforge.ai.OfflineCacheEntry
import com.sovereign.lexiforge.ai.OfflineCacheFiles
import com.sovereign.lexiforge.ai.OfflineCacheStore
import java.io.File

class RoomOfflineCacheStore(
    private val dao: OfflineObjectDao,
    override val cacheDir: File,
    private val wordIdForTitle: (String) -> Long? = { null },
) : OfflineCacheStore {

    override suspend fun find(url: String, lang: String): OfflineCacheEntry? {
        val obj = dao.findObject(url, lang) ?: return null
        return toEntry(obj)
    }

    override suspend fun save(entry: OfflineCacheEntry) {
        // The interceptor has already written the .0/.1 pair; a missing
        // pair here means the tee-write never completed — fail loudly
        // rather than indexing a phantom entry.
        require(File(entry.path + ".0").exists() && File(entry.path + ".1").exists()) {
            "Cannot index offline object with missing files: ${entry.path}"
        }
        val wordId = entry.title.takeIf { it.isNotBlank() }?.let(wordIdForTitle)
        if (wordId != null) {
            dao.addObject(entry.url, entry.lang, entry.path, wordId)
        } else {
            val existing = dao.getOfflineObject(entry.url, entry.lang)
            if (existing == null) {
                dao.insertOfflineObject(
                    OfflineObject(url = entry.url, lang = entry.lang, path = entry.path, status = 0),
                )
            }
        }
    }

    override suspend fun delete(entry: OfflineCacheEntry) {
        dao.getOfflineObject(entry.url, entry.lang)?.let { dao.deleteOfflineObject(it) }
        OfflineCacheFiles.deletePair(File(entry.path))
    }

    override suspend fun searchByFileName(fileName: String): OfflineCacheEntry? {
        val obj = dao.searchForOfflineObject(fileName) ?: return null
        return toEntry(obj)
    }

    /** A row whose files are gone is a miss, never a hit. */
    private fun toEntry(obj: OfflineObject): OfflineCacheEntry? {
        if (!File(obj.path + ".0").exists() || !File(obj.path + ".1").exists()) return null
        val sha256 = OfflineCacheFiles.readMetadata(File(obj.path))?.sha256 ?: return null
        return OfflineCacheEntry(url = obj.url, lang = obj.lang, path = obj.path, sha256 = sha256)
    }
}
