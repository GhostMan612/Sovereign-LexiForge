// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.documentfile.provider.DocumentFile
import com.sovereign.lexiforge.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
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
        private const val KEY_MOVED_PREFIX = "migration_moved_"
        private const val KEY_ROOT_MOVED_PREFIX = "root_migration_moved_"
        private const val KEY_DECLINED_PREFIX = "migration_declined_version_"
        private const val KEY_CONFIRM_UNKNOWN_PREFIX = "confirm_unknown_"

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
     */
    fun adoptTreeUri(uri: Uri) {
        appContext.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        prefs.edit().putString(KEY_TREE_URI, uri.toString()).apply()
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
        prefs.edit().remove(KEY_TREE_URI).apply()
    }

    /** Display name of the picked parent folder, or null when not set up. */
    fun parentDisplayName(): String? {
        val uri = storedTreeUri() ?: return null
        return runCatching { DocumentFile.fromTreeUri(appContext, uri)?.name }.getOrNull()
    }

    /**
     * The `.Sovereign_GGUFs` folder: adopted when it already exists under
     * the picked parent (created by another Sovereign app), created when it
     * does not. Never a second folder. Null when no grant is held.
     */
    fun sharedFolder(): DocumentFile? {
        val uri = storedTreeUri() ?: return null
        return runCatching {
            val tree = DocumentFile.fromTreeUri(appContext, uri) ?: return null
            tree.findFile(SHARED_FOLDER_NAME) ?: tree.createDirectory(SHARED_FOLDER_NAME)
        }.getOrNull()
    }

    // ---- Index (spec §4, §7) ----

    fun readIndex(): SharedModelIndex {
        val folder = sharedFolder() ?: return SharedModelIndex.empty(packageName)
        val indexFile = folder.findFile(SharedModelIndex.INDEX_FILE_NAME) ?: return SharedModelIndex.empty(packageName)
        val text = runCatching {
            appContext.contentResolver.openInputStream(indexFile.uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull() ?: return SharedModelIndex.empty(packageName)
        return SharedModelIndex.parse(text)
    }

    /** Atomic write (temp + rename) per spec §7. */
    fun writeIndex(index: SharedModelIndex) {
        val folder = sharedFolder() ?: throw IllegalStateException("Shared model folder is not set up")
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
     * [ScanResult.unrecognized] and are never suggested or loaded. A file
     * with no index entry is stream-hashed once and the hash is recorded in
     * the index (without `verified_at` — the hash alone is not a trust
     * anchor), so later scans do not re-hash multi-GB files.
     */
    suspend fun scan(): ScanResult = withContext(Dispatchers.IO) {
        val folder = sharedFolder() ?: return@withContext ScanResult(emptyList(), emptyList())
        val index = readIndex()
        val byFile = index.models.associateBy { it.file }
        val models = mutableListOf<ModelInfo>()
        val unrecognized = mutableListOf<String>()
        var indexDirty = false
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
                sha = runCatching { sha256Of(child.uri) }.getOrNull()
                verified = false
                if (sha != null) {
                    // Record the hash so the next scan does not re-hash a
                    // multi-GB file. No verified_at: the hash alone proves
                    // nothing about where the file came from.
                    val recorded = SharedModelEntry(
                        file = name,
                        name = parsed.name,
                        sourceUrl = null,
                        sha256 = sha,
                        paramsB = paramsB,
                        quant = quant,
                        bytes = child.length(),
                        addedBy = packageName,
                        addedAt = SharedModelIndex.nowIso(),
                        verifiedAt = null,
                    )
                    writeIndex(SharedModelIndex.upsert(readIndex(), recorded, packageName))
                    indexDirty = true
                }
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
        // Re-read the index when the scan recorded hashes, so the returned
        // verified flags match what is now on disk.
        if (indexDirty) {
            val fresh = readIndex().models.associateBy { it.file }
            val refreshed = models.map { info ->
                val entry = fresh[info.file]
                if (entry != null) info.copy(verified = entry.verifiedAt != null) else info
            }
            ScanResult(refreshed.sortedBy { it.file }, unrecognized.sorted())
        } else {
            ScanResult(models.sortedBy { it.file }, unrecognized.sorted())
        }
    }

    /**
     * Delete a model from the shared folder and drop its index entry.
     * Returns false when the file is not in the shared folder (the caller
     * falls back to the legacy dir). Synchronous — DocumentFile delete is a
     * single ContentResolver call; call off the main thread for large trees.
     */
    fun deleteSharedFile(fileName: String): Boolean {
        val folder = sharedFolder() ?: return false
        val file = folder.findFile(fileName) ?: return false
        if (!file.isFile) return false
        val removed = file.delete()
        if (removed) {
            val index = readIndex()
            if (index.models.any { it.file == fileName }) {
                writeIndex(
                    index.copy(
                        models = index.models.filter { it.file != fileName },
                        updatedAt = SharedModelIndex.nowIso(),
                        updatedBy = packageName,
                    ),
                )
            }
        }
        return removed
    }

    // ---- Loader (spec §8) ----

    /** Open a model file for reading. The caller holds the descriptor for the model's lifetime. */
    fun openModelFd(info: ModelInfo): ParcelFileDescriptor =
        appContext.contentResolver.openFileDescriptor(info.uri, "r")
            ?: throw IllegalStateException("Could not open ${info.file} in the shared folder")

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
     * Install an already-verified temp file into the shared folder: copy in
     * via ContentResolver, hash the copy, delete the temp, append the index
     * entry. On any failure the partial shared file is removed and the temp
     * is left for the caller to delete. Idempotent: a file already present
     * with the same hash is kept and the temp is deleted.
     */
    suspend fun installVerifiedFile(tempFile: File, tier: GgufTier, sha256: String): ModelInfo =
        withContext(Dispatchers.IO) {
            val folder = sharedFolder() ?: throw IllegalStateException("Shared model folder is not set up")
            val existing = folder.findFile(tier.fileName)
            if (existing != null && existing.isFile) {
                val existingSha = runCatching { sha256Of(existing.uri) }.getOrNull()
                if (existingSha?.equals(sha256, ignoreCase = true) == true) {
                    tempFile.delete()
                    return@withContext modelInfoFor(existing, tier)
                }
                existing.delete()
            }
            val created = folder.createFile("application/octet-stream", tier.fileName)
                ?: throw IllegalStateException("Could not create ${tier.fileName} in the shared folder")
            try {
                appContext.contentResolver.openOutputStream(created.uri)?.use { out ->
                    tempFile.inputStream().use { input -> copyStream(input, out) }
                } ?: throw IllegalStateException("Could not write ${tier.fileName}")
                val copySha = sha256Of(created.uri)
                require(copySha.equals(sha256, ignoreCase = true)) {
                    "SHA-256 mismatch after copying ${tier.fileName} into the shared folder"
                }
            } catch (e: Exception) {
                runCatching { created.delete() }
                throw e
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
            modelInfoFor(created, tier)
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
            existing.delete()
        }
        val created = folder.createFile("application/octet-stream", legacy.file.name)
            ?: throw IllegalStateException("Could not create ${legacy.file.name} in the shared folder")
        try {
            appContext.contentResolver.openOutputStream(created.uri)?.use { out ->
                legacy.file.inputStream().use { input -> copyStream(input, out) }
            } ?: throw IllegalStateException("Could not write ${legacy.file.name}")
            val copySha = sha256Of(created.uri)
            require(copySha.equals(sha, ignoreCase = true)) {
                "SHA-256 mismatch after migrating ${legacy.file.name}"
            }
        } catch (e: Exception) {
            runCatching { created.delete() }
            throw e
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
        modelInfoFor(created, tier)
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
            existing.delete()
        }
        val created = folder.createFile("application/octet-stream", name)
            ?: throw IllegalStateException("Could not create $name in the shared folder")
        try {
            appContext.contentResolver.openOutputStream(created.uri)?.use { out ->
                appContext.contentResolver.openInputStream(src.uri)?.use { input ->
                    copyStream(input, out)
                } ?: throw IllegalStateException("Could not read $name from the storage-root folder")
            } ?: throw IllegalStateException("Could not write $name")
            val copySha = sha256Of(created.uri)
            require(copySha.equals(sha, ignoreCase = true)) {
                "SHA-256 mismatch after migrating $name"
            }
        } catch (e: Exception) {
            runCatching { created.delete() }
            throw e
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
        return modelInfoFor(created, tier)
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

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        output.flush()
    }
}
