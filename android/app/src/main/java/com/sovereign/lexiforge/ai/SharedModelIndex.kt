// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * The shared folder's `models.json` index (shared-store spec §4). The index
 * is advisory only: the loader trusts hashes it can check against the
 * catalog, never the index alone. Parsing is lenient — malformed JSON yields
 * an empty index, entries without a valid SHA-256 are dropped, entries whose
 * `file` is a path (not a bare filename) are dropped, unknown fields are
 * ignored — so a corrupt or hostile index can never crash a scan or smuggle
 * a model past verification.
 */
data class SharedModelEntry(
    val file: String,
    val name: String?,
    val sourceUrl: String?,
    val sha256: String,
    val paramsB: Double?,
    val quant: String?,
    val bytes: Long?,
    val addedBy: String?,
    val addedAt: String?,
    val verifiedAt: String?,
)

data class SharedModelIndex(
    val version: Int,
    val updatedAt: String?,
    val updatedBy: String?,
    val models: List<SharedModelEntry>,
) {
    companion object {
        const val CURRENT_VERSION = 1
        const val INDEX_FILE_NAME = "models.json"

        private val SHA256_HEX = Regex("^[0-9a-fA-F]{64}$")

        fun empty(updatedBy: String? = null): SharedModelIndex =
            SharedModelIndex(
                version = CURRENT_VERSION,
                updatedAt = nowIso(),
                updatedBy = updatedBy,
                models = emptyList(),
            )

        fun nowIso(): String = DateTimeFormatter.ISO_INSTANT.format(Instant.now())

        /** Lenient parse: any malformed input yields an empty index, never an exception. */
        fun parse(text: String): SharedModelIndex {
            return try {
                val root = JSONObject(text)
                val version = root.optInt("version", CURRENT_VERSION)
                val updatedAt = root.optString("updated_at", null)
                val updatedBy = root.optString("updated_by", null)
                val models = mutableListOf<SharedModelEntry>()
                val array = root.optJSONArray("models") ?: JSONArray()
                for (i in 0 until array.length()) {
                    parseEntry(array.optJSONObject(i))?.let { models += it }
                }
                SharedModelIndex(version, updatedAt, updatedBy, models)
            } catch (_: Exception) {
                empty()
            }
        }

        /**
         * One entry, or null when it must be ignored: no valid SHA-256, or a
         * `file` that is a path rather than a bare filename.
         */
        fun parseEntry(obj: JSONObject?): SharedModelEntry? {
            if (obj == null) return null
            val file = obj.optString("file", null) ?: return null
            if (file.isBlank() || file.contains('/') || file.contains('\\')) return null
            val sha256 = obj.optString("sha256", null) ?: return null
            if (!SHA256_HEX.matches(sha256)) return null
            return SharedModelEntry(
                file = file,
                name = obj.optString("name", null),
                sourceUrl = obj.optString("source_url", null),
                sha256 = sha256.lowercase(),
                paramsB = if (obj.has("params_b")) obj.optDouble("params_b") else null,
                quant = obj.optString("quant", null),
                bytes = if (obj.has("bytes")) obj.optLong("bytes") else null,
                addedBy = obj.optString("added_by", null),
                addedAt = obj.optString("added_at", null),
                verifiedAt = obj.optString("verified_at", null),
            )
        }

        fun serialize(index: SharedModelIndex): String {
            val root = JSONObject()
            root.put("version", index.version)
            index.updatedAt?.let { root.put("updated_at", it) }
            index.updatedBy?.let { root.put("updated_by", it) }
            val array = JSONArray()
            for (entry in index.models.sortedBy { it.file }) {
                val obj = JSONObject()
                obj.put("file", entry.file)
                entry.name?.let { obj.put("name", it) }
                entry.sourceUrl?.let { obj.put("source_url", it) }
                obj.put("sha256", entry.sha256)
                entry.paramsB?.let { obj.put("params_b", it) }
                entry.quant?.let { obj.put("quant", it) }
                entry.bytes?.let { obj.put("bytes", it) }
                entry.addedBy?.let { obj.put("added_by", it) }
                entry.addedAt?.let { obj.put("added_at", it) }
                entry.verifiedAt?.let { obj.put("verified_at", it) }
                array.put(obj)
            }
            root.put("models", array)
            return root.toString(2)
        }

        /**
         * Merge-on-read, keyed by SHA-256, last-writer-wins (spec §7): an entry
         * in [incoming] with the same hash replaces the one in [base]; entries
         * with distinct hashes are all kept. The merged index stamps the caller
         * as the updater.
         */
        fun merge(base: SharedModelIndex, incoming: SharedModelIndex, updatedBy: String?): SharedModelIndex {
            val bySha = LinkedHashMap<String, SharedModelEntry>()
            for (entry in base.models) bySha[entry.sha256] = entry
            for (entry in incoming.models) bySha[entry.sha256] = entry
            return SharedModelIndex(
                version = CURRENT_VERSION,
                updatedAt = nowIso(),
                updatedBy = updatedBy,
                models = bySha.values.sortedBy { it.file },
            )
        }

        /** Upsert one entry by SHA-256, stamping the caller as the updater. */
        fun upsert(index: SharedModelIndex, entry: SharedModelEntry, updatedBy: String?): SharedModelIndex =
            merge(index, SharedModelIndex(CURRENT_VERSION, nowIso(), updatedBy, listOf(entry)), updatedBy)

        /** Mark one file verified, keeping every other field of its entry. */
        fun markVerified(index: SharedModelIndex, file: String, sha256: String, updatedBy: String?): SharedModelIndex {
            val updated = index.models.map { entry ->
                if (entry.file == file && entry.sha256.equals(sha256, ignoreCase = true)) {
                    entry.copy(verifiedAt = nowIso())
                } else {
                    entry
                }
            }
            return index.copy(models = updated, updatedAt = nowIso(), updatedBy = updatedBy)
        }
    }
}
