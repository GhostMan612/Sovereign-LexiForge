// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.sovereign.lexiforge.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale

/**
 * The shared GGUF model store (shared-store spec §2–§10). All file access
 * goes through the Storage Access Framework: the user picks a parent folder
 * once (Documents is canonical), the app creates or adopts a hidden
 * `.Sovereign_GGUFs` folder inside it, and every Sovereign app reads and
 * writes models there. No MANAGE_EXTERNAL_STORAGE, no Android/data sharing.
 *
 * Trust: the shared folder is untrusted input (spec D4). The `models.json`
 * index is advisory only; [SharedModelIndex] drops entries without a valid
 * SHA-256, and the loader verifies hashes itself before first load.
 *
 * Hardened status quo (spec D9–D13, adopted 7 Dec 2026): the tree picker
 * is launched with the canonical folder as its initial URI (D9); the
 * shared folder is resolved by stored document ID, falling back to name
 * lookup (D10); a lost stored URI is recovered from the persisted grant
 * list on startup instead of re-prompting (D11); `models.json` follows
 * the single-writer convention with an explicit rescan-rebuild path
 * (D12); and deletion is guarded by per-(package, file) leases in the
 * index, stale after 30 days, plus an only-copy confirmation (D13).
 *
 * This class is the Android shell around the pure modules
 * ([GgufHeaderParser], [SharedModelIndex], [ModelSuggester]). The pure
 * logic is JVM-unit-tested; the SAF/DocumentFile calls here only run on a
 * device (or in the laptop/phone device spec).
 */
