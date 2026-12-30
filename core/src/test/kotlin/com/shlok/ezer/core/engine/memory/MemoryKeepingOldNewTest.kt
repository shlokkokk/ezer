package com.shlok.ezer.core.engine.memory

import java.io.IOException
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.learn.memory.MemoryContext as OldContext
import com.shlok.ezer.core.learn.memory.MemoryItem as OldItem
import com.shlok.ezer.core.learn.memory.MemoryKind as OldKind
import com.shlok.ezer.core.learn.memory.MemoryPersistence as OldPersistence
import com.shlok.ezer.core.learn.memory.MemoryRejected as OldRejected
import com.shlok.ezer.core.learn.memory.MemorySource as OldSource
import com.shlok.ezer.core.learn.memory.MemoryStatus as OldStatus
import com.shlok.ezer.core.learn.memory.MemoryStore as OldStore
import com.shlok.ezer.core.learn.memory.ProfileBackend as OldBackend
import com.shlok.ezer.core.learn.memory.ProfileChange as OldChange
import com.shlok.ezer.core.learn.memory.ProfileEntry as OldEntry
import com.shlok.ezer.core.learn.memory.ProfileStore as OldProfile

/** The same changes by chance to the old and the new memory, with a disk that sometimes refuses. */
class MemoryKeepingOldNewTest {
    private val words = listOf("coffee", "tea", "alarm", "milk", "home", "work", "bank", "gym", "bus", "Alex")
    private fun Random.text() = when (nextInt(12)) {
        0 -> ""; 1 -> "  spaced   ${words.random(this)} \n x "; 2 -> "w".repeat(201); 3 -> "password is Abc12345"; else -> List(nextInt(1, 9)) { words.random(this) }.joinToString(" ")
    }

    private class Disk<T>(var saved: List<T> = emptyList()) {
        var refuses = false
        fun read() = saved
        fun write(all: List<T>) { if (refuses) throw IOException("disk full"); saved = all }
    }

    private fun OldItem.now() = MemoryItem(id, MemoryKind.valueOf(kind.name), content, keywords, source.now(), MemoryStatus.valueOf(status.name), pinned, createdAt, updatedAt, lastUsedAt, useCount, replaces)
    private fun OldSource.now() = MemorySource(type, quote, conversationId, atMs, channel)

    @Test fun memoriesAreKeptAsBefore() {
        val r = Random(11)
        repeat(60) { round ->
            val start = List(r.nextInt(5)) { OldItem("s$it", OldKind.entries.random(r), words.random(r), emptyList(), OldSource("chat", null, null, 1), OldStatus.entries.random(r), createdAt = 1, updatedAt = 1) }
            val (before, after) = Disk(start) to Disk(start.map { it.now() })
            var time = 0L
            fun counter(): () -> String { var n = 0; return { "n${n++}" } }
            val old = OldStore(object : OldPersistence { override fun load() = before.read(); override fun save(items: List<OldItem>) = before.write(items) }, { time }, counter(), limit = 9)
            val new = MemoryStore(object : MemoryPersistence { override fun load() = after.read(); override fun save(items: List<MemoryItem>) = after.write(items) }, { time }, counter(), limit = 9)
            val tokens = ArrayList<String>()
            repeat(120) { step ->
                time++
                before.refuses = r.nextInt(12) == 0; after.refuses = before.refuses
                val id = (old.items.value.map { it.id } + "gone").random(r)
                val text = r.text(); val keys = List(r.nextInt(11)) { r.text().take(20) }; val quote = r.text().takeIf { r.nextBoolean() }; val asked = r.nextInt(3) == 0
                val kind = r.nextInt(3); val token = (tokens + "none").random(r); val pin = r.nextBoolean()
                val source = OldSource("chat", quote, "c", time)
                val what = r.nextInt(8)
                fun said(e: Throwable?) = when (e) { is OldRejected -> e.code; is MemoryRejected -> e.code; else -> e?.message }
                val a = runCatching { when (what) {
                    0, 1 -> old.add(OldKind.entries[kind], text, keys, source, asked).map { it.undoToken }.also { x -> x.getOrNull()?.let(tokens::add) }.let { it.getOrNull() ?: said(it.exceptionOrNull()) }
                    2 -> old.update(id, text, keys.takeIf { pin }, source, asked).map { it.undoToken to it.before.now() }.let { it.getOrNull() ?: said(it.exceptionOrNull()) }.also { x -> ((x as? Pair<*, *>)?.first as? String)?.let(tokens::add) }
                    3 -> old.forget(id).map { it.undoToken }.also { x -> x.getOrNull()?.let(tokens::add) }.let { it.getOrNull() ?: said(it.exceptionOrNull()) }
                    4 -> old.undo(token); 5 -> old.setPinned(id, pin); 6 -> old.markUsed(listOf(id)); else -> if (r.nextInt(30) == 0) old.clearAll() else "skip"
                } }.fold({ it }, { "fails ${it.message}" })
                val b = runCatching { when (what) {
                    0, 1 -> new.add(MemoryKind.entries[kind], text, keys, source.now(), asked).map { it.undoToken }.let { it.getOrNull() ?: said(it.exceptionOrNull()) }
                    2 -> new.update(id, text, keys.takeIf { pin }, source.now(), asked).map { it.undoToken to it.before }.let { it.getOrNull() ?: said(it.exceptionOrNull()) }
                    3 -> new.forget(id).map { it.undoToken }.let { it.getOrNull() ?: said(it.exceptionOrNull()) }
                    4 -> new.undo(token); 5 -> new.setPinned(id, pin); 6 -> new.markUsed(listOf(id)); else -> if (a == "skip") "skip" else new.clearAll()
                } }.fold({ it }, { "fails ${it.message}" })
                // Failed writes take a number for the way back only in the new one, and a failed clearing keeps the ways back.
                if (before.refuses && (a.toString().startsWith("fails") || b.toString().startsWith("fails"))) { assertEquals("$round $step $what", a.toString().startsWith("fails"), b.toString().startsWith("fails")); return@repeat }
                assertEquals("$round $step $what $id", a.toString().replace(Regex("n[0-9]+"), "#"), b.toString().replace(Regex("n[0-9]+"), "#"))
                if (a.toString() != b.toString()) return
                assertEquals("$round $step $what $id", old.items.value.map { it.now() }, new.items.value)
                assertEquals("$round $step $what $id", before.saved.map { it.now() }, after.saved)
            }
        }
    }

