package com.shlok.ezer.chat

import android.database.sqlite.SQLiteDatabase
import com.shlok.ezer.core.general.text.FoldedText
import com.shlok.ezer.diag.EzerLog
import java.io.File

/**
 * What was said in the conversations, ready to be searched by part of a word. It is only a copy: it lies outside backups, and a
 * broken or missing one is built again from the conversations.
 *
 * SQLite finds the beginning of a word quickly but not its middle, so every word is written down once from each of its letters
 * on ("birthday", "irthday", "rthday"). The words are folded before, so SQLite needs to know nothing about accents.
 */
class MessageIndex(private val file: File) {
    class Said(val text: String, val target: ChatTarget)

    /** Which conversations have each of the terms in what was said. */
    class Found(val byTerm: List<Set<String>>)

    private var db: SQLiteDatabase? = null

    /** The state each conversation was written down in. */
    fun stamps(): Map<String, String> = use(emptyMap()) { db ->
        db.rawQuery("SELECT id, stamp FROM chats", null).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) } }
    }

    fun put(id: String, stamp: String, said: List<Said>) = use(Unit) { db ->
        db.inTransaction {
            forget(db, id)
            execSQL("INSERT INTO chats(id, stamp) VALUES(?, ?)", arrayOf(id, stamp))
            val chat = db.rawQuery("SELECT rowid FROM chats WHERE id = ?", arrayOf(id)).use { it.moveToFirst(); it.getLong(0) }
            val row = compileStatement("INSERT INTO said(chat, place, text) VALUES(?, ?, ?)")
            val words = compileStatement("INSERT INTO words(docid, parts) VALUES(?, ?)")
            for (s in said) {
                row.bindLong(1, chat); row.bindString(2, write(s.target)); row.bindString(3, s.text)
                words.bindLong(1, row.executeInsert()); words.bindString(2, parts(s.text))
                words.executeInsert()
            }
        }
    }

    fun forget(id: String) = use(Unit) { db -> db.inTransaction { forget(db, id) } }

    private fun forget(db: SQLiteDatabase, id: String) {
        val of = "(SELECT rowid FROM chats WHERE id = ?)"
        db.execSQL("DELETE FROM words WHERE docid IN (SELECT rowid FROM said WHERE chat = $of)", arrayOf(id))
        db.execSQL("DELETE FROM said WHERE chat = $of", arrayOf(id))
        db.execSQL("DELETE FROM chats WHERE id = ?", arrayOf(id))
    }

    /** [terms] are folded. Null when the index cannot answer. */
    fun find(terms: List<String>): Found? = use(null) { db ->
        Found(terms.map { term ->
            val words = wordsOf(term)
            // "10:30" are two words for SQLite, and a long word is cut: those rows are read to be sure.
            val exact = words.singleOrNull() == term && term.length <= LONGEST
            val columns = if (exact) "chats.id" else "chats.id, said.text"
            val chats = "JOIN chats ON chats.rowid = said.chat"
            val cursor = if (words.isEmpty()) db.rawQuery("SELECT $columns FROM said $chats", null)
            else db.rawQuery("SELECT ${if (exact) "DISTINCT " else ""}$columns FROM words JOIN said ON said.rowid = words.docid $chats WHERE words MATCH ?", arrayOf(query(words)))
            cursor.use { c -> buildSet { while (c.moveToNext()) if (exact || c.getString(0) !in this && term in FoldedText.fold(c.getString(1))) add(c.getString(0)) } }
        })
    }

    /** What was said in [id] with any of [terms] in it, in the order it was said. */
    fun said(id: String, terms: List<String>): List<Said> = use(emptyList()) { db ->
        val rows = LinkedHashMap<Long, Said>()
        terms.forEach { term ->
            val words = wordsOf(term)
            val here = "said.chat = (SELECT rowid FROM chats WHERE id = ?)"
            val cursor = if (words.isEmpty()) db.rawQuery("SELECT rowid, text, place FROM said WHERE $here LIMIT $MOST_ROWS", arrayOf(id))
            else db.rawQuery("SELECT said.rowid, text, place FROM words JOIN said ON said.rowid = words.docid WHERE words MATCH ? AND $here LIMIT $MOST_ROWS", arrayOf(query(words), id))
            cursor.use { c -> while (c.moveToNext()) read(c.getString(2))?.let { rows[c.getLong(0)] = Said(c.getString(1), it) } }
        }
        rows.toSortedMap().values.toList()
    }

    /** The conversations will be written down again. */
    @Synchronized fun clear() {
        runCatching { db?.close() }
        db = null
        SQLiteDatabase.deleteDatabase(file)
    }

    @Synchronized private fun <T> use(otherwise: T, block: (SQLiteDatabase) -> T): T = try {
        block(open())
    } catch (e: Exception) {
        // The text of an SQLite error can hold what was searched for.
        EzerLog.w(TAG, "the index is broken and starts over: ${e.javaClass.simpleName}")
        clear()
        otherwise
    }

    private fun open(): SQLiteDatabase {
        db?.takeIf { it.isOpen }?.let { return it }
        file.parentFile?.mkdirs()
        val opened = SQLiteDatabase.openOrCreateDatabase(file, null)
        if (opened.version != VERSION) {
            opened.inTransaction {
                listOf("words", "said", "chats").forEach { execSQL("DROP TABLE IF EXISTS $it") }
                execSQL("CREATE TABLE chats(rowid INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE, stamp TEXT NOT NULL)")
                execSQL("CREATE TABLE said(rowid INTEGER PRIMARY KEY, chat INTEGER NOT NULL, place TEXT NOT NULL, text TEXT NOT NULL)")
                execSQL("CREATE INDEX said_chat ON said(chat)")
                execSQL("CREATE VIRTUAL TABLE words USING fts4(parts, tokenize=simple)")
                version = VERSION
            }
        }
        return opened.also { db = it }
    }

    private inline fun SQLiteDatabase.inTransaction(block: SQLiteDatabase.() -> Unit) {
        beginTransaction()
        try { block(); setTransactionSuccessful() } finally { endTransaction() }
    }

    internal companion object {
        private const val TAG = "MessageIndex"
        private const val VERSION = 1

        /** Longer words are found by their first letters and then compared. */
        private const val LONGEST = 16
        private const val MOST_ROWS = 200
        private const val MOST_CHARS = 20_000

        fun wordsOf(folded: String): List<String> {
            val words = ArrayList<String>()
            var start = -1
            for (i in 0..folded.length) {
                val inWord = i < folded.length && (folded[i].isLetterOrDigit() || folded[i].isSurrogate() || Character.getType(folded[i]).toByte() in MARKS)
                if (inWord && start < 0) start = i
                if (!inWord && start >= 0) { words += folded.substring(start, i); start = -1 }
            }
            return words
        }

        /** The last letter alone is left out, except where one sign can be a word. */
        fun parts(text: String): String {
            val all = LinkedHashSet<String>()
            for (word in wordsOf(FoldedText.fold(text.take(MOST_CHARS)))) for (i in word.indices) {
                if (i > 0 && i == word.lastIndex && word[i] < '\u2E80') break
                if (word[i].isLowSurrogate()) continue
                all += word.substring(i, minOf(word.length, i + LONGEST))
            }
            return all.joinToString(" ")
        }

        private fun query(words: List<String>) = words.joinToString(" ") { it.take(LONGEST) + "*" }

        private val MARKS = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK)

        fun write(t: ChatTarget): String = when (t) {
            is ChatTarget.Message -> "m ${t.turnIndex} ${t.steerIndex ?: -1}"
            is ChatTarget.Reply -> "r ${t.turnIndex} ${t.steerIndex} ${if (t.interrupted) 1 else 0}"
            is ChatTarget.Status -> "s ${t.turnIndex}"
            is ChatTarget.Files -> "f ${t.turnIndex}"
            is ChatTarget.Call -> "c ${t.callId}"
        }

        fun read(place: String): ChatTarget? {
            if (place.startsWith("c ")) return ChatTarget.Call(place.substring(2))
            val n = place.split(' ').drop(1).map { it.toIntOrNull() ?: return null }
            return when (place.first()) {
                'm' -> ChatTarget.Message(n[0], n[1].takeIf { it >= 0 })
                'r' -> ChatTarget.Reply(n[0], n[1], interrupted = n[2] == 1)
                's' -> ChatTarget.Status(n[0])
                'f' -> ChatTarget.Files(n[0])
                else -> null
            }
        }
    }
}
