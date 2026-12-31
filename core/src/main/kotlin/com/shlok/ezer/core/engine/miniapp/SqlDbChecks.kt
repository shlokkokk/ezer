package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import com.shlok.ezer.core.miniapp.SqlTimeout
import java.io.File

/** What the mini apps need from SQLite, to try out on a phone. Each check starts with an empty folder. */
object SqlDbChecks {
    class Failed(message: String) : AssertionError(message)

    private class Place(private val dir: File, private val opener: SqlOpener) {
        fun file(name: String) = dir.resolve(name)

        fun <T> db(name: String = "app.db", readOnly: Boolean = false, use: SqlDb.() -> T): T = opener.open(file(name), readOnly).use(use)
    }

    private fun same(expected: Any?, actual: Any?) { if (expected != actual) throw Failed("expected $expected but was $actual") }

    private fun failure(run: () -> Unit): Throwable? = try { run(); null } catch (e: Throwable) { e }

    private fun SqlDb.one(sql: String): Any? = query(sql).rows.single().single()

    private val CHECKS: Map<String, Place.() -> Unit> = linkedMapOf(
        "roundTripsTypes" to {
            db {
                exec("CREATE TABLE t (i INTEGER, r REAL, s TEXT, n TEXT, b BLOB)")
                same(1, exec("INSERT INTO t VALUES (?, ?, ?, ?, ?)", listOf(-7L, 0.25, "naïve 😀", null, byteArrayOf(0, 127, -1))))
                val found = query("SELECT i, r, s, n, b FROM t")
                same(listOf("i", "r", "s", "n", "b"), found.columns)
                same(1, found.total)
                same(listOf(-7L, 0.25, "naïve 😀", null), found.rows.single().take(4))
                same(listOf<Byte>(0, 127, -1), (found.rows.single()[4] as? ByteArray)?.toList())
            }
        },
        "txRollsBackOnThrow" to {
            db {
                exec("CREATE TABLE t (x INTEGER)")
                val stopped = failure { tx { exec("INSERT INTO t VALUES (1)"); tx { exec("INSERT INTO t VALUES (2)") }; throw IllegalStateException("stop") } }
                same("stop", stopped?.message)
                same(0L, one("SELECT count(*) FROM t"))
                same("kept", tx { exec("INSERT INTO t VALUES (3)"); "kept" })
                same(1L, one("SELECT count(*) FROM t"))
            }
        },
        "opensInWalWithForeignKeysOff" to { db { same("wal" to 0L, one("PRAGMA journal_mode") to one("PRAGMA foreign_keys")) } },
        "readOnlyRejectsWrites" to {
            db { exec("CREATE TABLE t (x INTEGER)"); exec("INSERT INTO t VALUES (1)") }
            db(readOnly = true) {
                same(1L, one("SELECT x FROM t"))
                if (failure { exec("INSERT INTO t VALUES (2)") } !is Exception) throw Failed("the read-only connection accepted a write")
            }
            db { same(1L, one("SELECT count(*) FROM t")) }
        },
        "maxRowsKeepsTotal" to {
            db {
                exec("CREATE TABLE t (x INTEGER)")
                tx { for (x in 1..90) exec("INSERT INTO t VALUES (?)", listOf(x)) }
                val found = query("SELECT x FROM t ORDER BY x", maxRows = 40)
                same(90, found.total)
                same((1L..40L).toList(), found.rows.map { it.single() })
            }
        },
        "timeoutThrowsSqlTimeout" to {
            db {
                val started = System.nanoTime()
                val stopped = failure { query("WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 1000000000) SELECT count(*) FROM n", timeoutMs = 200) }
                if (stopped !is SqlTimeout) throw Failed("expected SqlTimeout but was $stopped")
                val tookMs = (System.nanoTime() - started) / 1_000_000
                if (tookMs >= 1_500) throw Failed("took $tookMs ms")
                same(1L, one("SELECT 1"))
            }
        },
        "vacuumIntoCopies" to {
            db { exec("CREATE TABLE t (x TEXT)"); exec("INSERT INTO t VALUES ('copied')"); checkpoint(); vacuumInto(file("copy.db")) }
            db("copy.db", readOnly = true) { same("copied", one("SELECT x FROM t")) }
        },
        "vacuumAndPragmaRunThroughExec" to {
            db {
                exec("CREATE TABLE t (x TEXT)")
                for (x in listOf("a", "b")) exec("INSERT INTO t VALUES (?)", listOf(x))
                exec("DELETE FROM t WHERE x = 'a'")
                exec("VACUUM")
                exec("PRAGMA wal_checkpoint(TRUNCATE)")
                same("b", one("SELECT x FROM t"))
            }
        },
    )

    val names: List<String> get() = CHECKS.keys.toList()

    fun check(name: String, opener: SqlOpener, dir: File) { requireNotNull(CHECKS[name]) { "no check named $name" }(Place(dir, opener)) }

    /** What failed. [dir] is emptied before and after. */
    fun run(opener: SqlOpener, dir: File): List<String> = try {
        dir.deleteRecursively()
        names.mapNotNull { name -> failure { check(name, opener, dir.resolve(name).apply { mkdirs() }) }?.let { "$name: ${if (it is Failed) it.message else it}" } }
    } finally {
        dir.deleteRecursively()
    }
}
