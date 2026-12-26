package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.FeedDecl
import com.shlok.ezer.core.miniapp.FeedOn
import com.shlok.ezer.core.miniapp.FeedState
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.MiniAppHost
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
import com.shlok.ezer.core.miniapp.NoticeHit
import com.shlok.ezer.core.miniapp.NotificationOn
import com.shlok.ezer.core.miniapp.PageCaller
import com.shlok.ezer.core.miniapp.RollbackResult
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.miniapp.TableDecl
import com.shlok.ezer.core.miniapp.UiProbe
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

class StoreAndSaverTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneOffset.UTC
    private var nowMs = 1_800_000_000_000L

    private val okProbe = UiProbe { _, _ -> emptyList() }
    private val fakeHost = object : MiniAppHost {
        override fun scriptsAvailable(): Boolean = true
        override suspend fun askEzer(appId: String, goal: String): String = "asked:$goal"
        override suspend fun ai(appId: String, prompt: String): String = "{\"note\":\"ai\"}"
        override suspend fun script(appId: String, file: File, input: String): String =
            "{\"writes\":[{\"action\":\"bad_write\",\"params\":{}}]}"
    }

    @Test
    fun pathIssueAllowsDoubleDotInsideFilenameButBlocksTraversal() {
        assertNull(MiniAppStore.pathIssue("ui/report..v2.html"))
        assertTrue(MiniAppStore.pathIssue("ui/../evil.html") != null)
        assertTrue(MiniAppStore.pathIssue("../evil.html") != null)
        assertTrue(MiniAppStore.pathIssue("/abs/path") != null)
    }

    @Test
    fun saverCreateDestructiveGateAndRollback() = runBlocking {
        val store = MiniAppStore(tmp.newFolder("apps"), jdbcOpener, { nowMs })
        val saver = MiniAppSaver(store, okProbe, zone)
        val m1 = MiniAppManifest(
            name = "Tasks",
            tables = mapOf("tasks" to TableDecl(mapOf("title" to ColumnDecl(ColType.text, required = true)))),
            actions = mapOf("add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "tasks")),
        )
        val created = saver.save(
            SaveRequest(
                id = null,
                baseVersion = null,
                manifest = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), m1) as JsonObject,
                manifestPatch = null,
                files = listOf(FileChange("ui/index.html", content = "<h1>Tasks</h1>")),
                note = "init",
                confirmDestructive = false,
                conversationId = "c1",
            ),
        ) as SaveOutcome.Saved
        assertTrue(created.created)

        val dropReq = SaveRequest(
            id = created.entry.id,
            baseVersion = 1,
            manifest = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), m1.copy(tables = emptyMap(), actions = emptyMap())) as JsonObject,
            manifestPatch = null,
            files = emptyList(),
            note = "drop",
            confirmDestructive = false,
            conversationId = null,
        )
        val needs = saver.save(dropReq)
        assertTrue(needs is SaveOutcome.NeedsConfirm)

        val saved2 = saver.save(dropReq.copy(confirmDestructive = true)) as SaveOutcome.Saved
        assertEquals(2, saved2.entry.version)

        val conflict = saver.save(dropReq.copy(confirmDestructive = true))
        assertTrue(conflict is SaveOutcome.Conflict)

        val rb = saver.rollback(created.entry.id, 1, useSnapshot = false)
        assertTrue(rb is RollbackResult.NeedsSnapshot)
        val rbDone = saver.rollback(created.entry.id, 1, useSnapshot = true)
        assertEquals(RollbackResult.Done, rbDone)
        store.closeAll()
    }

    @Test
    fun portEnforcesAskGestureAndScriptUndeclaredWrite() = runBlocking {
        val store = MiniAppStore(tmp.newFolder("port"), jdbcOpener, { nowMs })
        val saver = MiniAppSaver(store, okProbe, zone)
        val port = LocalMiniAppPort(store, saver, fakeHost, zone)
        val m = MiniAppManifest(
            name = "Helper",
            uses = setOf("task", "script"),
            tables = mapOf("t" to TableDecl(mapOf("x" to ColumnDecl(ColType.text)))),
            actions = mapOf(
                "ask" to ActionDecl(title = "Ask", kind = ActionKind.ask_ezer, params = listOf("q"), goal = "Do {{q}}"),
                "run_sh" to ActionDecl(title = "Run", kind = ActionKind.script, file = "scripts/a.sh", writes = listOf("add")),
                "add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "t"),
            ),
        )
        val saved = saver.save(
            SaveRequest(
                id = null, baseVersion = null, manifest = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), m) as JsonObject, manifestPatch = null,
                files = listOf(
                    FileChange("ui/index.html", content = "<p>ok</p>"),
                    FileChange("scripts/a.sh", content = "echo ok"),
                ),
                note = "init", confirmDestructive = false, conversationId = null,
            ),
        ) as SaveOutcome.Saved

        // Bad params must NOT consume touch.
        var touched = false
        val caller = PageCaller { touched = true; true }
        val bad = port.run(saved.entry.id, "ask", buildJsonObject { put("extra", JsonPrimitive("1")) }, "page", allowAsk = true, page = caller)
        assertEquals("bad_params", (bad as ActionResult.Rejected).code)
        assertFalse(touched)

        // No touch returns needs_gesture.
        val noTouch = port.run(saved.entry.id, "ask", buildJsonObject { put("q", JsonPrimitive("hi")) }, "page", allowAsk = true, page = PageCaller { false })
        assertEquals("needs_gesture", (noTouch as ActionResult.Rejected).code)

        // allowAsk = false returns ask_from_ezer.
        val fromEzer = port.run(saved.entry.id, "ask", buildJsonObject { put("q", JsonPrimitive("hi")) }, "ezer", allowAsk = false)
        assertEquals("ask_from_ezer", (fromEzer as ActionResult.Rejected).code)

        // Script returning undeclared write is rejected.
        val undecl = port.run(saved.entry.id, "run_sh", JsonObject(emptyMap()), "ui", allowAsk = false)
        assertEquals("script_undeclared_write", (undecl as ActionResult.Rejected).code)
        store.closeAll()
    }

    @Test
    fun runNoticeFeedBumpsDataVersionOnWrite() = runBlocking {
        val store = MiniAppStore(tmp.newFolder("notice"), jdbcOpener, { nowMs })
        val saver = MiniAppSaver(store, okProbe, zone)
        val port = LocalMiniAppPort(store, saver, fakeHost, zone)
        val feed = FeedDecl(
            id = "log_msg",
            title = "Log",
            on = FeedOn(notification = NotificationOn(apps = listOf("com.chat"), match = "(?<x>.+)")),
            then = "add",
        )
        val m = MiniAppManifest(
            name = "Notices",
            tables = mapOf("t" to TableDecl(mapOf("x" to ColumnDecl(ColType.text, required = true)))),
            actions = mapOf("add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "t")),
            feeds = listOf(feed),
        )
        val saved = saver.save(
            SaveRequest(
                id = null,
                baseVersion = null,
                manifest = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), m) as JsonObject,
                manifestPatch = null,
                files = listOf(FileChange("ui/index.html", content = "<p>ok</p>")),
                note = "init",
                confirmDestructive = false,
                conversationId = null,
            ),
        ) as SaveOutcome.Saved
        val state = FeedState(enabled = true, apps = listOf("com.chat"))
        store.update(saved.entry.id) { it.copy(feeds = mapOf(feed.id to state)) }
        val before = store.dataVersion(saved.entry.id)

        val hit = NoticeHit(feed, buildJsonObject { put("x", JsonPrimitive("hello")) }, complete = true)
        val res = port.runNoticeFeed(saved.entry.id, saved.entry.version, state, hit)
        assertTrue(res is ActionResult.Wrote)
        assertTrue("dataVersion should increase after notice feed write", store.dataVersion(saved.entry.id) > before)
        store.closeAll()
    }

    @Test
    fun commitKeepsIndexOrderWithoutRebinding() = runBlocking {
        val store = MiniAppStore(tmp.newFolder("order"), jdbcOpener, { nowMs })
        val ui = mapOf("ui/index.html" to "<p>ok</p>".toByteArray())
        val a = store.create(MiniAppManifest(name = "Alpha"), ui, com.shlok.ezer.core.miniapp.AppOrigin.Own, "v1")
        val b = store.create(MiniAppManifest(name = "Beta"), ui, com.shlok.ezer.core.miniapp.AppOrigin.Own, "v1")
        assertEquals(listOf(a.id, b.id), store.list().map { it.id })

        store.commit(a.id, MiniAppManifest(name = "Alpha", description = "changed"), ui, com.shlok.ezer.core.miniapp.SchemaPlan(emptyList(), emptyList()), "v2", zone)
        assertEquals(listOf(a.id, b.id), store.list().map { it.id })
        store.closeAll()
    }

    @Test
    fun snapshotRollbackRemovesWalAndShmAndChecksColumnTypes() {
        val root = tmp.newFolder("snap_wal")
        val store = MiniAppStore(root, jdbcOpener, { nowMs })
        val ui = mapOf("ui/index.html" to "<p>ok</p>".toByteArray())
        val m1 = MiniAppManifest(
            name = "Ledger",
            tables = mapOf("items" to TableDecl(mapOf("val" to ColumnDecl(ColType.text)))),
        )
        val created = store.create(m1, ui, com.shlok.ezer.core.miniapp.AppOrigin.Own, "v1")
        val m2 = MiniAppManifest(
            name = "Ledger",
            tables = mapOf("items" to TableDecl(mapOf("val" to ColumnDecl(ColType.number)))),
        )
        val plan = SchemaDiff.plan(m1, m2, emptyList(), store.db(created.id))
        store.commit(created.id, m2, ui, plan, "v2", zone)

        val walFile = File(root, "${created.id}/data/app.db-wal")
        val shmFile = File(root, "${created.id}/data/app.db-shm")
        walFile.writeBytes(byteArrayOf(1, 2, 3))
        shmFile.writeBytes(byteArrayOf(4, 5, 6))

        val rb = store.rollback(created.id, 1, useSnapshot = true)
        assertEquals(RollbackResult.Done, rb)
        assertFalse("stale app.db-wal must be deleted", walFile.exists())
        assertFalse("stale app.db-shm must be deleted", shmFile.exists())
        store.closeAll()
    }

    @Test
    fun restoreGateTimesOutInsteadOfSpinning() {
        val store = MiniAppStore(tmp.newFolder("gate"), jdbcOpener, { nowMs })
        val ui = mapOf("ui/index.html" to "<p>ok</p>".toByteArray())
        val created = store.create(MiniAppManifest(name = "Gate"), ui, com.shlok.ezer.core.miniapp.AppOrigin.Own, "v1")
        val prevTimeout = MiniAppStore.restoreWaitMs
        try {
            MiniAppStore.restoreWaitMs = 50L
            store.beginRestore()
            val threw = runCatching { store.db(created.id) }.exceptionOrNull()
            assertTrue("expected IllegalStateException on timeout, got $threw", threw is IllegalStateException)
            assertTrue(threw?.message?.contains("Timed out") == true)
        } finally {
            store.endRestore()
            MiniAppStore.restoreWaitMs = prevTimeout
            store.closeAll()
        }
    }

    @Test
    fun runScriptRejectsMissingOrMalformedWrites() = runBlocking {
        var scriptOut = "{}"
        val host = object : MiniAppHost {
            override fun scriptsAvailable(): Boolean = true
            override suspend fun askEzer(appId: String, goal: String): String = ""
            override suspend fun ai(appId: String, prompt: String): String = ""
            override suspend fun script(appId: String, file: File, input: String): String = scriptOut
        }
        val store = MiniAppStore(tmp.newFolder("script_bad"), jdbcOpener, { nowMs })
        val saver = MiniAppSaver(store, okProbe, zone)
        val port = LocalMiniAppPort(store, saver, host, zone)
        val m = MiniAppManifest(
            name = "Scripted",
            uses = setOf("script"),
            tables = mapOf("t" to TableDecl(mapOf("x" to ColumnDecl(ColType.text)))),
            actions = mapOf(
                "run_sh" to ActionDecl(title = "Run", kind = ActionKind.script, file = "scripts/a.sh", writes = listOf("add")),
                "add" to ActionDecl(title = "Add", kind = ActionKind.insert, table = "t"),
            ),
        )
        val saved = saver.save(
            SaveRequest(
                id = null,
                baseVersion = null,
                manifest = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), m) as JsonObject,
                manifestPatch = null,
                files = listOf(
                    FileChange("ui/index.html", content = "<p>ok</p>"),
                    FileChange("scripts/a.sh", content = "echo ok"),
                ),
                note = "init",
                confirmDestructive = false,
                conversationId = null,
            ),
        ) as SaveOutcome.Saved

        val missing = port.run(saved.entry.id, "run_sh", JsonObject(emptyMap()), "ui", allowAsk = false)
        assertEquals("script_bad_output", (missing as ActionResult.Rejected).code)

        scriptOut = "{\"writes\":\"bad\"}"
        val wrongType = port.run(saved.entry.id, "run_sh", JsonObject(emptyMap()), "ui", allowAsk = false)
        assertEquals("script_bad_output", (wrongType as ActionResult.Rejected).code)
        store.closeAll()
    }

    @Test
    fun portUsesStoreClockForTouchUsed() {
        var fakeNow = 1_000_000L
        val store = MiniAppStore(tmp.newFolder("clock"), jdbcOpener, { fakeNow })
        val saver = MiniAppSaver(store, okProbe, zone)
        val port = LocalMiniAppPort(store, saver, fakeHost, zone)
        val ui = mapOf("ui/index.html" to "<p>ok</p>".toByteArray())
        val m = MiniAppManifest(
            name = "Timed",
            tables = mapOf("t" to TableDecl(mapOf("x" to ColumnDecl(ColType.text)))),
            actions = mapOf("q" to ActionDecl(title = "Q", kind = ActionKind.query, table = "t")),
        )
        val created = store.create(m, ui, com.shlok.ezer.core.miniapp.AppOrigin.Own, "v1")
        assertEquals(1_000_000L, created.usedMs)

        fakeNow = 1_120_000L
        port.query(created.id, "q", null, JsonObject(emptyMap()), forModel = true)
        assertEquals(1_120_000L, store.entry(created.id)!!.usedMs)
        store.closeAll()
    }
}
