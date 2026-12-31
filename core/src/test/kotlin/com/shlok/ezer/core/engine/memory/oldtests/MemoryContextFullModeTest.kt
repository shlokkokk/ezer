package com.shlok.ezer.core.engine.memory.oldtests

import com.shlok.ezer.core.engine.memory.*

import com.shlok.ezer.core.engine.model.TokenEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryContextFullModeTest {
    @Test fun fullGivesEveryActiveItem() {
        val items = (1..12).map { mem("Unrelated fact ${it}: the user goes hiking on weekends") }
        val block = MemoryContext.build(items, goal = "Order me some takeout", lastUserTurn = null, mode = MemoryContext.Mode.Full)
        assertEquals(items.map { it.id }.toSet(), block.usedIds.toSet())
        assertEquals(12, block.usedIds.size)
    }

    @Test fun autoGivesEveryItemWhenItFits() {
        val items = (1..30).map { mem("Fact ${it}") }
        val block = MemoryContext.build(items, goal = "Whatever", lastUserTurn = null, mode = MemoryContext.Mode.Auto)
        assertEquals(30, block.usedIds.size)
    }

    @Test fun autoFallsBackToRelevantWhenTooBig() {
        val filler = "가".repeat(120)
        val items = (1..120).map { mem("Item ${it}$filler", keywords = if (it <= 8) listOf("takeout") else emptyList()) }
        val block = MemoryContext.build(items, goal = "Order takeout", lastUserTurn = null, mode = MemoryContext.Mode.Auto)
        assertTrue(block.usedIds.size in 1..MemoryContext.MAX_RELEVANT)
        val message = block.message
        assertNotNull(message)
        assertTrue(TokenEstimate.of(message!!) <= MemoryContext.MAX_TOKENS)
    }

    @Test fun fullBudgetFollowsTheContextWindow() {
        assertEquals(MemoryContext.FULL_MAX_TOKENS, MemoryContext.fullBudget(null))
        assertEquals(MemoryContext.FULL_MAX_TOKENS, MemoryContext.fullBudget(32_000))
        assertEquals(16_000, MemoryContext.fullBudget(256_000))
        assertEquals(MemoryContext.FULL_CAP_TOKENS, MemoryContext.fullBudget(1_000_000))
        val filler = "가".repeat(120)
        val items = (1..120).map { mem("Item ${it}$filler") }
        val small = MemoryContext.build(items, goal = "Whatever", lastUserTurn = null, mode = MemoryContext.Mode.Auto, contextTokens = 64_000)
        val large = MemoryContext.build(items, goal = "Whatever", lastUserTurn = null, mode = MemoryContext.Mode.Auto, contextTokens = 1_000_000)
        assertTrue(small.usedIds.size < items.size)
        assertEquals(items.size, large.usedIds.size)
    }

    @Test fun fullDropsOldestFactsBeforePinned() {
        val filler = "가".repeat(120)
        val pinned = mem("Pinned home address is in Midtown$filler", pinned = true)
        val facts = (1..80).map { mem("Item ${it}$filler") }
        val block = MemoryContext.build(facts + pinned, goal = "Whatever", lastUserTurn = null, mode = MemoryContext.Mode.Full)
        assertTrue(pinned.id in block.usedIds)
        assertTrue(TokenEstimate.of(block.message!!) <= MemoryContext.FULL_MAX_TOKENS)
        assertTrue(block.usedIds.size < facts.size)
    }

    @Test fun pendingNeverInjected() {
        val pending = mem("Procedure not yet approved", kind = MemoryKind.procedure, status = MemoryStatus.pending)
        assertNull(MemoryContext.build(listOf(pending), "Whatever", null, mode = MemoryContext.Mode.Full).message)
    }

    @Test fun autoGivesEveryProcedureWhenItFits() {
        val procs = (1..6).map { mem("Procedure $it", kind = MemoryKind.procedure) }
        val block = MemoryContext.build(procs, "Whatever", null, mode = MemoryContext.Mode.Auto)
        assertEquals(procs.map { it.id }.toSet(), block.usedIds.toSet())
    }

    @Test fun fullKeepsProceduresCapped() {
        val procs = (1..6).map { mem("Procedure $it", kind = MemoryKind.procedure) }
        val block = MemoryContext.build(procs, "Whatever", null, mode = MemoryContext.Mode.Full)
        assertEquals(MemoryContext.MAX_PROCEDURES, block.usedIds.size)
    }
}
