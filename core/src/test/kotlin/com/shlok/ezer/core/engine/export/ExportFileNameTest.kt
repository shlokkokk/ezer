package com.shlok.ezer.core.engine.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportFileNameTest {
    @Test fun windowsCanUnpackEveryName() {
        val names = mapOf(
            "a:b*c?.txt" to "a_b_c_.txt",
            "\"x\" <y>|z.txt" to "_x_ _y_z.txt",
            "***.pdf" to "_.pdf",
            "***" to "_",
            "a.txt." to "a.txt",
            "a.txt . ." to "a.txt",
            "CON" to "_CON",
            "con.txt" to "_con.txt",
            "Lpt1.tar.gz" to "_Lpt1.tar.gz",
            "COM\u00B9" to "_COM\u00B9",
            "nul .txt" to "_nul .txt",
        )
        for ((from, to) in names) assertEquals(from, to, ExportNames.safeFileName(from))
        for (kept in listOf("console.txt", "COM10.txt", "report (2).pdf", "R&D #1 100%.txt", "résumé.pdf", "a.b.c")) assertEquals(kept, ExportNames.safeFileName(kept))
        assertEquals("_CON", ExportNames.folder("CON", "chat"))
    }

    @Test fun aCutNameDoesNotEndInADot() {
        val cut = ExportNames.safeFileName("v".repeat(ExportNames.MAX_NAME - 1) + ". and a long sentence that is no ending")
        assertFalse(cut, cut.endsWith('.') || cut.endsWith(' '))
    }

    @Test fun namesThatDifferOnlyInCaseGetANumber() {
        val used = mutableSetOf<String>()
        assertEquals(listOf("A.txt", "a (2).txt", "A (3).txt", "b.txt"), listOf("A.txt", "a.txt", "A.TXT".replace("TXT", "txt"), "b.txt").map { ExportNames.unique(it, used) })
        assertTrue("A.txt" in used)
    }
}
