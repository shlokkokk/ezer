package com.shlok.ezer.core.miniapp

import org.sqlite.SQLiteConfig
import java.io.File
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.SQLException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class JdbcSqlDb(file: File, private val readOnly: Boolean) : SqlDb {
    private val lock = ReentrantLock()
    private var txDepth = 0
    private val conn: Connection = SQLiteConfig().apply { setReadOnly(readOnly) }.createConnection("jdbc:sqlite:${file.absolutePath}")

    init {
        conn.createStatement().use { st ->
            if (!readOnly) st.execute("PRAGMA journal_mode=WAL")
            st.execute("PRAGMA foreign_keys=OFF")
        }
    }

    override fun exec(sql: String, args: List<Any?>): Int = lock.withLock {
        prepare(sql, args).use { st -> if (st.execute()) 0 else st.updateCount.coerceAtLeast(0) }
    }

    override fun query(sql: String, args: List<Any?>, maxRows: Int, timeoutMs: Long?): SqlRows = lock.withLock {
        prepare(sql, args).use { st ->
            val fired = AtomicBoolean(false)
            timeoutMs?.let { st.queryTimeout = ((it + 999) / 1000).toInt().coerceAtLeast(1) }
            val timer = timeoutMs?.let { ms -> TIMER.schedule({ fired.set(true); st.cancel() }, ms, TimeUnit.MILLISECONDS) }
            try {
                st.executeQuery().use { rs ->
                    val meta = rs.metaData
                    val columns = (1..meta.columnCount).map { meta.getColumnLabel(it) }
                    val rows = mutableListOf<List<Any?>>()
                    var total = 0
                    while (rs.next()) {
                        if (total < maxRows) rows += columns.indices.map { normalize(rs.getObject(it + 1)) }
                        total++
                    }
                    SqlRows(columns, rows, total)
                }
            } catch (e: SQLException) {
                if (fired.get() || e is java.sql.SQLTimeoutException) throw SqlTimeout()
                throw e
            } finally {
                timer?.cancel(false)
            }
        }
    }

    override fun <T> tx(block: () -> T): T = lock.withLock {
        if (txDepth > 0) return block()
        conn.autoCommit = false
        txDepth++
        try {
            val result = block()
            conn.commit()
            result
        } catch (e: Throwable) {
            conn.rollback()
            throw e
        } finally {
            txDepth--
            conn.autoCommit = true
        }
    }

    override fun vacuumInto(target: File) {
        exec("VACUUM INTO ?", listOf(target.absolutePath))
    }

    override fun checkpoint() {
        lock.withLock { conn.createStatement().use { it.execute("PRAGMA wal_checkpoint(TRUNCATE)") } }
    }

    override fun close() = lock.withLock { conn.close() }

    private fun prepare(sql: String, args: List<Any?>): PreparedStatement = conn.prepareStatement(sql).apply {
        args.forEachIndexed { i, v ->
            when (v) {
                null -> setObject(i + 1, null)
                is Boolean -> setLong(i + 1, if (v) 1 else 0)
                is Int, is Short, is Byte -> setLong(i + 1, (v as Number).toLong())
                is Float -> setDouble(i + 1, v.toDouble())
                else -> setObject(i + 1, v)
            }
        }
    }

    
    private fun normalize(v: Any?): Any? = when (v) {
        null, is Long, is Double, is String, is ByteArray -> v
        is Int, is Short, is Byte -> (v as Number).toLong()
        is Float -> v.toDouble()
        else -> v.toString()
    }

    private companion object {
        
        val TIMER = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "jdbc-sql-timeout").apply { isDaemon = true } }
    }
}

object JdbcOpener : SqlOpener {
    override fun open(file: File, readOnly: Boolean): SqlDb = JdbcSqlDb(file, readOnly)
}
