package com.sovereign.lexiforge.data.lexicon

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Read-only gateway to pre-compiled lexicon.db; query latency depends on corpus/cache state.
 * Copies lexicon.db from assets (or external download path) into app filesDir on first run.
 */
class LexiconRepository(private val context: Context) {

    private var db: SQLiteDatabase? = null
    private val databaseLock = ReentrantReadWriteLock()

    /** Drop the cached handle so a newly downloaded DB is picked up on the next query. */
    fun invalidate() = databaseLock.write {
        runCatching { db?.close() }
        db = null
    }

    fun isReady(): Boolean = databaseLock.read { ensureOpen() != null }

    /** Reads the db_meta table written by build_lexicon.py. */
    fun readMeta(): Map<String, String> {
        return databaseLock.read {
        val database = ensureOpen() ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        runCatching {
            database.rawQuery("SELECT key, value FROM db_meta", null).use { cursor ->
                while (cursor.moveToNext()) out[cursor.getString(0)] = cursor.getString(1)
            }
        }
        return out
        }
    }

    @Synchronized
    private fun ensureOpen(): SQLiteDatabase? {
        if (db?.isOpen == true) return db
        val dbFile = File(context.filesDir, "lexicon.db")
        if (!dbFile.exists()) {
            // Copy to a temp file first so a failed copy is never mistaken for a valid DB.
            val tmp = File(context.filesDir, "lexicon.db.tmp")
            runCatching {
                context.assets.open("lexicon.db").use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                if (!tmp.renameTo(dbFile)) error("Could not move lexicon.db into place")
            }.onFailure {
                tmp.delete()
                return null
            }
        }
        return runCatching {
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        }.getOrNull().also { db = it }
    }

    fun searchPrefix(prefix: String, limit: Int = 20): List<String> {
        return databaseLock.read {
        val database = ensureOpen() ?: return emptyList()
        val results = mutableListOf<String>()
        val escaped = prefix.lowercase(Locale.ROOT)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        database.rawQuery(
            "SELECT DISTINCT lemma FROM words WHERE lemma_lower LIKE ? ESCAPE '\\' ORDER BY freq_rank ASC LIMIT ?",
            arrayOf("$escaped%", limit.toString()),
        ).use { c ->
            while (c.moveToNext()) results += c.getString(0)
        }
        return results
        }
    }

