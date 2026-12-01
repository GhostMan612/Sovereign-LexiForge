package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Downloads the full lexicon from a GitHub Release asset and replaces the local copy atomically.
 * The bundled seed DB is used until (and unless) a download is explicitly requested.
 *
 * Asset convention: https://github.com/<owner>/<repo>/releases/latest/download/lexicon_slim.db.gz
 */
class LexiconDownloadManager(
    private val context: Context,
    private val assetUrl: String = DEFAULT_ASSET_URL,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build(),
) {
    companion object {
        const val DEFAULT_ASSET_URL =
            "https://github.com/GhostMan612/Sovereign-LexiForge/releases/latest/download/lexicon_slim.db.gz"
    }
    private val downloadLock = Mutex()

    /** Downloads, decompresses and atomically swaps in lexicon.db. Never leaves a partial DB behind. */
    suspend fun downloadFullLexicon(onProgress: (Float) -> Unit = {}): Result<File> = withContext(Dispatchers.IO) {
        downloadLock.withLock {
        val target = File(context.filesDir, "lexicon.db")
        val temporary = File(context.filesDir, "lexicon.db.download")
        runCatching {
            val request = Request.Builder().url(assetUrl).header("Accept-Encoding", "identity").get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("Lexicon download failed: HTTP ${response.code}")
                val body = response.body ?: error("Lexicon download returned an empty body")
                val jobContext = coroutineContext
                DownloadIntegrity.inflate(body.byteStream(), temporary, body.contentLength(), onProgress) {
                    jobContext.ensureActive()
                }
            }
            SQLiteDatabase.openDatabase(temporary.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
                database.rawQuery("PRAGMA quick_check", null).use { cursor ->
                    check(cursor.moveToFirst() && cursor.getString(0) == "ok" && !cursor.moveToNext()) {
                        "Downloaded lexicon failed SQLite quick_check"
                    }
                }
                database.rawQuery("SELECT value FROM db_meta WHERE key = 'schema_version'", null).use { cursor ->
                    check(cursor.moveToFirst() && !cursor.getString(0).isNullOrBlank()) {
                        "Downloaded lexicon has no schema_version"
                    }
                }
            }
            coroutineContext.ensureActive()
            replaceAtomically(temporary, target)
            onProgress(1f)
            target
        }.onFailure {
            temporary.delete()
            if (it is CancellationException) throw it
        }
        }
    }

    private fun replaceAtomically(source: File, target: File) {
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
}
