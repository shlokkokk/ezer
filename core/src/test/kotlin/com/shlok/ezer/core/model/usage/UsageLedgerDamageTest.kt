package com.shlok.ezer.core.model.usage

import com.shlok.ezer.core.model.Usage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UsageLedgerDamageTest {
    @get:Rule val tmp = TemporaryFolder()

    private var clock = 1_000 * UsageLedger.HOUR_MS
    private val file get() = File(tmp.root, "usage-v1.json")
    private fun ledger() = UsageLedger(file, now = { clock }, flushDelayMs = 60_000)
    private fun source(model: String) = UsageSource("p1", "Provider A", model, UsagePurpose.Main)
    private fun copies() = tmp.root.listFiles()!!.filter { it.name.startsWith("usage-v1.json.") }

    /** Three hours of usage, as saved. */
    private fun saved(): String {
        val l = ledger()
        repeat(3) { l.record(source("m$it"), Usage(100 + it, 10)); clock += UsageLedger.HOUR_MS }
        l.flush()
        return file.readText()
    }

    @Test fun aFileCutAnywhereKeepsItsCompleteRows() {
        val whole = saved()
        val rows = ledger().snapshot().rows
        for (end in 0 until whole.length) {
            file.writeText(whole.substring(0, end))
            val left = ledger().snapshot().rows
            assertTrue("cut at $end", rows.containsAll(left))
            if (end >= whole.length - 2) assertEquals("cut at $end", rows.toSet(), left.toSet())
        }
        file.writeText(whole.substring(0, whole.lastIndexOf('[') + 3))
        assertEquals(2, ledger().snapshot().rows.size)
        assertEquals(mapOf("p1" to "Provider A"), ledger().snapshot().providerNames)
    }

    @Test fun theDamagedFileIsKeptBeforeItIsReplaced() {
        val cut = saved().dropLast(3)
        file.writeText(cut)
        val l = ledger()
        assertTrue("reading alone changes nothing", copies().isEmpty())
        repeat(2) { l.record(source("new"), Usage(1, 1)); l.flush() }
        assertEquals(cut, copies().single().readText())
        assertEquals(l.snapshot().rows.toSet(), ledger().snapshot().rows.toSet())
        assertEquals(3, ledger().snapshot().rows.size)
    }

    @Test fun oneBrokenRowDoesNotCostTheOthers() {
        file.writeText(saved().replaceFirst("\"rows\":[", "\"rows\":[[1],[999,77,1,1,1,1,1],"))
        val l = ledger()
        assertEquals(3, l.snapshot().rows.size)
        l.record(source("new"), Usage(1, 1))
        l.flush()
        assertEquals(1, copies().size)
    }

    @Test fun aGoodFileIsNotCopied() {
        saved()
        val l = ledger()
        l.record(source("new"), Usage(1, 1))
        l.flush()
        assertTrue(copies().isEmpty())
    }
}
