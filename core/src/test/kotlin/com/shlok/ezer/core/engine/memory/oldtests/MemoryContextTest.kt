package com.shlok.ezer.core.engine.memory.oldtests

import com.shlok.ezer.core.engine.memory.*

import com.shlok.ezer.core.engine.model.TokenEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryContextTest {
    private fun numberedLines(message: String) = message.lines().filter { Regex("^\\d+\\. ").containsMatchIn(it) }

    @Test fun pinnedAlwaysIncluded() {
        val pinned = (1..6).map { mem("Pinned thing $it", pinned = true) }
        val block = MemoryContext.build(distractors(10) + pinned, goal = "Check tomorrow's weather", lastUserTurn = null)
        assertEquals(MemoryContext.MAX_PINNED, block.usedIds.size)
        assertTrue(block.usedIds.all { id -> pinned.any { it.id == id } })
    }

    @Test fun inferredMemoriesAreMarkedAsNotTheUsersWords() {
        val said = mem("User orders takeout without cilantro")
        val own = mem("The user is often around Midtown Road").let { it.copy(source = it.source.copy(type = MemoryContext.INFERRED)) }
        val lines = numberedLines(MemoryContext.build(listOf(said, own), goal = "Order some takeout", lastUserTurn = null, mode = MemoryContext.Mode.Full).message!!)
        assertTrue(lines.single { "Midtown Road" in it }.endsWith("the user did not say this)"))
        assertTrue(lines.single { "cilantro" in it }.endsWith("User orders takeout without cilantro"))
    }

    @Test fun pinnedPendingNotIncluded() {
        val p = mem("Pinned but unapproved procedure", kind = MemoryKind.procedure, status = MemoryStatus.pending, pinned = true)
        assertNull(MemoryContext.build(listOf(p), goal = "Whatever", lastUserTurn = null).message)
    }

    @Test fun relevantCappedAt8() {
        val relevant = (1..12).map { mem("Takeout habit ${it}", keywords = listOf("takeout")) }
        val block = MemoryContext.build(distractors(30) + relevant, goal = "Order some takeout", lastUserTurn = null)
        assertEquals(MemoryContext.MAX_RELEVANT, block.usedIds.size)
        assertTrue(block.usedIds.all { id -> relevant.any { it.id == id } })
    }

    @Test fun proceduresOnlyApprovedAndCappedAt3() {
        val approved = (1..5).map { mem("When you order takeout, first compare place ${it}", kind = MemoryKind.procedure) }
        val pending = mem("When you order takeout, grab coupons first", kind = MemoryKind.procedure, status = MemoryStatus.pending)
        val fact = mem("Takeout is delivered to the office front desk", keywords = listOf("takeout"))
        val block = MemoryContext.build(distractors(20) + approved + pending + fact, goal = "Order takeout", lastUserTurn = null)
        val msg = block.message!!
        assertFalse(msg.contains("grab coupons first"))
        assertEquals(MemoryContext.MAX_PROCEDURES, block.usedIds.count { id -> approved.any { it.id == id } })
        assertTrue(fact.id in block.usedIds)
        val procSection = msg.substringAfter("Ways of doing things the user approved (when they conflict with what the user says now, follow what they say now):")
        assertEquals(3, numberedLines(procSection).size)
        assertTrue(numberedLines(procSection).all { it.contains("first compare") })
        assertFalse(msg.substringBefore("Ways of doing things the user approved").contains("first compare"))
    }

    @Test fun pinnedProceduresCountTowardCap() {
        val pinnedProcs = (1..2).map { mem("Pinned procedure $it", kind = MemoryKind.procedure, pinned = true) }
        val approved = (1..3).map { mem("When you order takeout, first compare place ${it}", kind = MemoryKind.procedure) }
        val block = MemoryContext.build(distractors(20) + pinnedProcs + approved, goal = "Order takeout", lastUserTurn = null)
        assertTrue(pinnedProcs.all { it.id in block.usedIds })
        assertEquals(1, block.usedIds.count { id -> approved.any { it.id == id } })
    }

    @Test fun budgetRespected() {
        val filler = "가".repeat(180)
        val relevant = (1..8).map { mem("Takeout $it$filler", keywords = listOf("takeout")) }
        val pinned = (1..4).map { mem("Pinned $it$filler", pinned = true) }
        val block = MemoryContext.build(distractors(20) + relevant + pinned, goal = "Order takeout", lastUserTurn = null)
        val msg = block.message!!
        assertTrue(TokenEstimate.of(msg) <= MemoryContext.MAX_TOKENS)
        assertTrue(pinned.all { it.id in block.usedIds })
        assertTrue(block.usedIds.size in 5..6)
    }

    @Test fun budgetDropsLowestScoreFirst() {
        val filler = "가".repeat(185)
        val strong = (1..3).map { mem("Takeout without cilantro $it$filler") }
        val weak = (1..5).map { mem("Takeout $it$filler", keywords = listOf("takeout")) }
        val block = MemoryContext.build(distractors(20) + weak + strong, goal = "Takeout without cilantro", lastUserTurn = null)
        assertTrue(TokenEstimate.of(block.message!!) <= MemoryContext.MAX_TOKENS)
        assertTrue(strong.all { it.id in block.usedIds })
        assertTrue(block.usedIds.size < 8)
    }

    @Test fun singleMemoryOneSharedTermUsed() {
        val only = mem("The user likes coffee on weekends", keywords = listOf("coffee"))
        assertEquals(listOf(only.id), MemoryContext.build(listOf(only), goal = "Buy a coffee", lastUserTurn = null).usedIds)
    }

    @Test fun belowMinScoreDropped() {
        val same = (1..60).map { mem("Takeout order ${it}", keywords = listOf("takeout")) }
        assertTrue(MemoryIndex(same).search("takeout", 1).single().second < MemoryContext.MIN_SCORE)
        val block = MemoryContext.build(same, goal = "takeout", lastUserTurn = null)
        assertNull(block.message)
        assertTrue(block.usedIds.isEmpty())
    }

    @Test fun lastUserTurnJoinsQuery() {
        val target = mem("The user's friend is saved as Buddy in WhatsApp", keywords = listOf("Max", "WhatsApp"))
        val block = MemoryContext.build(distractors(10) + target, goal = "Send it over", lastUserTurn = "Send the photo to Max")
        assertEquals(listOf(target.id), block.usedIds)
    }

    @Test fun headerSaysCurrentRequestWins() {
        val block = MemoryContext.build(distractors(10) + mem("Takeout without cilantro"), goal = "Order takeout, extra cilantro this time", lastUserTurn = null)
        assertTrue(block.message!!.startsWith("Memories about the user (things the user told you; may be out of date; when they conflict with what the user says now, follow what they say now):"))
    }

    @Test fun proceduresOnlyBlockAlsoSaysCurrentRequestWins() {
        val block = MemoryContext.build(
            distractors(10) + mem("When you order takeout, compare prices first", kind = MemoryKind.procedure), goal = "Order takeout", lastUserTurn = null,
        )
        assertTrue(block.message!!.startsWith("Ways of doing things the user approved (when they conflict with what the user says now, follow what they say now):"))
    }

    @Test fun emptyGivesNull() {
        assertEquals(MemoryBlock(null, emptyList()), MemoryContext.build(emptyList(), goal = "Order takeout", lastUserTurn = null))
        assertNull(MemoryContext.build(distractors(10), goal = "Order takeout", lastUserTurn = null).message)
    }

    @Test fun usedIdsMatchListed() {
        val items = distractors(20) + listOf(
            mem("Takeout without cilantro", keywords = listOf("takeout")), mem("Takeout is delivered to the office front desk", keywords = listOf("takeout")),
            mem("Pinned home address is in Midtown", pinned = true),
            mem("When you order takeout, compare prices first", kind = MemoryKind.procedure),
        )
        val block = MemoryContext.build(items, goal = "Order takeout", lastUserTurn = null)
        val msg = block.message!!
        val listed = numberedLines(msg).map { it.substringAfter(". ") }
        val byId = items.associateBy { it.id }
        assertEquals(listed, block.usedIds.map { byId.getValue(it).content })
        assertEquals(4, block.usedIds.size)
    }
}
