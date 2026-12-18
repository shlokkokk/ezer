package com.shlok.ezer.core.miniapp

import java.io.Closeable
import java.io.File

interface SqlDb : Closeable {
    
    fun exec(sql: String, args: List<Any?> = emptyList()): Int

    
    fun query(sql: String, args: List<Any?> = emptyList(), maxRows: Int = Int.MAX_VALUE, timeoutMs: Long? = null): SqlRows

    
    fun <T> tx(block: () -> T): T

    
    fun vacuumInto(target: File)

    
    fun checkpoint()
}

data class SqlRows(val columns: List<String>, val rows: List<List<Any?>>, val total: Int)

class SqlTimeout : Exception()

fun interface SqlOpener {
    fun open(file: File, readOnly: Boolean): SqlDb
}
