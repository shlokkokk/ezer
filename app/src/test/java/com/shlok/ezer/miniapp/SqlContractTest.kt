package com.shlok.ezer.miniapp

import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.JdbcSqlDb
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.engine.miniapp.SqlDbChecks
import com.shlok.ezer.core.miniapp.SqlDbContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class SqlContractTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = JdbcSqlDb(file, readOnly)

    
    @Test fun selfTestRunPassesOnJdbcAndCleansUp() {
        val dir = tmp.root.resolve("selftest")
        assertEquals(emptyList<String>(), SqlDbChecks.run(JdbcOpener, dir))
        assertFalse(dir.exists())
    }
}
