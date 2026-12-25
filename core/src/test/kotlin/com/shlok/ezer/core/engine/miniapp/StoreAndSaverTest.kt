package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.ActionDecl
import com.shlok.ezer.core.miniapp.ActionKind
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.ColType
import com.shlok.ezer.core.miniapp.ColumnDecl
import com.shlok.ezer.core.miniapp.FileChange
import com.shlok.ezer.core.miniapp.MiniAppHost
import com.shlok.ezer.core.miniapp.MiniAppJson
import com.shlok.ezer.core.miniapp.MiniAppManifest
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
}