    @Test fun aRefusedWriteDoesNotTakeAwayReadableMemories() {
        val item = MemoryItem("a", MemoryKind.fact, "tea", emptyList(), MemorySource("chat", atMs = 1), MemoryStatus.pending, createdAt = 1, updatedAt = 1)
        val store = MemoryStore(object : MemoryPersistence { override fun load() = listOf(item); override fun save(items: List<MemoryItem>) = throw IOException("disk full") }, { 1 }, { "x" })
        assertTrue(store.available)
        assertEquals(listOf(MemoryStatus.active), store.items.value.map { it.status })
    }

    @Test fun whatATaskIsToldIsTheSame() {
        val r = Random(12)
        repeat(3_000) { n ->
            val old = List(r.nextInt(30)) { i ->
                OldItem("m$i", OldKind.entries.random(r), r.text().trim(), List(r.nextInt(3)) { words.random(r) }, OldSource(listOf("chat", "inferred", "user").random(r), atMs = 1), if (r.nextInt(6) == 0) OldStatus.pending else OldStatus.active,
                    pinned = r.nextInt(3) == 0, createdAt = 1, updatedAt = r.nextLong(9))
            }
            val goal = r.text(); val last = r.text().takeIf { r.nextBoolean() }; val mode = r.nextInt(3); val size = listOf(null, 1_000, 8_000, 200_000).random(r)
            val a = OldContext.build(old, goal, last, { it.uppercase() }, OldContext.Mode.entries[mode], size)
            val b = MemoryContext.build(old.map { it.now() }, goal, last, { it.uppercase() }, MemoryContext.Mode.entries[mode], size)
            assertEquals("$n", a.toString(), b.toString())
        }
    }

    /** It used to be marked as replaced and written a second time. */
    @Test fun aSentenceReplacedByItselfStays() {
        val disk = Disk<ProfileEntry>()
        val store = ProfileStore(object : ProfileBackend { override fun read() = disk.read(); override fun write(entries: List<ProfileEntry>) = disk.write(entries) }, { 1 }, { "p${disk.saved.size}" }, 5)
        store.add("tea")
        assertTrue(store.replace("tea", "tea") is ProfileChange.Applied)
        assertEquals(1, disk.saved.size)
    }

    @Test fun theProfileIsKeptAsBefore() {
        val r = Random(13)
        repeat(80) { round ->
            val (before, after) = Disk<OldEntry>() to Disk<ProfileEntry>()
            var time = 0L; var i = 0; var j = 0
            val old = OldProfile(object : OldBackend { override fun read() = before.read(); override fun write(entries: List<OldEntry>) = before.write(entries) }, { time }, { "p${i++}" }, 5)
            val new = ProfileStore(object : ProfileBackend { override fun read() = after.read(); override fun write(entries: List<ProfileEntry>) = after.write(entries) }, { time }, { "p${j++}" }, 5)
            fun OldEntry.now() = ProfileEntry(id, text, atMs, ProfileStatus.valueOf(status.name), supersededAtMs)
            repeat(60) { step ->
                time++
                val text = r.text().let { if ("password" in it) "x" else it }
                val part = listOf(words.random(r), " ", "", "a", text).random(r)
                val a = when (r.nextInt(4)) { 0 -> (if (text == part) "$text now" else text).let { old.replace(part, it) to { new.replace(part, it) } }; 1 -> old.delete(part) to { new.delete(part) }; else -> old.add(text) to { new.add(text) } }
                val b = a.second()
                val first = a.first
                val label = "$round $step '$part' '$text'"
                if (first is OldChange.Rejected) assertEquals(label, first.code to first.existing.map { it.now() }, (b as ProfileChange.Rejected).let { it.code to it.existing })
                else assertTrue(label, b is ProfileChange.Applied)
                assertEquals(label, old.snapshot().map { it.now() }, new.snapshot())
                assertFalse(label, new.snapshot().any { it.status != ProfileStatus.active })
                assertEquals(label, before.saved.map { it.now() }, after.saved)
            }
        }
    }
}
