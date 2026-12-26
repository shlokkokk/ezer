package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.run.record.RunEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MemoryUnitTest {

    @Test
    fun `bug 2 memory store clearAll does not mark available when save fails`() {
        var shouldFailLoad = true
        var shouldFailSave = true
        val persistence = object : MemoryPersistence {
            override fun load(): List<MemoryItem> {
                if (shouldFailLoad) throw RuntimeException("disk read error")
                return emptyList()
            }
            override fun save(items: List<MemoryItem>) {
                if (shouldFailSave) throw RuntimeException("disk write error")
            }
        }
        var seq = 0
        val store = MemoryStore(persistence, clock = { 1L }, ids = { "m-${++seq}" })
        assertFalse(store.available)
        try {
            store.clearAll()
            fail("Expected save failure")
        } catch (_: RuntimeException) {
            // expected
        }
        assertFalse("clearAll must not set loaded=true when save throws", store.available)

        shouldFailSave = false
        shouldFailLoad = false
        store.clearAll()
        assertTrue(store.available)
    }

    @Test
    fun `bug 2 task memory store clearAll does not mark available when save fails`() {
        var shouldFailSave = true
        val persistence = object : TaskMemoryPersistence {
            override fun load(): List<TaskMemory> = throw RuntimeException("disk read error")
            override fun save(items: List<TaskMemory>) {
                if (shouldFailSave) throw RuntimeException("disk write error")
            }
        }
        var seq = 0
        val store = TaskMemoryStore(persistence, clock = { 1L }, ids = { "t-${++seq}" })
        assertFalse(store.available)
        try {
            store.clearAll()
            fail("Expected save failure")
        } catch (_: RuntimeException) {
            // expected
        }
        assertFalse("clearAll must not set loaded=true when save throws", store.available)

        shouldFailSave = false
        store.clearAll()
        assertTrue(store.available)
    }

    @Test
    fun `bug 6 all 11 confirmation languages are preserved`() {
        assertEquals(
            listOf("en", "ja", "ko", "ru", "es", "pt", "tr", "ar", "fa", "vi", "id"),
            MemoryConfirmations.languages,
        )
        assertTrue(MemoryConfirmations.confirms("yes"))
        assertTrue(MemoryConfirmations.confirms("はい"))
        assertTrue(MemoryConfirmations.confirms("네"))
        assertTrue(MemoryConfirmations.confirms("да"))
        assertTrue(MemoryConfirmations.confirms("sí"))
        assertTrue(MemoryConfirmations.confirms("sim"))
        assertTrue(MemoryConfirmations.confirms("evet"))
        assertTrue(MemoryConfirmations.confirms("نعم"))
        assertTrue(MemoryConfirmations.confirms("بله"))
        assertTrue(MemoryConfirmations.confirms("vâng"))
        assertTrue(MemoryConfirmations.confirms("iya"))
    }

    @Test
    fun `suspected 8 profile replace with identical text creates no new version`() {
        var data = emptyList<ProfileEntry>()
        val backend = object : ProfileBackend {
            override fun read(): List<ProfileEntry> = data
            override fun write(entries: List<ProfileEntry>) {
                data = entries
            }
        }
        var seq = 0
        val store = ProfileStore(backend, clock = { 10L }, ids = { "p-${++seq}" })
        val added = store.add("Lives in Pune.") as ProfileChange.Applied
        val replaced = store.replace("Pune", "Pune") as ProfileChange.Applied
        assertEquals(added.entry, replaced.entry)
        assertEquals(1, store.snapshot().size)
        assertEquals(ProfileStatus.active, store.snapshot().single().status)
    }

    @Test
    fun `memory store migrates pending, updates, undoes, pins, and marks used`() {
        val seed = MemoryItem(
            id = "old",
            kind = MemoryKind.fact,
            content = "Likes tea",
            keywords = listOf("tea"),
            source = MemorySource("chat", "Likes tea", null, 1L, null),
            status = MemoryStatus.pending,
            createdAt = 1L,
            updatedAt = 1L,
        )
        var saved = listOf(seed)
        val persistence = object : MemoryPersistence {
            override fun load(): List<MemoryItem> = saved
            override fun save(items: List<MemoryItem>) {
                saved = items
            }
        }
        var now = 10L
        var seq = 0
        val store = MemoryStore(persistence, clock = { now }, ids = { "u-${++seq}" })
        assertEquals(MemoryStatus.active, store.items.value.single().status)

        now = 20L
        val updated = store.update("old", "Likes green tea", null, MemorySource("chat", null, null, 20L, null)).getOrThrow()
        assertEquals("Likes tea", updated.item.replaces)
        store.setPinned("old", true)
        store.markUsed(listOf("old"))
        assertTrue(store.undo(updated.undoToken))
        val afterUndo = store.items.value.single()
        assertEquals("Likes tea", afterUndo.content)
        assertTrue(afterUndo.pinned)
        assertEquals(1, afterUndo.useCount)
    }

    @Test
    fun `task memory recorder and index work end to end`() {
        val events = listOf(
            RunEvent.Activity(atMs = 1L, step = 1, kind = "tap", label = "Open Notes", target = "com.example.notes"),
            RunEvent.Observed(atMs = 2L, step = 1, text = "Notes home screen"),
            RunEvent.OutcomeJudged(atMs = 3L, outcome = "done", reason = "Saved note"),
        )
        val recorded = TaskMemoryRecorder.record("Save a note", events, now = 50L, id = "tm-1")
        assertNotNull(recorded)
        assertEquals("Done: Saved note", recorded!!.conclusion)
        assertEquals(listOf("com.example.notes"), recorded.apps)

        val index = TaskMemoryIndex(listOf(recorded))
        val hits = index.search("note", "com.example.notes", 10L, 5)
        assertEquals(1, hits.size)
        assertNull(TaskMemoryRecorder.record("Empty", emptyList(), now = 50L, id = "tm-2"))
    }

    @Test
    fun `memory context respects budget modes`() {
        val items = (1..10).map { i ->
            MemoryItem(
                id = "m$i",
                kind = MemoryKind.fact,
                content = "Fact $i about coffee preference",
                keywords = listOf("coffee", "fact$i"),
                source = MemorySource("chat", null, null, i.toLong(), null),
                status = MemoryStatus.active,
                pinned = i == 1,
                createdAt = i.toLong(),
                updatedAt = i.toLong(),
            )
        }
        val rel = MemoryContext.build(items, "coffee", "", mode = MemoryContext.Mode.Relevant)
        assertNotNull(rel.message)
        assertTrue("m1" in rel.usedIds)
        val auto = MemoryContext.build(items, "coffee", "", mode = MemoryContext.Mode.Auto, contextTokens = 128_000)
        assertEquals(10, auto.usedIds.size)
    }

    @Test
    fun `memory store reloadIfNeeded stays unavailable when migration save fails`() {
        val pending = MemoryItem(
            id = "p1",
            kind = MemoryKind.fact,
            content = "Pending fact",
            keywords = listOf("fact"),
            source = MemorySource("chat", "Pending fact", null, 1L, null),
            status = MemoryStatus.pending,
            createdAt = 1L,
            updatedAt = 1L,
        )
        val persistence = object : MemoryPersistence {
            override fun load(): List<MemoryItem> = listOf(pending)
            override fun save(items: List<MemoryItem>) {
                throw RuntimeException("migration write failed")
            }
        }
        var seq = 0
        val store = MemoryStore(persistence, clock = { 1L }, ids = { "id-${++seq}" })
        assertFalse(store.available)
        assertTrue(store.items.value.isEmpty())
    }

    @Test
    fun `memory store checks not_found before consuming id and detects duplicate_id`() {
        val saved = ArrayList<MemoryItem>()
        val persistence = object : MemoryPersistence {
            override fun load(): List<MemoryItem> = saved.toList()
            override fun save(items: List<MemoryItem>) {
                saved.clear()
                saved.addAll(items)
            }
        }
        val queue = ArrayDeque(listOf("m1", "tok1", "m1", "m1"))
        val store = MemoryStore(persistence, clock = { 1L }, ids = { queue.removeFirst() })
        assertTrue(store.add(MemoryKind.fact, "First", emptyList(), MemorySource("chat", null, null, 1L, null)).isSuccess)
        val miss = store.forget("does-not-exist")
        assertEquals("not_found", (miss.exceptionOrNull() as MemoryRejected).code)
        val dupAdd = store.add(MemoryKind.fact, "Second", emptyList(), MemorySource("chat", null, null, 2L, null))
        assertEquals("duplicate_id", (dupAdd.exceptionOrNull() as MemoryRejected).code)
        val dupForget = store.forget("m1")
        assertEquals("duplicate_id", (dupForget.exceptionOrNull() as MemoryRejected).code)
    }
}
