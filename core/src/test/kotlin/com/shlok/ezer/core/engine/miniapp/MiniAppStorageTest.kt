package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.SqlDb
import com.shlok.ezer.core.miniapp.SqlOpener
import com.shlok.ezer.core.miniapp.TableDecl
import java.io.File
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the storage of mini apps does better than the one before it, and what happens when it is stopped halfway. */
class MiniAppStorageTest {
    @get:Rule val tmp = TemporaryFolder()

    private val root by lazy { File(tmp.root, "apps") }
    private val page = mapOf("ui/index.html" to "<b></b>".toByteArray())

    private fun store(opener: SqlOpener = JdbcOpener) = MiniAppStore(root, opener, { 1_800_000_000_000L }, Random(3))

    private fun app(vararg columns: Pair<String, ColType>) = MiniAppManifest(
        name = "List", tables = mapOf("t" to TableDecl(columns.associate { (name, type) -> name to ColumnDecl(type) })),
        actions = mapOf("add" to ActionDecl("Add", ActionKind.insert, "t"), "look" to ActionDecl("Look", ActionKind.query, "t")),
    )

    private val first = app("a" to ColType.text, "b" to ColType.text)
    private val second = app("a" to ColType.text)

    /** An app with one row, changed from [first] to [second], so that what was in `b` is gone. */
    private fun changed(store: MiniAppStore): String {
        val id = store.create(first, page, AppOrigin.Own, "chat").id
        store.engine(id, ZoneOffset.UTC).run("add", buildJsonObject { put("a", "milk"); put("b", "two") }, "ui")
        store.commit(id, second, page, SchemaDiff.plan(first, second, emptyList(), store.db(id)), "less", ZoneOffset.UTC)
        return id
    }

    private fun rows(store: MiniAppStore, id: String) = store.engine(id, ZoneOffset.UTC).run("look", buildJsonObject { }, "ui") as ActionResult.Rows

    private fun current(id: String) = File(root, "$id/current")

    private fun snapshots(id: String) = File(root, "$id/data/snapshots")

    private fun File.edit(from: String, to: String) = writeText(readText().also { assertTrue(it, from in it) }.replace(from, to))

    @Test fun aPhoneThatStopsBeforeTheNewVersionIsInPlaceKeepsTheOldData() {
        val id = store().run { changed(this).also { closeAll() } }
        assertTrue(File(snapshots(id), "1.db").renameTo(File(snapshots(id), "1.db.tmp")))
        current(id).writeText("1")
        File(root, "index.json").edit("\"version\":2", "\"version\":1")
        val again = store()
        assertEquals(listOf("_id", "a", "b", "_source"), rows(again, id).columns)
        assertEquals("[[1,\"milk\",\"two\",\"ui\"]]", rows(again, id).rows.toString().replace(" ", ""))
        assertEquals(emptyList<String>(), snapshots(id).list().orEmpty().toList())
    }

    @Test fun aPhoneThatStopsAfterTheNewVersionIsInPlaceKeepsTheWayBack() {
        val id = store().run { changed(this).also { closeAll() } }
        assertTrue(File(snapshots(id), "1.db").renameTo(File(snapshots(id), "1.db.tmp")))
        File(root, "index.json").edit("\"version\":2", "\"version\":1")
        val again = store()
        assertEquals(listOf("_id", "a", "_source"), rows(again, id).columns)
        assertEquals(2, again.entry(id)?.version)
        assertEquals(listOf("1.db"), snapshots(id).list()?.toList())
        again.rollback(id, 1, useSnapshot = true)
        assertEquals("[[1,\"milk\",\"two\",\"ui\"]]", rows(again, id).rows.toString().replace(" ", ""))
    }

    @Test fun aHalfWrittenCopyIsThrownAway() {
        val id = store().run { changed(this).also { closeAll() } }
        File(snapshots(id), "2.db.tmp").writeText("half")
        val again = store()
        assertEquals(1, rows(again, id).total)
        assertEquals(listOf("1.db"), snapshots(id).list()?.toList())
    }

    /** Lets every single step of a save fail once, and nothing may be different after it. */
    @Test fun aSaveThatFailsAnywhereChangesNothing() {
        var failAt = -1
        var calls = 0
        fun next() { if (failAt >= 0 && calls++ == failAt) error("disk full") }
        class Failing(private val inner: SqlDb) : SqlDb by inner {
            override fun exec(sql: String, args: List<Any?>): Int { next(); return inner.exec(sql, args) }
            override fun vacuumInto(target: File) { next(); inner.vacuumInto(target) }
        }
        val store = store { file, readOnly -> Failing(JdbcOpener.open(file, readOnly)) }
        val id = store.create(first, page, AppOrigin.Own, "chat").id
        store.engine(id, ZoneOffset.UTC).run("add", buildJsonObject { put("a", "milk"); put("b", "two") }, "ui")
        val before = rows(store, id) to store.entry(id)
        val plan = SchemaDiff.plan(first, second, emptyList(), store.db(id))
        var failed = 0
        while (true) {
            failAt = failed; calls = 0
            val e = runCatching { store.commit(id, second, page, plan, "less", ZoneOffset.UTC) }.exceptionOrNull()
            failAt = -1
            if (e == null) break
            assertEquals("step $failed", before, rows(store, id) to store.entry(id))
            assertEquals("step $failed", listOf(1), store.versions(id).map { it.version })
            assertEquals("step $failed", emptyList<String>(), snapshots(id).list().orEmpty().toList())
            failed++
        }
        assertTrue("only $failed steps failed", failed > 6)
        assertEquals(listOf("_id", "a", "_source"), rows(store, id).columns)
    }

