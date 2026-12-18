package com.shlok.ezer.core.miniapp

import java.io.File

class JdbcSqlDbTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = JdbcOpener.open(file, readOnly)
}
