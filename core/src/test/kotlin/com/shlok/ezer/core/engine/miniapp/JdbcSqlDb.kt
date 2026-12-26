package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import com.shlok.ezer.core.miniapp.SqlRows
import com.shlok.ezer.core.miniapp.SqlTimeout
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.SQLException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal class JdbcSqlDb(file: File, readOnly: Boolean) : SqlDb {
    private val conn: Connection = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}")
    private var txDepth = 0

    init {
        conn.createStatement().use { st ->
            st.execute("PRAGMA busy_timeout=5000")
            if (readOnly) {
                st.execute("PRAGMA query_only=ON")
            } else {
                st.execute("PRAGMA journal_mode=WAL")
            }
        }
    }

    override fun exec(sql: String, args: List<Any?>): Int {
        conn.prepareStatement(sql).use { ps ->
            bind(ps, args)
            return ps.executeUpdate()
        }
    }

    override fun query(sql: String, args: List<Any?>, maxRows: Int, timeoutMs: Long?): SqlRows {
        conn.prepareStatement(sql).use { ps ->
            bind(ps, args)
            val timer = if (timeoutMs != null) {
                val exec = Executors.newSingleThreadScheduledExecutor()
                val future = exec.schedule({ runCatching { ps.cancel() } }, timeoutMs, TimeUnit.MILLISECONDS)
                exec to future
            } else {
                null
            }
            try {
                ps.executeQuery().use { rs ->
                    val meta = rs.metaData
                    val cols = (1..meta.columnCount).map { meta.getColumnLabel(it) }
                    val rows = mutableListOf<List<Any?>>()
                    var total = 0
                    while (rs.next()) {
                        total++
                        if (rows.size < maxRows) {
                            rows += (1..meta.columnCount).map { idx ->
                                val obj = rs.getObject(idx)
                                when (obj) {
                                    is Int -> obj.toLong()
                                    else -> obj
                                }
                            }
                        }
                    }
                    return SqlRows(cols, rows, total)
                }
            } catch (e: SQLException) {
                if (e.message?.contains("interrupted", ignoreCase = true) == true) {
                    throw SqlTimeout()
                }
                throw e
            } finally {
                timer?.second?.cancel(false)
                timer?.first?.shutdownNow()
            }
        }
    }

    override fun <T> tx(block: () -> T): T {
        val outer = txDepth == 0
        if (outer) conn.autoCommit = false
        txDepth++
        try {
            val result = block()
            if (outer) conn.commit()
            return result
        } catch (e: Throwable) {
            if (outer) runCatching { conn.rollback() }
            throw e
        } finally {
            txDepth--
            if (outer) conn.autoCommit = true
        }
    }

    override fun vacuumInto(target: File) {
        target.parentFile?.mkdirs()
        if (target.exists()) target.delete()
        val escaped = target.absolutePath.replace("'", "''")
        conn.createStatement().use { it.execute("VACUUM INTO '$escaped'") }
    }

    override fun checkpoint() {
        conn.createStatement().use { it.execute("PRAGMA wal_checkpoint(TRUNCATE)") }
    }

    override fun close() {
        runCatching { conn.close() }
    }

    private fun bind(ps: PreparedStatement, args: List<Any?>) {
        args.forEachIndexed { idx, v ->
            val p = idx + 1
            when (v) {
                null -> ps.setObject(p, null)
                is Long -> ps.setLong(p, v)
                is Int -> ps.setLong(p, v.toLong())
                is Double -> ps.setDouble(p, v)
                is Float -> ps.setDouble(p, v.toDouble())
                is Boolean -> ps.setLong(p, if (v) 1L else 0L)
                is String -> ps.setString(p, v)
                is ByteArray -> ps.setBytes(p, v)
                else -> ps.setString(p, v.toString())
            }
        }
    }
}

internal val jdbcOpener = SqlOpener { file, readOnly -> JdbcSqlDb(file, readOnly) }