    @Test fun appsAreFoundAgainWhenTheirListIsBroken() {
        val store = store()
        val own = changed(store)
        val sent = store.create(first, page, AppOrigin.Directory, null).id
        val old = store.create(first, page, AppOrigin.Own, null).id
        File(root, "$old/versions/1/note.json").edit(",\"origin\":\"Own\"", "")
        File(root, "half-0001/versions/1").mkdirs()
        store.closeAll()
        File(root, "index.json").writeText("{\"apps\":[{")
        val again = store()
        assertEquals(mapOf(own to AppOrigin.Own, sent to AppOrigin.Directory, old to AppOrigin.Imported), again.list().associate { it.id to it.origin })
        assertEquals(mapOf(own to 2, sent to 1, old to 1), again.list().associate { it.id to it.version })
        assertEquals(1, rows(again, own).total)
        assertEquals("the broken list is kept", 1, root.list()!!.count { "corrupt" in it })
        assertEquals(again.list(), store().list())
    }

    @Test fun twoDotsInANameAreFine() {
        assertNull(MiniAppStore.pathIssue("ui/report..v2.html"))
        for (path in listOf("ui/../x", "..", "../x", "ui/..")) assertEquals(path, "must not contain ..", MiniAppStore.pathIssue(path))
    }

    @Test fun anActionThatCouldNeverRunIsRefusedWhenItIsSaved() {
        fun with(a: ActionDecl) = ManifestCheck.issues(first.copy(actions = mapOf("x" to a)), page.keys)
        assertEquals(listOf("actions.x: aggregate needs count, groupBy, sum, avg, min or max"), with(ActionDecl("Sum", ActionKind.aggregate, "t")))
        assertEquals(emptyList<String>(), with(ActionDecl("Sum", ActionKind.aggregate, "t", count = true)))
        assertEquals(emptyList<String>(), with(ActionDecl("Look", ActionKind.query, "t", orderBy = "a DESC", filters = mapOf("p" to "a LIKE"))))
    }

    @Test fun capitalLettersInAFilterWork() {
        val store = store()
        val m = first.copy(actions = first.actions + ("find" to ActionDecl("Find", ActionKind.query, "t", filters = mapOf("p" to "a LIKE"), orderBy = "a DESC")))
        val id = store.create(m, page, AppOrigin.Own, null).id
        for (word in listOf("milk", "mint", "tea")) store.engine(id, ZoneOffset.UTC).run("add", buildJsonObject { put("a", word) }, "ui")
        val found = store.engine(id, ZoneOffset.UTC).run("find", buildJsonObject { put("p", "mi%") }, "ui") as ActionResult.Rows
        assertEquals(listOf("mint", "milk"), found.rows.map { (it[1] as JsonPrimitive).content })
    }

    @Test(timeout = 5_000) fun aNumberWithAHugeExponentIsRefusedAtOnce() {
        for (type in listOf(ColType.money, ColType.time, ColType.ref, ColType.number)) for (word in listOf("1e999999999", "-1e2147483647")) {
            assertTrue("$type $word", Values.toDb("x", ColumnDecl(type), JsonPrimitive(word), 0, ZoneOffset.UTC).isFailure)
        }
    }

    @Test fun moneyIsExact() = assertEquals("9.223372036854775E13", Values.fromDb(ColumnDecl(ColType.money), 9_223_372_036_854_775L).toString())

    @Test fun aTableMayHaveTheNameTheOldRebuildUsed() {
        val store = store()
        val m = first.copy(tables = first.tables + ("t__new" to first.tables.getValue("t")))
        val id = store.create(m, page, AppOrigin.Own, null).id
        val next = m.copy(tables = m.tables + ("t" to second.tables.getValue("t")))
        store.commit(id, next, page, SchemaDiff.plan(m, next, emptyList(), store.db(id)), "", ZoneOffset.UTC)
        assertEquals(setOf("_id", "_created", "_updated", "_source", "a"), store.db(id).columnTypes("t").keys)
    }

    @Test fun aRestoreWaitsAndThenOpensTheNewData() {
        val store = store()
        val id = changed(store)
        store.beginRestore()
        val waiting = Thread { store.db(id) }.apply { start() }
        Thread.sleep(100)
        assertTrue(waiting.isAlive)
        val before = store.dataVersion(id)
        Thread { store.endRestore() }.start()
        waiting.join(5_000)
        assertFalse(waiting.isAlive)
        Thread.sleep(50)
        assertTrue(store.dataVersion(id) > before)
    }

    @Test fun idsAreCheckedBeforeAnyFileIsTouched() {
        val store = store()
        for (id in listOf("../x-0000", "x", "", "A-0000", "a-00000")) {
            assertNull(store.entry(id)); assertNull(store.read(id, "ui/index.html")); store.delete(id)
            assertThrows(NoSuchElementException::class.java) { store.files(id) }
        }
        assertNotNull(store.newId("Überall / 2"))
    }
}
