package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.mcp.FakeRemoteTasks
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.JdbcOpener
import com.shlok.ezer.core.miniapp.LocalMiniAppPort
import com.shlok.ezer.core.miniapp.InstallResult
import com.shlok.ezer.core.miniapp.MiniAppHost
import com.shlok.ezer.core.miniapp.MiniAppPackage
import com.shlok.ezer.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.shlok.ezer.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.shlok.ezer.core.miniapp.MiniAppSaver
import com.shlok.ezer.core.miniapp.MiniAppStore
import com.shlok.ezer.core.miniapp.PackageContent
import com.shlok.ezer.core.miniapp.PackageMeta
import com.shlok.ezer.core.miniapp.parseManifest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset
import kotlin.random.Random

class PhoneMiniAppToolsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }, Random(7)) }
    private val saver by lazy { MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC) }
    private val port by lazy { LocalMiniAppPort(store, saver, NoHost, ZoneOffset.UTC) { _, _ -> } }
    private val tools by lazy { PhoneTools(miniapps = port) }
    
    private val install: suspend (PackageContent) -> InstallResult = { c ->
        InstallResult(saver.install(MiniAppPackage.stripBindings(c.manifest), c.files, AppOrigin.Imported, c.meta.note))
    }
    private val importing by lazy { PhoneTools(miniapps = port, miniappInstall = install) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askEzer(appId: String, goal: String) = error("not used")
        override suspend fun ai(appId: String, prompt: String) = error("not used")
        override suspend fun script(appId: String, file: File, input: String) = error("not used")
    }

    private fun ledger(origin: AppOrigin = AppOrigin.Own) =
        store.create(parseManifest(LEDGER_JSON).getOrThrow(), mapOf("ui/index.html" to LEDGER_HTML.toByteArray()), origin, "conv-x").id

    private fun args(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private val none = JsonObject(emptyMap())

    @Test fun listsApps() = runTest {
        val l = ledger()
        port.run(l, "add", args("""{"amount":30}"""), "user", allowAsk = true)
        assertTrue(tools.has(MiniAppTools.LIST))
        val r = tools.call(MiniAppTools.LIST, none)
        assertEquals("true", r.s("ok"))
        assertEquals("1", r.s("count"))
        val app = r["apps"]!!.jsonArray.single().jsonObject
        assertEquals(l, app.s("id"))
        assertEquals("Ledger", app.s("name"))
        assertTrue(app.s("for_ezer").isNotBlank())
        assertEquals("1", app["tables"]!!.jsonObject.s("entries"))
        assertTrue("used_at_ms" in app && "updated_at_ms" in app)
        assertEquals("false", app.s("imported"))
        assertFalse(r.toString().contains("conv-x"))

        fun readOnly(n: String) = tools.tools.single { it.name == n }.readOnly
        assertTrue(readOnly(MiniAppTools.LIST))
        assertTrue(readOnly(MiniAppTools.QUERY))
        assertFalse(readOnly(MiniAppTools.RUN))
    }

    @Test fun listMarksImportedAndSaysWhenEmpty() = runTest {
        val empty = tools.call(MiniAppTools.LIST, none)
        assertEquals("0", empty.s("count"))
        assertTrue(empty.s("note").isNotBlank())
        ledger(AppOrigin.Imported)
        assertEquals("true", tools.call(MiniAppTools.LIST, none)["apps"]!!.jsonArray.single().jsonObject.s("imported"))
    }

    @Test fun runWritesWithMcpSource() = runTest {
        val l = ledger()
        val r = tools.call(MiniAppTools.RUN, args("""{"id":"$l","action":"add","params":{"amount":30,"note":"Lunch"}}"""))
        assertEquals("true", r.s("ok"))
        assertEquals("Ledger", r.s("app"))
        assertEquals("insert", r.s("op"))
        assertEquals(listOf("1"), r["rows"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertTrue(r.s("batch").toLong() > 0)
        val src = port.query(l, null, "SELECT _source FROM entries", none, forModel = true) as ActionResult.Rows
        assertEquals(JsonPrimitive("mcp"), src.rows.single().single())

        val bad = tools.call(MiniAppTools.RUN, args("""{"id":"$l","action":"add"}"""))
        assertEquals("false", bad.s("ok"))
        assertEquals("bad_params", bad.s("error"))
    }

    @Test fun queryMatchesMiniAppShapeWithoutUntrustedWrapping() = runTest {
        val l = ledger()
        tools.call(MiniAppTools.RUN, args("""{"id":"$l","action":"add","params":{"amount":12.5,"note":"Lunch"}}"""))
        val r = tools.call(MiniAppTools.QUERY, args("""{"id":"$l","sql":"SELECT amount, note FROM entries WHERE amount > ?","params":{"args":[100]}}"""))
        assertEquals("true", r.s("ok"))
        assertEquals("1", r.s("rows"))
        assertEquals("1", r.s("total"))
        assertEquals("false", r.s("truncated"))
        assertEquals("amount | note\n1250 | Lunch", r.s("table"))

        assertEquals("true", tools.call(MiniAppTools.QUERY, args("""{"id":"$l","action":"summary"}""")).s("ok"))
        assertEquals("not_select", tools.call(MiniAppTools.QUERY, args("""{"id":"$l","sql":"DELETE FROM entries"}""")).s("error"))
        assertEquals("not_query", tools.call(MiniAppTools.QUERY, args("""{"id":"$l","action":"add"}""")).s("error"))
    }

    @Test fun queryCapsAtFiftyRows() = runTest {
        val l = ledger()
        repeat(60) { port.run(l, "add", args("""{"amount":$it}"""), "user", allowAsk = true) }
        val r = tools.call(MiniAppTools.QUERY, args("""{"id":"$l","sql":"SELECT _id, amount FROM entries"}"""))
        assertEquals("50", r.s("rows"))
        assertEquals("60", r.s("total"))
        assertEquals("true", r.s("truncated"))
    }

    @Test fun unknownIdIsNoApp() = runTest {
        for ((name, a) in listOf(
            MiniAppTools.QUERY to """{"id":"nope-0000","sql":"SELECT 1"}""",
            MiniAppTools.RUN to """{"id":"nope-0000","action":"add"}""",
        )) {
            val r = tools.call(name, args(a))
            assertEquals(name, "false", r.s("ok"))
            assertEquals(name, "no_app", r.s("error"))
            assertTrue(name, r.s("message").contains("nope-0000"))
        }
    }

    @Test fun badArgumentsAreToolErrors() = runTest {
        val l = ledger()
        for ((name, a) in listOf(
            MiniAppTools.QUERY to """{"id":"$l"}""",
            MiniAppTools.QUERY to """{"id":"$l","action":"summary","sql":"SELECT 1"}""",
            MiniAppTools.QUERY to """{"sql":"SELECT 1"}""",
            MiniAppTools.QUERY to """{"id":"$l","sql":"SELECT 1","params":[1]}""",
            MiniAppTools.RUN to """{"id":"$l"}""",
            MiniAppTools.RUN to """{"id":7,"action":"add"}""",
            MiniAppTools.RUN to """{"id":"$l","action":"add","extra":1}""",
            MiniAppTools.LIST to """{"limit":1}""",
        )) {
            try {
                tools.call(name, args(a))
                fail("$name $a should be refused")
            } catch (_: RemoteToolError) {
            }
        }
        val rows = port.query(l, null, "SELECT count(*) FROM entries", none, forModel = false) as ActionResult.Rows
        assertEquals("0", rows.rows.single().single().jsonPrimitive.content)
    }

    @Test fun absentWhenNoPort() {
        val bare = PhoneTools(miniapps = null)
        for (n in listOf(MiniAppTools.LIST, MiniAppTools.QUERY, MiniAppTools.RUN, MiniAppTools.SAVE)) assertFalse(n, bare.has(n))
        assertEquals(0, bare.tools.size)
        assertEquals(bare.tools.size + 6, tools.tools.size)
        assertFalse(tools.has(MiniAppTools.IMPORT))
        assertTrue(importing.has(MiniAppTools.IMPORT))
    }
    
    @Test fun endpointsOfferTheRoutesOnlyWhileThePortIsThere() {
        var on = false
        val endpoints = RemoteEndpoints(FakeRemoteTasks(), "test", miniapps = { port.takeIf { on } })
        fun get(path: String) = endpoints.handle(HttpRequest("GET", path, emptyMap(), ByteArray(0), java.net.InetAddress.getLoopbackAddress()))
        assertFalse(get("/api/v1").body.toString(Charsets.UTF_8).contains("miniapps"))
        assertEquals(404, get("/api/v1/miniapps").status)
        on = true
        assertTrue(get("/api/v1").body.toString(Charsets.UTF_8).contains("miniapps"))
        val listed = get("/api/v1/miniapps")
        assertEquals(200, listed.status)
        assertEquals("0", Json.parseToJsonElement(listed.body.toString(Charsets.UTF_8)).jsonObject.s("count"))
    }

    private suspend fun call(name: String, a: String, t: PhoneTools = tools) = t.call(name, args(a))

    private suspend fun guide(): JsonObject = tools.call(MiniAppTools.AUTHORING, none)

    
    private suspend fun savedLedger(): String {
        val example = guide()["examples"]!!.jsonArray.map { it.jsonObject }.single { it.s("name") == "ledger" }
        val r = tools.call(MiniAppTools.SAVE, example["save"]!!.jsonObject)
        assertEquals(r.toString(), "true", r.s("ok"))
        return r.s("id")
    }

    @Test fun authoringGivesTheSkillTheNameMapAndEveryListedExample() = runTest {
        val r = guide()
        assertEquals("true", r.s("ok"))
        val text = r.s("guide")
        assertTrue(text.contains("app.json"))
        assertFalse(text.startsWith("---"))
        assertFalse(text.contains("aliases:"))
        for (n in listOf(MiniAppTools.SAVE, MiniAppTools.OPEN, MiniAppTools.IMPORT)) assertTrue(n, r.s("mcp").contains(n))
        val listed = Regex("examples/([a-z0-9-]+)\\.json").findAll(text).map { it.groupValues[1] }.toSet()
        val examples = r["examples"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listed, examples.map { it.s("name") }.toSet())
        assertTrue(listed.size >= 3)
        examples.forEach { assertTrue(it.s("name"), "manifest" in it["save"]!!.jsonObject) }
        fun readOnly(n: String) = tools.tools.single { it.name == n }.readOnly
        assertTrue(readOnly(MiniAppTools.AUTHORING))
        assertTrue(readOnly(MiniAppTools.OPEN))
        assertFalse(readOnly(MiniAppTools.SAVE))
    }

    @Test fun everyExampleSavesAsAnOwnAppThatListsAndRuns() = runTest {
        guide()["examples"]!!.jsonArray.map { it.jsonObject }.forEach { e ->
            val r = tools.call(MiniAppTools.SAVE, e["save"]!!.jsonObject)
            assertEquals(e.s("name"), "true", r.s("ok"))
            assertEquals("true", r.s("created"))
            assertEquals("1", r.s("version"))
            assertEquals("miniapp:${r.s("id")}", r.s("card"))
        }
        val apps = tools.call(MiniAppTools.LIST, none)["apps"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, apps.size)
        apps.forEach { assertEquals("false", it.s("imported")); assertEquals(null, store.entry(it.s("id"))!!.conversationId) }
        val l = apps.single { it.s("name") == "Ledger" }.s("id")
        assertEquals("true", call(MiniAppTools.RUN, """{"id":"$l","action":"add","params":{"amount":30}}""").s("ok"))
    }

    @Test fun openThenEditSavesANewVersionAndKeepsData() = runTest {
        val l = savedLedger()
        call(MiniAppTools.RUN, """{"id":"$l","action":"add","params":{"amount":30}}""")
        val card = call(MiniAppTools.OPEN, """{"id":"$l"}""")
        assertEquals("true", card.s("ok"))
        assertTrue(card.s("card").contains("version 1"))
        val html = call(MiniAppTools.OPEN, """{"id":"$l","file":"ui/index.html"}""").s("content")
        assertEquals(LEDGER_HTML, html)

        val r = call(MiniAppTools.SAVE, """{"id":"$l","baseVersion":1,"note":"Add a budget",
            "manifestPatch":[{"op":"add","path":"/tables/entries/columns/budget","value":{"type":"money"}}],
            "files":[{"path":"ui/index.html","edits":[{"find":"</body>","replace":"<p>Budget</p></body>","expect":1}]}]}""")
        assertEquals(r.toString(), "true", r.s("ok"))
        assertEquals("false", r.s("created"))
        assertEquals("2", r.s("version"))
        assertEquals(listOf("add column entries.budget"), r["steps"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertTrue(call(MiniAppTools.OPEN, """{"id":"$l","file":"ui/index.html"}""").s("content").contains("<p>Budget</p>"))
        assertEquals("1", tools.call(MiniAppTools.LIST, none)["apps"]!!.jsonArray.single().jsonObject["tables"]!!.jsonObject.s("entries"))
    }

    @Test fun saveErrorsHaveTheOnPhoneShapes() = runTest {
        val l = savedLedger()
        call(MiniAppTools.RUN, """{"id":"$l","action":"add","params":{"amount":30,"note":"Lunch"}}""")
        fun JsonObject.failed(code: String) {
            assertEquals(toString(), "false", s("ok")); assertEquals(code, s("error")); assertEquals("true", s("recoverable"))
            assertTrue(s("message").isNotBlank())
        }
        call(MiniAppTools.SAVE, """{"id":"$l","baseVersion":7,"note":"x"}""").failed("miniapp_conflict")
        val bad = call(MiniAppTools.SAVE, """{"id":"$l","baseVersion":1,"note":"x",
            "manifestPatch":[{"op":"add","path":"/actions/bad","value":{"title":"Broken","kind":"insert","table":"nope"}}]}""")
        bad.failed("miniapp_invalid")
        assertTrue(bad.s("message"), bad.s("message").contains("nope"))
        call(MiniAppTools.SAVE, """{"id":"$l","baseVersion":1,"note":"x",
            "files":[{"path":"ui/index.html","edits":[{"find":"Text that does not exist","replace":"y","expect":1}]}]}""").failed("miniapp_invalid")
        val drop = """"id":"$l","baseVersion":1,"note":"Remove note","manifestPatch":[{"op":"remove","path":"/tables/entries/columns/note"}]"""
        val refused = call(MiniAppTools.SAVE, "{$drop}")
        refused.failed("miniapp_needs_confirm")
        assertTrue(refused.s("message").contains("entries.note"))
        val ok = call(MiniAppTools.SAVE, """{$drop,"confirmDestructive":true}""")
        assertEquals(ok.toString(), "2", ok.s("version"))
        call(MiniAppTools.SAVE, """{"note":"x","files":[{"path":"ui/index.html","content":"<p></p>"}]}""").failed("miniapp_invalid")
        for (a in listOf("""{"id":"$l"}""", """{"note":"x","files":[{"nope":1}]}""", """{"note":"x","baseVersion":"1"}""", """{"note":"x","manifest":[]}""")) {
            try {
                call(MiniAppTools.SAVE, a)
                fail("$a should be refused")
            } catch (_: RemoteToolError) {
            }
        }
    }

    @Test fun openUnknownAppOrFile() = runTest {
        call(MiniAppTools.OPEN, """{"id":"nope-0000"}""").let { assertEquals("no_app", it.s("error")) }
        val l = ledger(AppOrigin.Imported)
        assertEquals("true", call(MiniAppTools.OPEN, """{"id":"$l"}""").s("imported"))
        call(MiniAppTools.OPEN, """{"id":"$l","file":"ui/none.html"}""").let { assertEquals("miniapp_no_file", it.s("error")) }
    }

    private fun packed(withData: Boolean = false): String {
        val m = parseManifest(LEDGER_JSON).getOrThrow()
        val content = PackageContent(m, mapOf("ui/index.html" to LEDGER_HTML.toByteArray()),
            PackageMeta(ezerVersion = "test", lib = m.lib, note = "A shared ledger", withData = withData), if (withData) byteArrayOf(1) else null)
        return java.util.Base64.getEncoder().encodeToString(MiniAppPackage.export(content))
    }

    @Test fun importInstallsAPackageAsANewImportedApp() = runTest {
        val r = call(MiniAppTools.IMPORT, """{"package":"${packed()}"}""", importing)
        assertEquals(r.toString(), "true", r.s("ok"))
        assertEquals("true", r.s("created"))
        assertEquals("1", r.s("version"))
        val app = importing.call(MiniAppTools.LIST, none)["apps"]!!.jsonArray.single().jsonObject
        assertEquals(r.s("id"), app.s("id"))
        assertEquals("true", app.s("imported"))
        assertTrue(call(MiniAppTools.IMPORT, """{"package":"${packed()}"}""", importing).s("id") != r.s("id"))
        val edit = call(MiniAppTools.SAVE, """{"id":"${r.s("id")}","baseVersion":1,"note":"Rename",
            "manifestPatch":[{"op":"replace","path":"/name","value":"My ledger"}]}""", importing)
        assertEquals(edit.toString(), "2", edit.s("version"))
    }

    @Test fun importRefusesWhatIsNotAPackage() = runTest {
        val garbage = java.util.Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
        val r = call(MiniAppTools.IMPORT, """{"package":"$garbage"}""", importing)
        assertEquals("false", r.s("ok"))
        assertEquals("miniapp_bad_package", r.s("error"))
        try {
            call(MiniAppTools.IMPORT, """{"package":"not base64 ***"}""", importing)
            fail("bad base64 should be refused")
        } catch (_: RemoteToolError) {
        }
        assertEquals("0", importing.call(MiniAppTools.LIST, none).s("count"))
    }

}
