package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.SqlOpener
import com.shlok.ezer.core.miniapp.SqlTimeout
import java.io.File

/** Smoke checks for a platform SqlOpener implementation. */
object SqlDbChecks {
    class Failed(message: String, cause: Throwable? = null) : Exception(message, cause)

    val names: List<String> = listOf(
        "crud_and_tx",
        "rollback_on_error",
        "timeout_and_readonly",
        "vacuum_and_checkpoint",
    )

    fun check(name: String, opener: SqlOpener, dir: File) {
        dir.mkdirs()
        val file = File(dir, "check_$name.db")
        val target = File(dir, "check_${name}_vac.db")
        file.delete()
        target.delete()
        try {
            when (name) {
                "crud_and_tx" -> {
                    opener.open(file, false).use { db ->
                        db.exec("CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT)")
                        db.tx { db.exec("INSERT INTO t (v) VALUES (?)", listOf("a")) }
                        val rows = db.query("SELECT v FROM t")
                        if (rows.rows.singleOrNull()?.singleOrNull() != "a") {
                            throw Failed("expected inserted row 'a'")
                        }
                    }
                }
                "rollback_on_error" -> {
                    opener.open(file, false).use { db ->
                        db.exec("CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT)")
                        runCatching {
                            db.tx {
                                db.exec("INSERT INTO t (v) VALUES (?)", listOf("gone"))
                                error("abort")
                            }
                        }
                        val count = db.query("SELECT count(*) FROM t").rows.first().first().toString().toInt()
                        if (count != 0) throw Failed("transaction did not roll back: count=$count")
                    }
                }
                "timeout_and_readonly" -> {
                    opener.open(file, false).use { db ->
                        db.exec("CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT)")
                        db.exec("INSERT INTO t (v) VALUES (?)", listOf("ok"))
                    }
                    opener.open(file, true).use { ro ->
                        val rows = ro.query("SELECT v FROM t", maxRows = 1, timeoutMs = 2_000L)
                        if (rows.rows.firstOrNull()?.firstOrNull() != "ok") {
                            throw Failed("read-only query failed")
                        }
                        runCatching { ro.exec("INSERT INTO t (v) VALUES (?)", listOf("nope")) }
                            .onSuccess { throw Failed("read-only db allowed write") }
                    }
                }
                "vacuum_and_checkpoint" -> {
                    opener.open(file, false).use { db ->
                        db.exec("CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT)")
                        db.exec("INSERT INTO t (v) VALUES (?)", listOf("snap"))
                        db.checkpoint()
                        db.vacuumInto(target)
                    }
                    if (!target.isFile || target.length() == 0L) throw Failed("vacuumInto produced no file")
                }
                else -> throw Failed("unknown check \"$name\"")
            }
        } catch (e: Failed) {
            throw e
        } catch (e: SqlTimeout) {
            throw Failed("check $name timed out", e)
        } catch (e: Exception) {
            throw Failed("check $name failed: ${e.message}", e)
        } finally {
            file.delete()
            target.delete()
        }
    }

    fun run(opener: SqlOpener, dir: File): List<String> {
        val failed = mutableListOf<String>()
        for (name in names) {
            try {
                check(name, opener, dir)
            } catch (e: Failed) {
                failed += "$name: ${e.message}"
            }
        }
        return failed
    }
}
