package com.shlok.ezer.core.engine.memory.oldtests

import com.shlok.ezer.core.engine.memory.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryStoreTest {
    private class FakePersistence(var stored: List<MemoryItem> = emptyList()) : MemoryPersistence {
        var saves = 0
        var failNext = false
        override fun load() = stored
        override fun save(items: List<MemoryItem>) {
            if (failNext) { failNext = false; throw java.io.IOException("disk full") }
            saves++; stored = items
        }
    }

    private var now = 1_000L
    private var seq = 0
    private fun store(p: FakePersistence = FakePersistence(), limit: Int = 500) =
        MemoryStore(p, clock = { now }, ids = { "id${++seq}" }, limit = limit)

    private val said = MemorySource(type = "user_said", quote = "Takeout without cilantro", conversationId = "c1", atMs = 1L)

    private fun rejectCode(r: Result<*>) = (r.exceptionOrNull() as MemoryRejected).code

    
    @Test fun everyKindIsActiveAndOldPendingLoadsActive() {
        val p = FakePersistence()
        val s = store(p)
        assertEquals(MemoryStatus.active, s.add(MemoryKind.fact, "The user's friend is saved as Buddy", listOf("Max"), said).getOrThrow().item.status)
        assertEquals(MemoryStatus.active, s.add(MemoryKind.preference, "Takeout without cilantro", listOf("takeout"), said).getOrThrow().item.status)
        assertEquals(MemoryStatus.active, s.add(MemoryKind.procedure, "compare prices before ordering takeout", listOf("takeout"), said).getOrThrow().item.status)
        p.stored = p.stored.map { if (it.kind == MemoryKind.procedure) it.copy(status = MemoryStatus.pending) else it }
        assertTrue(store(p).items.value.all { it.status == MemoryStatus.active })
    }

    @Test fun limitEnforced() {
        val s = store(limit = 2)
        s.add(MemoryKind.fact, "One", emptyList(), said).getOrThrow()
        s.add(MemoryKind.procedure, "Two", emptyList(), said).getOrThrow()
        assertEquals("memory_full", rejectCode(s.add(MemoryKind.fact, "x", emptyList(), said)))
        assertEquals(2, s.items.value.size)
    }

    @Test fun contentLengthEnforced() {
        val s = store()
        assertEquals("too_long", rejectCode(s.add(MemoryKind.fact, "   ", emptyList(), said)))
        assertEquals("too_long", rejectCode(s.add(MemoryKind.fact, "w".repeat(201), emptyList(), said)))
        assertTrue(s.add(MemoryKind.fact, "w".repeat(200), emptyList(), said).isSuccess)
        val id = s.items.value.single().id
        assertEquals("too_long", rejectCode(s.update(id, "w".repeat(201), null, null)))
    }

    @Test fun sensitiveRejected() {
        val s = store()
        assertEquals("sensitive", rejectCode(s.add(MemoryKind.fact, "Payment password is 123456", emptyList(), said)))
        assertEquals("sensitive", rejectCode(s.add(MemoryKind.fact, "The user likes light food", listOf("Verification code 8842"), said)))
        assertTrue(s.items.value.isEmpty())
        assertTrue(s.add(MemoryKind.fact, "The user's home wifi password is abc12345", emptyList(), said, userAsked = true).isSuccess)
    }

    @Test fun updateKeepsBeforeAndUndoRestores() {
        val s = store()
        val added = s.add(MemoryKind.preference, "Takeout without cilantro", listOf("takeout"), said).getOrThrow()
        now = 2_000L
        val upd = s.update(added.item.id, "Takeout without cilantro or scallions", null, null).getOrThrow()
        assertEquals(added.item, upd.before)
        assertEquals("Takeout without cilantro or scallions", upd.item.content)
        assertEquals("Takeout without cilantro", upd.item.replaces)
        assertEquals(listOf("takeout"), upd.item.keywords)
        assertEquals(2_000L, upd.item.updatedAt)
        assertTrue(s.undo(upd.undoToken))
        assertEquals(listOf(added.item), s.items.value)
        assertFalse(s.undo(upd.undoToken))
        assertEquals("not_found", rejectCode(s.update("nope", "x", null, null)))
    }

    @Test fun forgetThenUndoRestores() {
        val s = store()
        val added = s.add(MemoryKind.fact, "The user lives in Brooklyn", emptyList(), said).getOrThrow()
        val f = s.forget(added.item.id).getOrThrow()
        assertEquals(added.item, f.before)
        assertTrue(s.items.value.isEmpty())
        assertTrue(s.undo(f.undoToken))
        assertEquals(listOf(added.item), s.items.value)
        assertEquals("not_found", rejectCode(s.forget("nope")))
    }

    @Test fun addThenUndoRemoves() {
        val s = store()
        val added = s.add(MemoryKind.fact, "The user lives in Brooklyn", emptyList(), said).getOrThrow()
        assertTrue(s.undo(added.undoToken))
        assertTrue(s.items.value.isEmpty())
        assertFalse(s.undo("unknown"))
    }

    @Test fun undoTokensKeepOnlyLatest50() {
        val s = store()
        val tokens = (1..51).map { s.add(MemoryKind.fact, "Fact $it", emptyList(), said).getOrThrow().undoToken }
        assertFalse(s.undo(tokens.first()))
        assertTrue(s.undo(tokens.last()))
    }

    
    @Test fun updatedProcedureStaysActive() {
        val s = store()
        val added = s.add(MemoryKind.procedure, "compare prices before ordering takeout", emptyList(), said).getOrThrow()
        val auto = MemorySource(type = "auto", quote = "Also check coupons when ordering takeout", conversationId = "c1", atMs = 2L)
        val updated = s.update(added.item.id, "compare prices before ordering takeout", listOf("coupons"), auto).getOrThrow()
        assertEquals(MemoryStatus.active, updated.item.status)
        assertNull(updated.item.replaces)
        assertEquals(listOf("coupons"), updated.item.keywords)
    }

    @Test fun markUsedCountsAndTimestamps() {
        val s = store()
        val a = s.add(MemoryKind.fact, "A", emptyList(), said).getOrThrow().item
        val b = s.add(MemoryKind.fact, "B", emptyList(), said).getOrThrow().item
        now = 5_000L
        s.markUsed(listOf(a.id))
        s.markUsed(listOf(a.id))
        val byId = s.items.value.associateBy { it.id }
        assertEquals(2, byId.getValue(a.id).useCount)
        assertEquals(5_000L, byId.getValue(a.id).lastUsedAt)
        assertEquals(0, byId.getValue(b.id).useCount)
        assertNull(byId.getValue(b.id).lastUsedAt)
    }

    @Test fun everyChangePersists() {
        val p = FakePersistence()
        val s = store(p)
        val a = s.add(MemoryKind.procedure, "Procedure", emptyList(), said).getOrThrow()
        assertEquals(1, p.saves)
        s.update(a.item.id, "New procedure", listOf("k"), null).getOrThrow(); assertEquals(2, p.saves)
        s.setPinned(a.item.id, true); assertEquals(3, p.saves)
        s.markUsed(listOf(a.item.id)); assertEquals(4, p.saves)
        val f = s.forget(a.item.id).getOrThrow(); assertEquals(5, p.saves)
        s.undo(f.undoToken); assertEquals(6, p.saves)
        s.clearAll(); assertEquals(7, p.saves)
        assertEquals(s.items.value, p.stored)
        s.add(MemoryKind.fact, "", emptyList(), said)
        assertEquals(7, p.saves)
        val p2 = FakePersistence()
        val s1 = store(p2)
        s1.add(MemoryKind.fact, "A", emptyList(), said)
        assertEquals(p2.stored, store(p2).items.value)
    }

    @Test fun clearAllEmpties() {
        val s = store()
        val a = s.add(MemoryKind.fact, "A", emptyList(), said).getOrThrow()
        s.clearAll()
        assertTrue(s.items.value.isEmpty())
        assertFalse(s.undo(a.undoToken))
    }

    @Test fun updateUndoRefusedAfterLaterChange() {
        val s = store()
        val a = s.add(MemoryKind.fact, "A", emptyList(), said).getOrThrow()
        val first = s.update(a.item.id, "B", null, null).getOrThrow()
        val second = s.update(a.item.id, "C", null, null).getOrThrow()
        assertFalse(s.undo(first.undoToken))
        assertEquals("C", s.items.value.single().content)
        assertTrue(s.undo(second.undoToken))
        assertEquals("B", s.items.value.single().content)
        val third = s.update(a.item.id, "D", null, null).getOrThrow()
        s.forget(a.item.id).getOrThrow()
        assertFalse(s.undo(third.undoToken))
        assertTrue(s.items.value.isEmpty())
    }

    
    @Test fun addUndoRefusedAfterLaterChange() {
        val s = store()
        val a = s.add(MemoryKind.fact, "A", emptyList(), said).getOrThrow()
        s.update(a.item.id, "B", null, null).getOrThrow()
        assertFalse(s.undo(a.undoToken))
        assertEquals("B", s.items.value.single().content)
    }

    @Test fun updateUndoKeepsUsageAndPin() {
        val s = store()
        val a = s.add(MemoryKind.fact, "A", emptyList(), said).getOrThrow()
        val upd = s.update(a.item.id, "B", null, null).getOrThrow()
        now = 9_000L
        s.markUsed(listOf(a.item.id))
        s.setPinned(a.item.id, true)
        assertTrue(s.undo(upd.undoToken))
        val cur = s.items.value.single()
        assertEquals("A", cur.content)
        assertEquals(1, cur.useCount)
        assertEquals(9_000L, cur.lastUsedAt)
        assertTrue(cur.pinned)
    }

    @Test fun unreadableFileNeverOverwrittenAndRetried() {
        var failures = 2
        val p = object : MemoryPersistence {
            var stored = listOf(MemoryItem("old", MemoryKind.fact, "Existing memory", emptyList(), said, MemoryStatus.active, createdAt = 0, updatedAt = 0))
            var saves = 0
            override fun load(): List<MemoryItem> { if (failures-- > 0) throw java.security.KeyStoreException("busy"); return stored }
            override fun save(items: List<MemoryItem>) { saves++; stored = items }
        }
        val s = MemoryStore(p, clock = { now }, ids = { "id${++seq}" })
        assertFalse(s.available)
        assertTrue(s.items.value.isEmpty())
        assertEquals("unavailable", rejectCode(s.add(MemoryKind.fact, "New", emptyList(), said)))
        assertEquals(0, p.saves)
        s.markUsed(listOf("old"))
        assertEquals(0, p.saves)
        assertTrue(s.add(MemoryKind.fact, "New", emptyList(), said).isSuccess)
        assertTrue(s.available)
        assertEquals(listOf("Existing memory", "New"), p.stored.map { it.content })
    }

    @Test fun contentWhitespaceCollapsed() {
        val s = store()
        val a = s.add(MemoryKind.fact, "  User lives in\nBrooklyn   Midtown ", listOf(" home  address "), said).getOrThrow()
        assertEquals("User lives in Brooklyn Midtown", a.item.content)
        assertEquals(listOf("home address"), a.item.keywords)
        assertEquals("User lives in Midtown", s.update(a.item.id, "User lives in\t\tMidtown", null, null).getOrThrow().item.content)
    }

    
    @Test fun storedLengthCountsWhatGetsSaved() {
        assertEquals(0, MemoryStore.storedLength("   "))
        assertEquals("User lives in Brooklyn Midtown".length, MemoryStore.storedLength("  User lives in\nBrooklyn   Midtown "))
        assertEquals(200, MemoryStore.storedLength("  " + "w".repeat(200) + "  \n"))
        assertEquals(201, MemoryStore.storedLength("w".repeat(201)))
        val s = store()
        assertTrue(s.add(MemoryKind.fact, "  " + "w".repeat(200) + "  \n", emptyList(), said).isSuccess)
        assertEquals("too_long", rejectCode(s.add(MemoryKind.fact, "w".repeat(201), emptyList(), said)))
    }

    @Test fun replacesNotSetWhenContentUnchanged() {
        val s = store()
        val a = s.add(MemoryKind.fact, "The user lives in Brooklyn", emptyList(), said).getOrThrow()
        assertNull(s.update(a.item.id, "The user lives in Brooklyn", listOf("address"), null).getOrThrow().item.replaces)
        val moved = s.update(a.item.id, "The user lives in Midtown", null, null).getOrThrow().item
        assertEquals("The user lives in Brooklyn", moved.replaces)
        assertEquals("The user lives in Brooklyn", s.update(a.item.id, "The user lives in Midtown", listOf("home"), null).getOrThrow().item.replaces)
    }

    @Test fun undoTokenKeptWhenPersistFails() {
        val p = FakePersistence()
        val s = store(p)
        val a = s.add(MemoryKind.fact, "A", emptyList(), said).getOrThrow()
        p.failNext = true
        assertTrue(runCatching { s.undo(a.undoToken) }.isFailure)
        assertEquals(1, s.items.value.size)
        assertTrue(s.undo(a.undoToken))
        assertTrue(s.items.value.isEmpty())
    }

    @Test fun duplicateIdsNeverAddUpdateOrDelete() {
        val first = MemoryItem("same", MemoryKind.fact, "A", emptyList(), said, MemoryStatus.active, createdAt = 0, updatedAt = 0)
        val second = first.copy(content = "B")
        val p = FakePersistence(listOf(first, second))
        val s = MemoryStore(p, clock = { now }, ids = { "same" })
        assertEquals("duplicate_id", rejectCode(s.add(MemoryKind.fact, "C", emptyList(), said)))
        assertEquals("duplicate_id", rejectCode(s.update("same", "Revised", null, said)))
        assertEquals("duplicate_id", rejectCode(s.forget("same")))
        assertEquals(listOf("A", "B"), s.items.value.map { it.content })
        assertEquals(0, p.saves)
    }
}
