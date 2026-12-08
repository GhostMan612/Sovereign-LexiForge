// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT
//
// W2 (REA auto-copy — adapted from Wikipedia Android, Apache-2.0,
// wikimedia/apps-android-wikipedia @ 5e9511d,
// offline/db/OfflineObject.kt): one Room row per cached offline URL,
// with a pipe-delimited `usedBy` refcount of the dossier word ids
// that share it. The entity itself is Wikipedia's, verbatim in shape
// (id / url / lang / path / status / usedByStr + the add/remove
// helpers); the deltas are LexiForge's:
//
// - `usedBy` holds lexicon word ids (Long, see WordId), not
//   reading-list page ids — LexiForge has no reading lists.
// - A unique index on (url, lang): a URL is cached once per language,
//   so the DAO's REPLACE insert is a true upsert instead of relying
//   on the caller to look first (Wikipedia has no such index).
// - No `status` semantics are defined yet: Wikipedia uses it for its
//   save-state machine; LexiForge stores 0 and leaves the column for
//   a future W3-style save queue. It is carried, not interpreted.

package com.sovereign.lexiforge.data.lexicon

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(indices = [Index(value = ["url", "lang"], unique = true)])
data class OfflineObject(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val url: String,
    val lang: String,
    val path: String,
    var status: Int,
    var usedByStr: String = "",
) {

    val usedBy: List<Long> get() {
        return usedByStr.split('|').filter { it.isNotEmpty() }.map {
            it.toLong()
        }
    }

    fun addUsedBy(id: Long) {
        val set = usedBy.toMutableSet()
        set.add(id)
        updateUsedBy(set)
    }

    fun removeUsedBy(id: Long) {
        val set = usedBy.toMutableSet()
        set.remove(id)
        updateUsedBy(set)
    }

    private fun updateUsedBy(set: Set<Long>) {
        usedByStr = "|${set.joinToString("|")}|"
    }
}
