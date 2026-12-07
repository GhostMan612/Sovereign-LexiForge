// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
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
 *
 * D13 leases live in the same file (top-level `leases` array): one per
 * (package, file), written/refreshed on model open only. A missing or
 * corrupt `leases` array parses as no leases — the guard falls back to
 * the only-copy confirmation, never a load failure.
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

/**
 * D13 deletion-guard lease: one per (package, file), written/refreshed
 * when that app opens the model. `lastOpen` is an ISO-8601 UTC timestamp
 * (see [SharedModelIndex.nowIso]). A lease is stale after the model has
 * not been opened in [SharedModelIndex.LEASE_STALE_DAYS] days.
 */
data class SharedModelLease(
    val packageName: String,
    val file: String,
    val lastOpen: String,
)

data class SharedModelIndex(
    val version: Int,
    val updatedAt: String?,
    val updatedBy: String?,
    val models: List<SharedModelEntry>,
    /**
     * D13 leases. Additive — old clients ignore the field, and a missing
     * or corrupt `leases` array parses as no leases (no guard, never a
     * load failure). Defaults to empty so every existing constructor
     * call site keeps working.
     */
    val leases: List<SharedModelLease> = emptyList(),
) {
    /**
     * D12: one file found by a folder scan, with everything a rebuilt
     * entry needs. Nested in the index class so callers write
     * `SharedModelIndex.ScannedFile`.
     */
    data class ScannedFile(
        val file: String,
        val name: String?,
        val sourceUrl: String?,
        val sha256: String,
        val paramsB: Double?,
        val quant: String?,
        val bytes: Long?,
        val addedBy: String?,
        val addedAt: String?,
    )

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
                SharedModelIndex(version, updatedAt, updatedBy, models, parseLeases(root))
            } catch (_: Exception) {
                empty()
            }
        }

        /**
         * D13: lenient lease parse. A missing or corrupt `leases` array
         * (not an array at all) yields no leases — the guard falls back
         * to the only-copy confirmation, never a load failure. A
         * malformed entry is dropped individually; the rest survive.
         * A lease whose `last_open` does not parse as an ISO-8601 instant
         * is dropped: its staleness cannot be evaluated, and a lease that
         * can never go stale would block deletion forever.
         */
        fun parseLeases(root: JSONObject): List<SharedModelLease> {
            val array = root.optJSONArray("leases") ?: return emptyList()
            val leases = mutableListOf<SharedModelLease>()
            for (i in 0 until array.length()) {
                parseLease(array.optJSONObject(i))?.let { leases += it }
            }
            return leases
        }

        /** One lease, or null when it must be ignored (see [parseLeases]). */
        fun parseLease(obj: JSONObject?): SharedModelLease? {
            if (obj == null) return null
            val packageName = obj.optString("package", null)?.takeIf { it.isNotBlank() } ?: return null
            val file = obj.optString("file", null) ?: return null
            if (file.isBlank() || file.contains('/') || file.contains('\\')) return null
            val lastOpen = obj.optString("last_open", null) ?: return null
            // The timestamp must parse, or the lease can never be judged stale.
            runCatching { Instant.parse(lastOpen) }.getOrNull() ?: return null
            return SharedModelLease(packageName, file, lastOpen)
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
            if (index.leases.isNotEmpty()) {
                val leasesArray = JSONArray()
                for (lease in index.leases.sortedWith(compareBy({ it.file }, { it.packageName }))) {
                    val obj = JSONObject()
                    obj.put("package", lease.packageName)
                    obj.put("file", lease.file)
                    obj.put("last_open", lease.lastOpen)
                    leasesArray.put(obj)
                }
                root.put("leases", leasesArray)
            }
            return root.toString(2)
        }

        /**
         * Merge-on-read, keyed by SHA-256, last-writer-wins (spec §7): an entry
         * in [incoming] with the same hash replaces the one in [base]; entries
         * with distinct hashes are all kept. The merged index stamps the caller
         * as the updater. D13 leases merge the same way, keyed by
         * (package, file) — an incoming lease refreshes the matching one,
         * and leases for files neither side mentions are kept.
         */
        fun merge(base: SharedModelIndex, incoming: SharedModelIndex, updatedBy: String?): SharedModelIndex {
            val bySha = LinkedHashMap<String, SharedModelEntry>()
            for (entry in base.models) bySha[entry.sha256] = entry
            for (entry in incoming.models) bySha[entry.sha256] = entry
            val byLease = LinkedHashMap<Pair<String, String>, SharedModelLease>()
            for (lease in base.leases) byLease[lease.packageName to lease.file] = lease
            for (lease in incoming.leases) byLease[lease.packageName to lease.file] = lease
            return SharedModelIndex(
                version = CURRENT_VERSION,
                updatedAt = nowIso(),
                updatedBy = updatedBy,
                models = bySha.values.sortedBy { it.file },
                leases = byLease.values.sortedWith(compareBy({ it.file }, { it.packageName })),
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

        // ---- D12 rescan-rebuild (pure) ----

        /**
         * D12 rescan-rebuild (pure): rebuild the index from a folder scan.
         * Entries survive only for files still present; `verified_at` is
         * kept per SHA-256 from the existing index; everything else comes
         * from the scan. Entries for files the scan did not see are
         * dropped — they are metadata, never models. Leases are kept for
         * files still present and dropped with the file otherwise.
         */
        fun rebuild(existing: SharedModelIndex, scanned: List<ScannedFile>, updatedBy: String?): SharedModelIndex {
            val verifiedBySha = existing.models.filter { it.verifiedAt != null }.associateBy { it.sha256.lowercase() }
            val models = scanned.map { file ->
                SharedModelEntry(
                    file = file.file,
                    name = file.name,
                    sourceUrl = file.sourceUrl,
                    sha256 = file.sha256.lowercase(),
                    paramsB = file.paramsB,
                    quant = file.quant,
                    bytes = file.bytes,
                    addedBy = file.addedBy ?: updatedBy,
                    addedAt = file.addedAt ?: nowIso(),
                    verifiedAt = verifiedBySha[file.sha256.lowercase()]?.verifiedAt,
                )
            }.sortedBy { it.file }
            val keptLeases = existing.leases.filter { lease -> scanned.any { it.file == lease.file } }
            return SharedModelIndex(
                version = CURRENT_VERSION,
                updatedAt = nowIso(),
                updatedBy = updatedBy,
                models = models,
                leases = keptLeases.sortedWith(compareBy({ it.file }, { it.packageName })),
            )
        }

        // ---- D13 deletion-guard leases (pure) ----

        /**
         * Stale-lease rule (SPEC D13 spec value — do NOT change it in a PR;
         * Glenn can change the number): a lease is stale after the model
         * has not been opened in 30 days. 30 days covers apps a user
         * opens monthly, while abandoned leases from a crashed or
         * uninstalled app do not block deletion forever.
         */
        const val LEASE_STALE_DAYS = 30L

        /**
         * D13: write/refresh one lease — one per (package, file). A
         * refresh replaces the matching lease's `last_open`; every other
         * lease is kept. Stamps the caller as the updater.
         */
        fun refreshLease(index: SharedModelIndex, packageName: String, file: String, nowIso: String): SharedModelIndex {
            val updated = index.leases.filterNot { it.packageName == packageName && it.file == file } +
                SharedModelLease(packageName, file, nowIso)
            return index.copy(
                leases = updated.sortedWith(compareBy({ it.file }, { it.packageName })),
                updatedAt = nowIso,
                updatedBy = packageName,
            )
        }

        /** D13: true when this lease still blocks deletion at [now]. */
        fun isLeaseLive(lease: SharedModelLease, now: Instant): Boolean {
            val lastOpen = runCatching { Instant.parse(lease.lastOpen) }.getOrNull() ?: return false
            // A lease opened in the future (clock skew) counts as live —
            // it was opened more recently than any 30-day window covers.
            // Exactly 30 days old is stale ("stale after ... 30 days").
            return Duration.between(lastOpen, now) < Duration.ofDays(LEASE_STALE_DAYS)
        }

        /** D13: the live leases on one file at [now] — the ones that block its deletion. */
        fun liveLeases(index: SharedModelIndex, file: String, now: Instant): List<SharedModelLease> =
            index.leases.filter { it.file == file && isLeaseLive(it, now) }

        /**
         * D13: drop every lease on one file. The deleting app calls this
         * when it deletes the file — the leases it removes are the stale
         * ones (a live lease blocks the delete before this runs).
         */
        fun removeLeasesForFile(index: SharedModelIndex, file: String, updatedBy: String?): SharedModelIndex =
            index.copy(
                leases = index.leases.filter { it.file != file },
                updatedAt = nowIso(),
                updatedBy = updatedBy,
            )

        /**
         * D13 only-copy rule (pure): true when [file] is the only copy of
         * its model in the folder — no other entry shares its SHA-256.
         * A file with no index entry counts as the only copy: its hash is
         * unknown, so nothing proves a duplicate exists, and the
         * confirmation prompt is the safe direction. (A manually placed
         * duplicate with no index entry is missed the same way — the
         * rescan-rebuild path records it, and the prompt is harmless.)
         */
        fun isOnlyCopy(entries: List<SharedModelEntry>, file: String): Boolean {
            val entry = entries.firstOrNull { it.file == file } ?: return true
            return entries.none { it.file != file && it.sha256.equals(entry.sha256, ignoreCase = true) }
        }
    }
}