    fun reverseSearch(query: String, limit: Int = 15): List<Pair<Long, String>> {
        return databaseLock.read {
        val database = ensureOpen() ?: return emptyList()
        // Parameter binding prevents SQL injection, but the value is still FTS5 query syntax.
        // Quote every token so user/tool text cannot parse as operators or malformed expressions.
        val ftsQuery = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            .joinToString(" ") { token -> "\"${token.replace("\"", "\"\"")}\"" }
        if (ftsQuery.isEmpty()) return emptyList()
        val results = mutableListOf<Pair<Long, String>>()
        runCatching {
            database.rawQuery(
                "SELECT word_id, lemma FROM lexicon_fts WHERE lexicon_fts MATCH ? LIMIT ?",
                arrayOf(ftsQuery, limit.toString()),
            ).use { c ->
                while (c.moveToNext()) results += c.getLong(0) to c.getString(1)
            }
        }
        return results
        }
    }

    fun lookupDossier(lemma: String): WordDossier? {
        return databaseLock.read {
        val database = ensureOpen() ?: return null
        database.rawQuery(
            """SELECT id, lemma, pos, ipa, syllable_text, syllable_count, stress_pattern, first_era, etymology_summary
               FROM words WHERE lemma_lower = ? ORDER BY freq_rank ASC LIMIT 1""",
            arrayOf(lemma.lowercase(Locale.ROOT)),
        ).use { c ->
            if (!c.moveToFirst()) return null
            val wid = c.getLong(0)
            val senses = mutableListOf<WordSense>()
            database.rawQuery(
                "SELECT sense_order, definition, tags, example FROM senses WHERE word_id = ? ORDER BY sense_order",
                arrayOf(wid.toString()),
            ).use { sc ->
                while (sc.moveToNext()) {
                    senses += WordSense(
                        order = sc.getInt(0),
                        definition = sc.getString(1),
                        tags = sc.getString(2)?.split("|")?.filter { it.isNotBlank() } ?: emptyList(),
                        example = sc.getString(3),
                    )
                }
            }
            val morphemes = mutableListOf<MorphemePart>()
            database.rawQuery(
                """SELECT m.form, m.kind, m.meaning
                   FROM word_morphemes wm JOIN morphemes m ON m.id = wm.morpheme_id
                   WHERE wm.word_id = ? ORDER BY wm.position""",
                arrayOf(wid.toString()),
            ).use { mc ->
                while (mc.moveToNext()) {
                    morphemes += MorphemePart(mc.getString(0), mc.getString(1), mc.getString(2))
                }
            }
            val doublets = mutableListOf<String>()
            database.rawQuery(
                """SELECT w.lemma FROM doublet_pairs d
                   JOIN words w ON w.id = CASE WHEN d.word_id_a = ? THEN d.word_id_b ELSE d.word_id_a END
                   WHERE d.word_id_a = ? OR d.word_id_b = ?""",
                arrayOf(wid.toString(), wid.toString(), wid.toString()),
            ).use { dc ->
                while (dc.moveToNext()) doublets += dc.getString(0)
            }

            return WordDossier(
                id = wid,
                lemma = c.getString(1),
                pos = c.getString(2),
                ipa = c.getString(3),
                syllableText = c.getString(4),
                syllableCount = if (c.isNull(5)) null else c.getInt(5),
                stressPattern = c.getString(6),
                firstEra = c.getString(7),
                etymologySummary = c.getString(8),
                senses = senses,
                morphemes = morphemes,
                doublets = doublets,
            )
        }
        }
    }

    fun findRhymes(lemma: String, syllables: Int? = null, limit: Int = 60): List<RhymeMatch> {
        return databaseLock.read {
        val database = ensureOpen() ?: return emptyList()
        var pri = ""
        var tail = ""
        var vow = ""
        database.rawQuery(
            """SELECT p.rhyme_key_primary, p.rhyme_key_tail, p.tail_vowels
               FROM phonetics p JOIN words w ON w.id = p.word_id
               WHERE w.lemma_lower = ? LIMIT 1""",
            arrayOf(lemma.lowercase(Locale.ROOT)),
        ).use { c ->
            if (!c.moveToFirst()) return emptyList()
            pri = c.getString(0)
            tail = c.getString(1)
            vow = c.getString(2)
        }

        val sylFilter = if (syllables != null) "AND w.syllable_count = ?" else ""
        val arguments = mutableListOf(pri, tail, pri, tail, vow, lemma.lowercase(Locale.ROOT))
        if (syllables != null) arguments += syllables.toString()
        arguments += limit.toString()
        val out = mutableListOf<RhymeMatch>()
        database.rawQuery(
            """SELECT DISTINCT w.id, w.lemma, w.syllable_count, w.stress_pattern,
                      CASE WHEN p.rhyme_key_primary = ? THEN 1
                           WHEN p.rhyme_key_tail = ? THEN 2
                           ELSE 3 END AS tier
               FROM phonetics p JOIN words w ON w.id = p.word_id
               WHERE (p.rhyme_key_primary = ? OR p.rhyme_key_tail = ? OR p.tail_vowels = ?)
                 AND w.lemma_lower != ?
                 $sylFilter
               ORDER BY tier ASC, w.freq_rank ASC LIMIT ?""",
            arguments.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) {
                val tier = when (c.getInt(4)) {
                    1 -> RhymeTier.PERFECT
                    2 -> RhymeTier.TAIL
                    else -> RhymeTier.SLANT
                }
                out += RhymeMatch(
                    wordId = c.getLong(0),
                    lemma = c.getString(1),
                    syllableCount = if (c.isNull(2)) null else c.getInt(2),
                    stressPattern = c.getString(3),
                    tier = tier,
                )
            }
        }
        return out
        }
    }

    fun traceEtymology(wordId: Long): List<EtymologyNode> {
        return databaseLock.read {
        val database = ensureOpen() ?: return emptyList()
        val out = mutableListOf<EtymologyNode>()
        database.rawQuery(
            """WITH RECURSIVE lineage(node_id, parent_id, rel_type, depth) AS (
                   SELECT e.child_id, e.parent_id, e.rel_type, 1
                   FROM etymology_edges e
                   JOIN etymology_nodes n ON n.id = e.child_id
                   WHERE n.word_id = ?
                   UNION ALL
                   SELECT e.child_id, e.parent_id, e.rel_type, l.depth + 1
                   FROM etymology_edges e
                   JOIN lineage l ON e.child_id = l.parent_id
                   WHERE l.depth < 10
               )
               SELECT p.id, l.depth, l.rel_type, p.lang_code, p.era_label, p.lemma, p.gloss, p.word_id
               FROM lineage l JOIN etymology_nodes p ON p.id = l.parent_id""",
            arrayOf(wordId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out += EtymologyNode(
                    id = c.getLong(0),
                    depth = c.getInt(1),
                    relType = c.getString(2),
                    langCode = c.getString(3),
                    eraLabel = c.getString(4),
                    lemma = c.getString(5),
                    gloss = c.getString(6),
                    wordId = if (c.isNull(7)) null else c.getLong(7),
                )
            }
        }
        return out
        }
    }

    fun getOntology(wordId: Long, relation: String): List<OntologyNeighbor> {
        return databaseLock.read {
        val database = ensureOpen() ?: return emptyList()
        val out = mutableListOf<OntologyNeighbor>()
        database.rawQuery(
            """SELECT w.id, w.lemma, o.rel_type
               FROM ontology_edges o JOIN words w ON w.id = o.dst_word_id
               WHERE o.src_word_id = ? AND o.rel_type = ?
               ORDER BY w.freq_rank ASC LIMIT 40""",
            arrayOf(wordId.toString(), relation),
        ).use { c ->
            while (c.moveToNext()) {
                out += OntologyNeighbor(c.getLong(0), c.getString(1), c.getString(2))
            }
        }
        return out
        }
    }

    /**
     * Walks DOWNWARD from any ancestor/PIE node to all linked modern English words.
     * etymology_edges point child -> parent, so descendants are joined on parent_id.
     */
    fun findRootCousins(etymNodeId: Long, maxDepth: Int = 10): List<EtymologyNode> {
        return databaseLock.read {
        val database = ensureOpen() ?: return emptyList()
        val out = mutableListOf<EtymologyNode>()
        database.rawQuery(
            """WITH RECURSIVE descendants(node_id, rel_type, depth) AS (
                   SELECT ?, '', 0
                   UNION ALL
                   SELECT e.child_id, e.rel_type, d.depth + 1
                   FROM etymology_edges e JOIN descendants d ON e.parent_id = d.node_id
                   WHERE d.depth < ?
               )
               SELECT n.id, d.depth, d.rel_type, n.lang_code, n.era_label,
                      n.lemma, n.gloss, n.word_id
               FROM descendants d JOIN etymology_nodes n ON n.id = d.node_id
               WHERE d.depth > 0 AND n.word_id IS NOT NULL
               ORDER BY d.depth ASC, n.lemma ASC""",
            arrayOf(etymNodeId.toString(), maxDepth.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                out += EtymologyNode(
                    id = c.getLong(0),
                    depth = c.getInt(1),
                    relType = c.getString(2),
                    langCode = c.getString(3),
                    eraLabel = c.getString(4),
                    lemma = c.getString(5),
                    gloss = c.getString(6),
                    wordId = if (c.isNull(7)) null else c.getLong(7),
                )
            }
        }
        return out
        }
    }
}