class SharedGgufStore(
    private val context: Context,
    private val versionCode: Int = BuildConfig.VERSION_CODE,
) {
    private val appContext: Context = context.applicationContext
    private val prefs by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    val packageName: String get() = appContext.packageName

    /** Legacy private-dir models dir (ModelDownloadManager.modelDir) — the migration source. */
    val legacyDir: File get() = File(appContext.filesDir, "models")

    companion object {
        const val SHARED_FOLDER_NAME = ".Sovereign_GGUFs"
        const val PREFS_NAME = "shared_gguf_store"
        private const val KEY_TREE_URI = "tree_uri"
        private const val KEY_FOLDER_DOCUMENT_ID = "folder_document_id"
        private const val KEY_MOVED_PREFIX = "migration_moved_"
        private const val KEY_ROOT_MOVED_PREFIX = "root_migration_moved_"
        private const val KEY_DECLINED_PREFIX = "migration_declined_version_"
        private const val KEY_CONFIRM_UNKNOWN_PREFIX = "confirm_unknown_"

        /**
         * Hard cap for `models.json` reads: the index is a handful of KB for
         * any realistic library, and the shared folder is untrusted input —
         * an oversized/hostile index file must not be slurped into memory
         * unbounded (OOM on every scan/open). [readCapped] returns null past
         * the cap and callers fall back to an empty index.
         */
        const val MAX_INDEX_BYTES = 8 * 1024 * 1024

        /** Reads [input] fully iff it is at most [maxBytes] bytes; returns
         * null as soon as the cap is exceeded (bounded memory, stream not
         * drained). Pure — JVM-testable without a DocumentsProvider. */
        fun readCapped(input: InputStream, maxBytes: Int): ByteArray? {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }

        /**
         * Publishes an already-copied-and-verified staged file over
         * [destName]: the previously installed file is deleted only here, at
         * publish time, immediately before the rename — never before the
         * staged copy has verified. Returns the published document.
         */
        fun publishStaged(folder: DocumentFile, staged: DocumentFile, destName: String): DocumentFile {
            val existing = folder.findFile(destName)
            if (existing != null && existing.isFile) {
                existing.delete()
            }
            check(staged.renameTo(destName)) { "Could not publish $destName in the shared folder" }
            return folder.findFile(destName) ?: staged
        }

        /** Authority of the system external-storage documents provider. */
        const val DOCUMENTS_PROVIDER_AUTHORITY = "com.android.externalstorage.documents"

        /** Document ID of the canonical parent (Documents). */
        const val CANONICAL_PARENT_DOCUMENT_ID = "primary:Documents"

        /** Document ID of the canonical shared folder. */
        const val CANONICAL_FOLDER_DOCUMENT_ID = "primary:Documents/.Sovereign_GGUFs"

        /**
         * D9 convergence hint: the `EXTRA_INITIAL_URI` value for the tree
         * picker — the canonical folder. A display hint only: it grants
         * nothing and does not force the pick. The exact document-ID
         * string (`primary%3ADocuments%2F.Sovereign_GGUFs`) is the
         * design's assumed construction; device leg T1 confirms it and
         * the not-yet-created-folder case on the Moto G.
         */
        const val CANONICAL_INITIAL_URI_STRING =
            "content://com.android.externalstorage.documents/document/primary%3ADocuments%2F.Sovereign_GGUFs"

        /** D9: the canonical folder as a [Uri] for the picker launch. */
        fun canonicalInitialUri(): Uri = Uri.parse(CANONICAL_INITIAL_URI_STRING)

        /**
         * D10/D11 (pure): the document ID carried by a tree URI, or null
         * when the string is not a tree URI. A tree URI is
         * `content://<authority>/tree/<encoded document ID>`; the ID is
         * its last (single, percent-encoded) path segment.
         */
        fun documentIdFromTreeUriString(treeUri: String): String? {
            val marker = "/tree/"
            val idx = treeUri.indexOf(marker)
            if (idx < 0) return null
            val segment = treeUri.substring(idx + marker.length).substringBefore('/')
            if (segment.isEmpty()) return null
            return percentDecode(segment)
        }

        /**
         * D11 (pure): true when [documentId] is the canonical parent
         * (Documents) or a folder under it — a grant worth recovering.
         * A grant for anywhere else (Download, the storage root, another
         * provider) is not a shared-folder grant.
         */
        fun isCanonicalParentDocumentId(documentId: String): Boolean =
            documentId == CANONICAL_PARENT_DOCUMENT_ID ||
                documentId.startsWith("$CANONICAL_PARENT_DOCUMENT_ID/")

        /**
         * D11 (pure): pick the persisted grant URI to recover from, or
         * null when none qualifies. Prefers the canonical parent itself;
         * otherwise any folder under Documents (e.g. the user picked the
         * shared folder itself as the parent). Sorted for determinism
         * when several grants qualify. Only tree grants count — a
         * single-document grant cannot be a parent.
         */
        fun pickRecoveryCandidate(grantUriStrings: List<String>): String? {
            val qualifying = grantUriStrings.mapNotNull { uri ->
                val docId = documentIdFromTreeUriString(uri) ?: return@mapNotNull null
                if (!isCanonicalParentDocumentId(docId)) return@mapNotNull null
                uri to docId
            }.sortedBy { it.first }
            return qualifying.firstOrNull { it.second == CANONICAL_PARENT_DOCUMENT_ID }?.first
                ?: qualifying.firstOrNull()?.first
        }

        /** Percent-decode one URI segment (ASCII document IDs); null on a malformed escape. */
        private fun percentDecode(encoded: String): String? {
            val bytes = ByteArray(encoded.length)
            var n = 0
            var i = 0
            while (i < encoded.length) {
                val c = encoded[i]
                if (c == '%') {
                    if (i + 2 >= encoded.length) return null
                    val value = encoded.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
                    bytes[n++] = value.toByte()
                    i += 3
                } else if (c.code < 128) {
                    bytes[n++] = c.code.toByte()
                    i++
                } else {
                    val utf8 = c.toString().toByteArray(Charsets.UTF_8)
                    for (b in utf8) bytes[n++] = b
                    i++
                }
            }
            return String(bytes, 0, n, Charsets.UTF_8)
        }

        /**
         * Pure candidate selection for a root-folder migration: which of
         * the listed file names are GGUF files not already moved. Public
         * (not internal) so the JVM unit test can call it on the store
         * class, the same precedent as
         * [LocalGgufLlmProvider.buildSystemPrefix]. A name ending in
         * `.gguf` is a candidate even if the entry turns out not to be a
         * file — the migration checks [DocumentFile.isFile] per candidate.
         */
        fun selectRootMigrationCandidates(
            fileNames: List<String>,
            isAlreadyMoved: (String) -> Boolean,
        ): List<String> = fileNames
            .filter { it.endsWith(".gguf", ignoreCase = true) }
            .filter { !isAlreadyMoved(it) }
            .sorted()
    }

    // ---- Grant / onboarding (spec §10) ----

    /** The persisted SAF tree URI the user picked, or null when never set up. */
    fun storedTreeUri(): Uri? =
        prefs.getString(KEY_TREE_URI, null)?.let { runCatching { Uri.parse(it) }.getOrNull() }

    /**
     * True only when the stored grant is still held (read + write). A lost
     * grant (revoked, app data cleared) reads as "not set up" so the UI
     * re-prompts instead of silently falling back to a private download.
     */
    fun hasGrant(): Boolean {
        val uri = storedTreeUri() ?: return false
        return appContext.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
    }

    /**
     * Persist the user's folder pick. Takes the persistable read+write
     * grant and stores the tree URI. Throws when the provider refuses the
     * grant — the caller surfaces that instead of proceeding without one.
     * D10: also stores the shared folder's document ID (best-effort) so
     * later resolves survive a rename of the folder.
     */
    fun adoptTreeUri(uri: Uri) {
        appContext.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        prefs.edit().putString(KEY_TREE_URI, uri.toString()).apply()
        runCatching { sharedFolder()?.let { storeFolderDocumentId(it) } }
    }

    fun clearGrant() {
        storedTreeUri()?.let { uri ->
            runCatching {
                appContext.contentResolver.releasePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        prefs.edit().remove(KEY_TREE_URI).remove(KEY_FOLDER_DOCUMENT_ID).apply()
    }

    /** Display name of the picked parent folder, or null when not set up. */
    fun parentDisplayName(): String? {
        val uri = storedTreeUri() ?: return null
        return runCatching { DocumentFile.fromTreeUri(appContext, uri)?.name }.getOrNull()
    }

    /** The stored `.Sovereign_GGUFs` folder document ID (D10), or null when never recorded. */
    fun storedFolderDocumentId(): String? =
        prefs.getString(KEY_FOLDER_DOCUMENT_ID, null)?.takeIf { it.isNotBlank() }

    /**
     * D10: record the shared folder's document ID. Best-effort — a
     * provider that cannot report it just leaves the stored ID alone,
     * and resolution falls back to the name lookup.
     */
    private fun storeFolderDocumentId(folder: DocumentFile) {
        runCatching { DocumentsContract.getDocumentId(folder.uri) }
            .getOrNull()?.takeIf { it.isNotBlank() }?.let { docId ->
                prefs.edit().putString(KEY_FOLDER_DOCUMENT_ID, docId).apply()
            }
    }

    /**
     * D11 grant-recovery on startup: if the stored tree URI is gone
     * (e.g. app data was cleared) but the system still lists a persisted
     * grant for the canonical parent, recover it instead of re-prompting.
     * Returns true when a grant was recovered. Never throws. The grant
     * is already persisted system-side, so this only re-records the URI
     * string (and the folder document ID); it never calls
     * `takePersistableUriPermission`. Whether the system grant survives
     * a data-clear is device leg T2 — untested on device.
     */
    fun recoverGrantIfNeeded(): Boolean {
        if (storedTreeUri() != null) return false
        val candidate = runCatching {
            appContext.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission && it.isWritePermission }
                .map { it.uri.toString() }
                .let { pickRecoveryCandidate(it) }
        }.getOrNull() ?: return false
        val uri = runCatching { Uri.parse(candidate) }.getOrNull() ?: return false
        prefs.edit().putString(KEY_TREE_URI, uri.toString()).apply()
        runCatching { sharedFolder()?.let { storeFolderDocumentId(it) } }
        return true
    }

    /**
     * The `.Sovereign_GGUFs` folder: adopted when it already exists under
     * the picked parent (created by another Sovereign app), created when it
     * does not. Never a second folder. Null when no grant is held.
     *
     * D10: resolves by the stored folder document ID first, so a rename
     * of the folder (via the Files app) still finds it; falls back to the
     * name lookup + adopt, and re-stores the document ID after a
     * fallback resolve so the next lookup is ID-based again.
     */
    fun sharedFolder(): DocumentFile? {
        val uri = storedTreeUri() ?: return null
        return runCatching {
            storedFolderDocumentId()?.let { docId ->
                val authority = uri.authority ?: DOCUMENTS_PROVIDER_AUTHORITY
                val folderUri = DocumentsContract.buildDocumentUri(authority, docId)
                val byId = DocumentFile.fromSingleUri(appContext, folderUri)
                if (byId != null && byId.exists() && byId.isDirectory) return@runCatching byId
            }
            val tree = DocumentFile.fromTreeUri(appContext, uri) ?: return null
            val folder = tree.findFile(SHARED_FOLDER_NAME) ?: tree.createDirectory(SHARED_FOLDER_NAME)
            folder?.let { storeFolderDocumentId(it) }
            folder
        }.getOrNull()
    }

    // ---- Index (spec §4, §7) ----

    fun readIndex(): SharedModelIndex {
        val folder = sharedFolder() ?: return SharedModelIndex.empty(packageName)
        val indexFile = folder.findFile(SharedModelIndex.INDEX_FILE_NAME) ?: return SharedModelIndex.empty(packageName)
        // Capped read: an oversized/hostile models.json in the (untrusted)
        // shared folder must not OOM every scan/open caller — past the cap
        // the index reads as empty and the next writeIndex rebuilds it.
        val bytes = runCatching {
            appContext.contentResolver.openInputStream(indexFile.uri)?.use { readCapped(it, MAX_INDEX_BYTES) }
        }.getOrNull() ?: return SharedModelIndex.empty(packageName)
        return SharedModelIndex.parse(bytes.toString(Charsets.UTF_8))
    }

    /** Atomic write (temp + rename) per spec §7. The previous index bytes
     * are snapshotted (capped) before the delete-then-rename publish, and
     * restored best-effort if the rename fails, so a failed publish cannot
     * leave the folder with no index at all. */
    fun writeIndex(index: SharedModelIndex) {
        val folder = sharedFolder() ?: throw IllegalStateException("Shared model folder is not set up")
        val previousBytes = folder.findFile(SharedModelIndex.INDEX_FILE_NAME)?.let { existing ->
            runCatching {
                appContext.contentResolver.openInputStream(existing.uri)?.use { readCapped(it, MAX_INDEX_BYTES) }
            }.getOrNull()
        }
        val tmpName = "${SharedModelIndex.INDEX_FILE_NAME}.tmp"
        folder.findFile(tmpName)?.delete()
        val tmp = folder.createFile("application/json", tmpName)
            ?: throw IllegalStateException("Could not create ${SharedModelIndex.INDEX_FILE_NAME} in the shared folder")
        try {
            appContext.contentResolver.openOutputStream(tmp.uri)?.use { out ->
                out.write(SharedModelIndex.serialize(index).toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: throw IllegalStateException("Could not write ${SharedModelIndex.INDEX_FILE_NAME}")
            folder.findFile(SharedModelIndex.INDEX_FILE_NAME)?.delete()
            if (!tmp.renameTo(SharedModelIndex.INDEX_FILE_NAME)) {
                if (previousBytes != null) {
                    runCatching {
                        folder.createFile("application/json", SharedModelIndex.INDEX_FILE_NAME)?.let { restored ->
                            appContext.contentResolver.openOutputStream(restored.uri)?.use { out ->
                                out.write(previousBytes)
                                out.flush()
                            }
                        }
                    }
                }
                throw IllegalStateException("Could not publish ${SharedModelIndex.INDEX_FILE_NAME}")
            }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            throw e
        }
    }

    fun indexEntryFor(file: String): SharedModelEntry? =
        readIndex().models.firstOrNull { it.file == file }

    fun recordVerified(file: String, sha256: String) {
        val index = readIndex()
        writeIndex(SharedModelIndex.markVerified(index, file, sha256, packageName))
    }

    // ---- Scanner (spec §5) ----

    data class ModelInfo(
        val file: String,
        val uri: Uri,
        val name: String?,
        val architecture: String?,
        val quant: String?,
        val paramsB: Double?,
        val bytes: Long,
        val sha256: String?,
        val verified: Boolean,
        val source: Source,
    ) {
        enum class Source { INDEX, HEADER, BOTH }
    }

    data class ScanResult(val models: List<ModelInfo>, val unrecognized: List<String>)

    /**
     * Enumerate *.gguf files in the shared folder with header info and
     * index cross-check. Files whose header does not parse land in
     * [ScanResult.unrecognized] and are never suggested or loaded.
     *
     * D12 single-writer convention: the scan is read-only with respect to
     * the index (merge-on-read in memory) — it does NOT record hashes for
     * files with no entry. Only the app that downloads a model writes its
     * entry ([installVerifiedFile], [migrateOne]); a file with no entry is
     * stream-hashed for this scan's result and the hash is recorded only
     * by an explicit [rebuildIndexFromScan]. The price is a re-hash on
     * every scan for files no app has recorded — the index entry is what
     * makes a file cheap to rescan, and the rebuild path is the remedy.
     */
    suspend fun scan(): ScanResult = withContext(Dispatchers.IO) {
        val folder = sharedFolder() ?: return@withContext ScanResult(emptyList(), emptyList())
        val index = readIndex()
        val byFile = index.models.associateBy { it.file }
        val models = mutableListOf<ModelInfo>()
        val unrecognized = mutableListOf<String>()
        val children = runCatching { folder.listFiles() }.getOrNull() ?: emptyArray()
        for (child in children) {
            if (!child.isFile) continue
            val name = child.name ?: continue
            if (!name.endsWith(".gguf", ignoreCase = true)) continue
            val header = runCatching {
                appContext.contentResolver.openInputStream(child.uri)?.use { GgufHeaderParser.parse(it) }
            }.getOrNull()
            val parsed = (header as? GgufHeaderParser.Result.Parsed)?.info
            if (parsed == null) {
                unrecognized += name
                continue
            }
            val entry = byFile[name]
            val tier = GgufTier.fromFileName(name)
            val paramsB = parsed.params?.let { it / 1_000_000_000.0 } ?: tier?.paramsB
            val quant = parsed.quantLabel ?: tier?.let { "Q4_K_M" }
            val sha: String?
            val verified: Boolean
            if (entry != null) {
                sha = entry.sha256
                verified = entry.verifiedAt != null
            } else {
                // No entry: hash for this scan's result only (D12 — the
                // scan does not write the index). No verified_at: the hash
                // alone proves nothing about where the file came from.
                sha = runCatching { sha256Of(child.uri) }.getOrNull()
                verified = false
            }
            models += ModelInfo(
                file = name,
                uri = child.uri,
                name = parsed.name ?: entry?.name ?: name.removeSuffix(".gguf"),
                architecture = parsed.architecture,
                quant = quant,
                paramsB = paramsB,
                bytes = child.length(),
                sha256 = sha,
                verified = verified,
                source = if (entry != null) ModelInfo.Source.BOTH else ModelInfo.Source.HEADER,
            )
        }
        ScanResult(models.sortedBy { it.file }, unrecognized.sorted())
    }

    /**
     * D12 rescan-rebuild: rebuild `models.json` from the folder contents.
     * Every parseable .gguf gets an entry (hashed when the index has
     * none); entries for files no longer present are dropped; `verified_at`
     * is kept per SHA-256 from the existing index; leases are kept for
     * files still present. The rebuilt index is published atomically
     * (temp + rename). A lost entry is metadata, never a lost model.
     * Called explicitly (Settings "Rebuild index") — the scan itself no
     * longer writes the index. Throws when no shared folder is set up.
     */
    suspend fun rebuildIndexFromScan(): SharedModelIndex = withContext(Dispatchers.IO) {
        val folder = sharedFolder() ?: throw IllegalStateException("Shared model folder is not set up")
        val existing = readIndex()
        val children = runCatching { folder.listFiles() }.getOrNull() ?: emptyArray()
        val scanned = mutableListOf<SharedModelIndex.ScannedFile>()
        for (child in children) {
            if (!child.isFile) continue
            val name = child.name ?: continue
            if (!name.endsWith(".gguf", ignoreCase = true)) continue
            val header = runCatching {
                appContext.contentResolver.openInputStream(child.uri)?.use { GgufHeaderParser.parse(it) }
            }.getOrNull()
            val parsed = (header as? GgufHeaderParser.Result.Parsed)?.info ?: continue
            val tier = GgufTier.fromFileName(name)
            val entry = existing.models.firstOrNull { it.file == name }
            val sha = entry?.sha256 ?: runCatching { sha256Of(child.uri) }.getOrNull() ?: continue
            scanned += SharedModelIndex.ScannedFile(
                file = name,
                name = parsed.name ?: entry?.name,
                sourceUrl = entry?.sourceUrl ?: tier?.url,
                sha256 = sha,
                paramsB = parsed.params?.let { it / 1_000_000_000.0 } ?: tier?.paramsB ?: entry?.paramsB,
                quant = parsed.quantLabel ?: tier?.let { "Q4_K_M" } ?: entry?.quant,
                bytes = child.length(),
                addedBy = entry?.addedBy,
                addedAt = entry?.addedAt,
            )
        }
        val rebuilt = SharedModelIndex.rebuild(existing, scanned, packageName)
        writeIndex(rebuilt)
        rebuilt
    }

    /**
     * D13: the deletion guard for one file — the live leases on it and
     * whether it is the only copy of its model. Read-only; the UI prompts
     * from this before deleting. A missing or corrupt `leases` array
     * reads as no leases (no guard), and the only-copy confirmation still
     * applies.
     */
    data class DeleteGuard(
        val liveLeases: List<SharedModelLease>,
        val onlyCopy: Boolean,
    )

    fun deleteGuardFor(fileName: String): DeleteGuard {
        val index = readIndex()
        return DeleteGuard(
            liveLeases = SharedModelIndex.liveLeases(index, fileName, Instant.now()),
            onlyCopy = SharedModelIndex.isOnlyCopy(index.models, fileName),
        )
    }

    /**
     * Delete a model from the shared folder and drop its index entry.
     * Returns false when the file is not in the shared folder (the caller
     * falls back to the legacy dir). Synchronous — DocumentFile delete is a
     * single ContentResolver call; call off the main thread for large trees.
     *
     * D13: a live lease blocks the delete — returns false without
     * deleting. The UI prompts from [deleteGuardFor] instead; a direct
     * call here refuses. The only-copy confirmation is UI-side (this
     * function cannot prompt). When the file IS deleted, its lease
     * entries are removed too — the ones that can still be present are
     * the stale ones, since a live lease blocks the delete above.
     */
    fun deleteSharedFile(fileName: String): Boolean {
        val folder = sharedFolder() ?: return false
        val file = folder.findFile(fileName) ?: return false
        if (!file.isFile) return false
        if (SharedModelIndex.liveLeases(readIndex(), fileName, Instant.now()).isNotEmpty()) return false
        val removed = file.delete()
        if (removed) {
            val index = readIndex()
            val hasEntry = index.models.any { it.file == fileName }
            val hasLeases = index.leases.any { it.file == fileName }
            if (hasEntry || hasLeases) {
                val withoutFile = index.copy(
                    models = index.models.filter { it.file != fileName },
                    updatedAt = SharedModelIndex.nowIso(),
                    updatedBy = packageName,
                )
                writeIndex(SharedModelIndex.removeLeasesForFile(withoutFile, fileName, packageName))
            }
        }
        return removed
    }

    // ---- Loader (spec §8) ----

    /**
     * Open a model file for reading. The caller holds the descriptor for the model's lifetime.
     *
     * D13: opening a model writes/refreshes this app's lease in
     * `models.json` — one per (package, file), `last_open` = now. Best
     * effort: a lease-write failure (a lost grant, a concurrent writer)
     * never fails the open. The lease is refreshed on open only, never
     * on scan or download. Called on a background thread by the loader
     * (LocalGgufLlmProvider.resolveModel), so the index round-trip does
     * not run on Main. Same read-modify-write race as the other index
     * writers (D12: no cross-process lock exists) — a lost lease weakens
     * the guard for that file, it never loses a model.
     */
    fun openModelFd(info: ModelInfo): ParcelFileDescriptor {
        val pfd = appContext.contentResolver.openFileDescriptor(info.uri, "r")
            ?: throw IllegalStateException("Could not open ${info.file} in the shared folder")
        runCatching {
            val fresh = readIndex()
            writeIndex(SharedModelIndex.refreshLease(fresh, packageName, info.file, SharedModelIndex.nowIso()))
        }
        return pfd
    }

    /** The path llama.cpp loads: the fd's /proc entry. The descriptor must stay open while the model is loaded. */
    fun fdPath(pfd: ParcelFileDescriptor): String = "/proc/self/fd/${pfd.fd}"

    /** Stream-hash a shared file by URI (used for verification before first load). */
    fun sha256Of(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        } ?: throw IllegalStateException("Could not open $uri for hashing")
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    // ---- Download landing (spec §7) ----

    /**
     * Copies [writeBody] into a staging file in the shared folder, verifies
     * its SHA-256, then publishes it over [destName] via [publishStaged].
     * The previously installed file is deleted only at publish time — after
     * the copy has verified — so a failed or cancelled copy leaves it
     * untouched. A failed publish leaves the staging file for the next
     * attempt to sweep (see the `findFile(stagedName)?.delete()` below).
     */
    private fun copyToStaged(
        folder: DocumentFile,
        destName: String,
        expectedSha256: String,
        checkActive: () -> Unit = {},
        writeBody: (OutputStream) -> Unit,
    ): DocumentFile {
        checkActive()
        val stagedName = "$destName.install-tmp"
        folder.findFile(stagedName)?.delete()
        val staged = folder.createFile("application/octet-stream", stagedName)
            ?: throw IllegalStateException("Could not create staging file for $destName")
        try {
            appContext.contentResolver.openOutputStream(staged.uri)?.use { out -> writeBody(out) }
                ?: throw IllegalStateException("Could not write $destName")
            val copySha = sha256Of(staged.uri)
            require(copySha.equals(expectedSha256, ignoreCase = true)) {
                "SHA-256 mismatch after copying $destName into the shared folder"
            }
        } catch (e: Exception) {
            runCatching { staged.delete() }
            throw e
        }
        return publishStaged(folder, staged, destName)
    }

    /**
     * Install an already-verified temp file into the shared folder: copy in
     * via ContentResolver, hash the copy, delete the temp, append the index
     * entry. On any failure the partial shared file is removed and the temp
     * is left for the caller to delete. Idempotent: a file already present
     * with the same hash is kept and the temp is deleted.
     */
    suspend fun installVerifiedFile(
        tempFile: File,
        tier: GgufTier,
        sha256: String,
        checkActive: () -> Unit = {},
    ): ModelInfo =
        withContext(Dispatchers.IO) {
            // Cancel gate first: a stop that landed after transport commit
            // must abort before the existing shared file is deleted, so the
            // previously installed model survives a cancelled install.
            checkActive()
            val folder = sharedFolder() ?: throw IllegalStateException("Shared model folder is not set up")
            val existing = folder.findFile(tier.fileName)
            if (existing != null && existing.isFile) {
                val existingSha = runCatching { sha256Of(existing.uri) }.getOrNull()
                if (existingSha?.equals(sha256, ignoreCase = true) == true) {
                    tempFile.delete()
                    return@withContext modelInfoFor(existing, tier)
                }
                // Differing existing file: left in place until the staged
                // replacement has copied + verified (copyToStaged publishes
                // over it atomically-ish at the end).
            }
            val published = copyToStaged(folder, tier.fileName, sha256, checkActive) { out ->
                tempFile.inputStream().use { input -> copyStream(input, out, checkActive) }
            }
            tempFile.delete()
            val entry = SharedModelEntry(
                file = tier.fileName,
                name = tier.label,
                sourceUrl = tier.url,
                sha256 = sha256.lowercase(Locale.ROOT),
                paramsB = tier.paramsB,
                quant = "Q4_K_M",
                bytes = tier.expectedBytes,
                addedBy = packageName,
                addedAt = SharedModelIndex.nowIso(),
                verifiedAt = SharedModelIndex.nowIso(),
            )
            writeIndex(SharedModelIndex.upsert(readIndex(), entry, packageName))
            modelInfoFor(published, tier)
        }

    private fun modelInfoFor(file: DocumentFile, tier: GgufTier?): ModelInfo {
        val name = file.name ?: tier?.fileName.orEmpty()
        val entry = indexEntryFor(name)
        return ModelInfo(
            file = name,
            uri = file.uri,
            name = tier?.label ?: entry?.name ?: name.removeSuffix(".gguf"),
            architecture = null,
            quant = "Q4_K_M",
            paramsB = tier?.paramsB ?: entry?.paramsB,
            bytes = file.length(),
            sha256 = entry?.sha256,
            verified = entry?.verifiedAt != null,
            source = if (entry != null) ModelInfo.Source.BOTH else ModelInfo.Source.HEADER,
        )
    }

    // ---- Migration (spec §9) ----

    data class LegacyModel(val file: File, val bytes: Long)

    /** Legacy models still in filesDir/models that have not been moved or declined for this version. */
    fun pendingMigrations(): List<LegacyModel> {
        val dir = legacyDir
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && it.extension.equals("gguf", ignoreCase = true) }
            ?.filter { !isMoved(it.name) && !isDeclined(it.name) }
            ?.map { LegacyModel(it, it.length()) }
            ?.sortedBy { it.file.name }
            ?: emptyList()
    }

    fun isMoved(fileName: String): Boolean =
        prefs.getBoolean(KEY_MOVED_PREFIX + fileName, false)

    /** True when the user declined this file at the current app version (re-prompt on the next update). */
    fun isDeclined(fileName: String): Boolean {
        val declinedAt = prefs.getInt(KEY_DECLINED_PREFIX + fileName, -1)
        return declinedAt >= 0 && declinedAt >= versionCode
    }

    fun markDeclined(fileName: String) {
        prefs.edit().putInt(KEY_DECLINED_PREFIX + fileName, versionCode).apply()
    }

    /**
     * Move one legacy model once: hash it, copy it into the shared folder
     * (skip the copy when an identical SHA-256 is already there), verify
     * the copy, delete the original, add the index entry. Never
     * re-downloads. Returns the shared [ModelInfo], or null when the file
     * vanished mid-migration.
     */
    suspend fun migrateOne(legacy: LegacyModel): ModelInfo? = withContext(Dispatchers.IO) {
        val folder = sharedFolder() ?: throw IllegalStateException("Shared model folder is not set up")
        if (!legacy.file.exists()) return@withContext null
        val sha = sha256OfFile(legacy.file)
        val existing = folder.findFile(legacy.file.name)
        if (existing != null && existing.isFile) {
            val existingSha = runCatching { sha256Of(existing.uri) }.getOrNull()
            if (existingSha?.equals(sha, ignoreCase = true) == true) {
                legacy.file.delete()
                prefs.edit().putBoolean(KEY_MOVED_PREFIX + legacy.file.name, true).apply()
                return@withContext modelInfoFor(existing, GgufTier.fromFileName(legacy.file.name))
            }
            // Differing existing file: replaced only at publish time, after
            // the staged copy verifies (copyToStaged).
        }
        val published = copyToStaged(folder, legacy.file.name, sha) { out ->
            legacy.file.inputStream().use { input -> copyStream(input, out) }
        }
        legacy.file.delete()
        prefs.edit().putBoolean(KEY_MOVED_PREFIX + legacy.file.name, true).apply()
        val tier = GgufTier.fromFileName(legacy.file.name)
        val entry = SharedModelEntry(
            file = legacy.file.name,
            name = tier?.label,
            sourceUrl = tier?.url,
            sha256 = sha.lowercase(Locale.ROOT),
            paramsB = tier?.paramsB,
            quant = "Q4_K_M",
            bytes = legacy.bytes,
            addedBy = packageName,
            addedAt = SharedModelIndex.nowIso(),
            verifiedAt = SharedModelIndex.nowIso(),
        )
        writeIndex(SharedModelIndex.upsert(readIndex(), entry, packageName))
        modelInfoFor(published, tier)
    }

    /** True when this file was already moved out of the storage-root folder (never re-migrated). */
    fun isRootMoved(fileName: String): Boolean =
        prefs.getBoolean(KEY_ROOT_MOVED_PREFIX + fileName, false)

    data class RootMigrationResult(
        val migrated: List<String>,
        val skipped: List<String>,
        val failed: List<String>,
    )

    /**
     * One-time migration from a storage-root install (Glenn's 6 Dec root
     * call, reverted the same day): the user picks the root
     * `.Sovereign_GGUFs` folder itself — a subfolder grant, which the
     * picker allows — and every GGUF in it is moved into the Documents
     * shared folder: hash, copy, verify the copy, delete the original,
     * record the index entry. The picked tree IS the source folder (not
     * a parent; do not look for `.Sovereign_GGUFs` inside it). Files
     * already marked moved are skipped; a per-file failure is recorded
     * and the migration continues with the next file. Never
     * re-downloads. The result is reported to the UI, which names the
     * moved / skipped / failed files.
     */
    suspend fun migrateFromRootFolder(rootFolderTreeUri: Uri): RootMigrationResult =
        withContext(Dispatchers.IO) {
            val folder = sharedFolder() ?: throw IllegalStateException("Shared model folder is not set up")
            val source = DocumentFile.fromTreeUri(appContext, rootFolderTreeUri)
                ?: throw IllegalStateException("Could not open the storage-root folder")
            val names = runCatching { source.listFiles() }.getOrNull()?.mapNotNull { it.name }
                ?: emptyList()
            val candidates = selectRootMigrationCandidates(names) { isRootMoved(it) }
            val skipped = names
                .filter { it.endsWith(".gguf", ignoreCase = true) && it !in candidates }
                .sorted()
            val migrated = mutableListOf<String>()
            val failed = mutableListOf<String>()
            for (name in candidates) {
                val src = source.findFile(name)
                if (src == null || !src.isFile) {
                    failed += name
                    continue
                }
                runCatching { migrateRootFile(folder, src, name) }
                    .onSuccess { migrated += name }
                    .onFailure { failed += name }
            }
            RootMigrationResult(migrated.sorted(), skipped, failed.sorted())
        }

    /**
     * Move one root-folder GGUF into the shared folder: hash it, copy it
     * in (skip the copy when an identical SHA-256 is already there),
     * verify the copy, delete the original, add the index entry. Mirrors
     * [migrateOne] (spec §9) but the source is a [DocumentFile], not a
     * [File]. The entry records `verified_at` because the copy was
     * hash-verified against the source — the same rule [migrateOne]
     * applies to legacy private-dir models. A file whose hash no catalog
     * knows still needs the §11 confirmation at load time.
     */
    private fun migrateRootFile(folder: DocumentFile, src: DocumentFile, name: String): ModelInfo {
        val bytes = src.length()
        val sha = sha256Of(src.uri)
        val existing = folder.findFile(name)
        if (existing != null && existing.isFile) {
            val existingSha = runCatching { sha256Of(existing.uri) }.getOrNull()
            if (existingSha?.equals(sha, ignoreCase = true) == true) {
                src.delete()
                prefs.edit().putBoolean(KEY_ROOT_MOVED_PREFIX + name, true).apply()
                return modelInfoFor(existing, GgufTier.fromFileName(name))
            }
            // Differing existing file: replaced only at publish time, after
            // the staged copy verifies (copyToStaged).
        }
        val published = copyToStaged(folder, name, sha) { out ->
            appContext.contentResolver.openInputStream(src.uri)?.use { input ->
                copyStream(input, out)
            } ?: throw IllegalStateException("Could not read $name from the storage-root folder")
        }
        src.delete()
        prefs.edit().putBoolean(KEY_ROOT_MOVED_PREFIX + name, true).apply()
        val tier = GgufTier.fromFileName(name)
        val entry = SharedModelEntry(
            file = name,
            name = tier?.label,
            sourceUrl = tier?.url,
            sha256 = sha.lowercase(Locale.ROOT),
            paramsB = tier?.paramsB,
            quant = "Q4_K_M",
            bytes = bytes,
            addedBy = packageName,
            addedAt = SharedModelIndex.nowIso(),
            verifiedAt = SharedModelIndex.nowIso(),
        )
        writeIndex(SharedModelIndex.upsert(readIndex(), entry, packageName))
        return modelInfoFor(published, tier)
    }

    // ---- Unknown-file confirmation (spec §11) ----

    /**
     * A file whose hash is unknown to any catalog loads only after an
     * explicit user confirmation naming the file and its hash. The
     * confirmation is recorded per hash so the user is not re-prompted.
     */
    fun isUnknownConfirmed(sha256: String): Boolean =
        prefs.getBoolean(KEY_CONFIRM_UNKNOWN_PREFIX + sha256.lowercase(Locale.ROOT), false)

    fun confirmUnknown(sha256: String) {
        prefs.edit().putBoolean(KEY_CONFIRM_UNKNOWN_PREFIX + sha256.lowercase(Locale.ROOT), true).apply()
    }

    private fun sha256OfFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    private fun copyStream(input: InputStream, output: OutputStream, checkActive: () -> Unit = {}) {
        val buffer = ByteArray(128 * 1024)
        while (true) {
            // A cancelled install aborts mid-copy (GB-scale SAF copies are
            // not cancellable by coroutine cancellation alone) instead of
            // running to completion after the user cancelled.
            checkActive()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        output.flush()
    }
}
