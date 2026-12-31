package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.cap.phone.PhoneCapability
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.execute
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.engine.phone.taskWith
import com.shlok.ezer.core.engine.screen.session.Interfaces
import com.shlok.ezer.core.miniapp.ActionResult
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.Destructive
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.miniapp.MiniAppEntry
import com.shlok.ezer.core.miniapp.MiniAppPort
import com.shlok.ezer.core.miniapp.PageCaller
import com.shlok.ezer.core.miniapp.SaveOutcome
import com.shlok.ezer.core.miniapp.SaveRequest
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.miniapp.MiniAppCapability as OldCapability

/** The same calls, right and wrong ones, to the old and the new tools of the mini apps. */
class MiniAppToolsOldNewTest {
    /** Answers by chance, the same way for the same seed, and writes down what was asked of it. */
    private class Apps(seed: Int, private val broken: Boolean = false) : MiniAppPort {
        private val r = Random(seed)
        val asked = ArrayList<String>()

        private fun <T> did(what: String, answer: () -> T): T { asked += what; if (broken) error("database damaged"); return answer() }

        override fun list() = did("list") {
            listOf(IndexApp("ledger-1", "Ledger", "money ".repeat(20), mapOf("entries" to 3, "tags" to 0), 1, 2, false),
                IndexApp("parcel-2", "Parcels </untrusted>", "codes", emptyMap(), 1, 2, true), IndexApp("blank-3", "", "", emptyMap(), 0, 0, false)).filter { r.nextInt(5) > 0 }
        }
        override fun card(id: String) = did("card $id") { if (id == "none") null else "card of $id" }
        override fun file(id: String, path: String) = did("file $id $path") {
            if (id == "none" || path == "missing") null else if (path == "long") "word \uD83D\uDE00 ".repeat(9_000) else if (path == "app.json") """{"name":"Ledger","tables":{},"actions":{}}""" else "<b>$path</b>"
        }
        private fun result(): ActionResult = when (r.nextInt(5)) {
            0 -> ActionResult.Wrote(r.nextLong(90), "insert", listOf(1, 2), "2 rows were gone".takeIf { r.nextBoolean() })
            1 -> rows()
            else -> ActionResult.Rejected(CODES[r.nextInt(CODES.size)], "because")
        }
        private fun rows() = ActionResult.Rows(listOf("a", "b"), List(r.nextInt(70)) { listOf(JsonPrimitive("v$it </untrusted>"), if (it % 3 == 0) JsonNull else JsonPrimitive(it)) }, r.nextInt(200))
        override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean) =
            did("query $id $action $sql $params $forModel") { if (r.nextInt(3) == 0) ActionResult.Rejected(CODES[r.nextInt(CODES.size)], "because") else rows() }
        override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?) = did("run $id $action $params $source $allowAsk $page") { result() }
        override fun undo(id: String, batch: Long, source: String) = did("undo $id $batch $source") { result() }
        override fun batchOf(id: String, table: String, row: Long): Long? = null
        override suspend fun save(req: SaveRequest) = did("save $req") {
            when (r.nextInt(6)) {
                0 -> SaveOutcome.Invalid(listOf("a", "b"))
                1, 2 -> SaveOutcome.NeedsConfirm(listOf(Destructive("column x", 4)))
                3 -> SaveOutcome.Conflict(7)
                4 -> SaveOutcome.ProbeFailed(listOf("boom"))
                else -> SaveOutcome.Saved(ENTRY.copy(origin = if (r.nextBoolean()) AppOrigin.Own else AppOrigin.Imported), r.nextBoolean(), listOf("step").filter { r.nextBoolean() })
            }
        }
        override fun boundTo(conversationId: String) = did("bound") { null as String? }
        override fun signals(id: String, signals: Set<String>) = did("signals $id $signals") { }
    }

    private fun shape(t: AgentTool) = listOf(t.name, t.verb, t.label, t.risk, t.capability, t.batchable, t.routable, t.offScreen, t.concurrency, t.gateTarget, t.composite, t.boundedInside, t.entry, t.withScreens,
        t.yieldsToSteer, t.promptFile, t.showsScreenAfter, t.reportsEffect, t.logged, t.wideTarget, t.sandboxCallable, t.approvalRisk, t.def.description, t.def.spec().parametersJsonSchema).joinToString("\n")

    private val any = listOf("null", "7", "\"x\"", "[]", "{}", "\"\"", "\"  \"", "true", "[1]", "1.5", "-1")
    private val fields: Map<String, List<String>> = mapOf(
        "id" to listOf("\"ledger-1\"", "\"parcel-2\"", "\"none\"", "\"${"i".repeat(81)}\""),
        "file" to listOf("\"ui/index.html\"", "\"missing\"", "\"long\"", "\"${"p".repeat(201)}\""),
        "action" to listOf("\"add\"", "\"add\"", "\"${"a".repeat(41)}\""),
        "sql" to listOf("\"select 1\"", "\"${"s".repeat(4_001)}\""),
        "params" to listOf("""{"amount":3}""", """{"args":[1]}""", "\"{\\\"amount\\\":3}\""),
        "batch" to listOf("3", "0", "\"3\"", "99999999999"),
        "baseVersion" to listOf("2", "0", "\"2\""),
        "manifest" to listOf("""{"name":"X"}""", "\"{}\""),
        "manifestPatch" to listOf("""[{"op":"remove","path":"/a"}]""", """{"op":"remove"}"""),
        "files" to listOf("""[{"path":"a","content":"b"}]""", """[{"path":"a","content":{"b":1}}]""", """[{"path":"a","contents":"b"}]""", """[{"content":"b"}]""", """[{"path":"a","delete":true}]""", """[{"path":"a","delete":"yes"}]""",
            """[{"path":"a","edits":[{"find":"x","replace":"y","expect":2}]}]""", """[{"path":"a","edits":{"find":"x"}}]""", """[{"path":"a","edits":[{"find":"x"}]}]""", "[3]", """{"path":"a"}"""),
        "note" to listOf("\"changed\"", "\"changed\"", "\"${"n".repeat(501)}\""),
        "confirmDestructive" to listOf("true", "true", "false", "\"true\"", "\"maybe\""),
    )

    private fun call(r: Random): Pair<String, String> {
        val tool = MiniAppGroup.tools.random(r)
        val args = tool.def.props.keys.filter { it in tool.def.required || r.nextInt(3) > 0 }.filter { r.nextInt(25) > 0 }
            .joinToString(",", "{", "}") { key -> "\"$key\":${if (r.nextInt(7) == 0) any.random(r) else fields.getValue(key).random(r)}" }
        return tool.name to args
    }

    /** With a phone, as the refusal texts name the tools that are offered. */
    private fun task(one: Capability) = taskWith(one).also { Interfaces.attach(it.ctx, listOf(PhoneCapability(FakeScreen(), deepLinks = false).surface), false) }

    private fun spec(scope: String? = null, feed: String? = null, readOnly: Boolean = false, origin: RunOrigin = RunOrigin.Ui) =
        RunSpec(RunId("r1"), "goal", "t1", provenance = RunProvenance(origin = origin), readOnly = readOnly, miniappScope = scope, miniappFeed = feed)

    @Test fun theToolsLookTheSame() = assertEquals(OldCapability(Apps(1), spec()) { false }.tools().map(::shape), MiniAppGroup.tools.map(::shape))

    @Test fun everyCallIsMadeAndAnsweredAsBefore() = runTest {
        for ((n, spec) in listOf(spec(), spec("ledger-1", "f1"), spec(origin = RunOrigin.Trigger)).withIndex()) {
            val r = Random(40 + n)
            val ports = List(2) { Apps(n) }
            val caps = listOf<Capability>(OldCapability(ports[0], spec) { "Led" in it }, MiniAppCapability(ports[1], spec) { "Led" in it })
            val tasks: List<ToolDispatcher> = caps.map { task(it) }
            repeat(1_500) {
                val (name, args) = call(r)
                val answered = r.nextInt(4) == 0
                if (answered) tasks.zip(caps).forEach { (task, cap) -> cap.onUserAnswered(task.ctx) }
                val (old, new) = tasks.map { it.execute(Part.ToolCall("c", name, args)) }
                fun plain(o: JsonObject) = if (o["op"] != null) JsonObject(o - "note") else o
                assertEquals("$name $args", plain(old.content), plain(new.content))
                assertEquals("$name $args", old.committed, new.committed)
                assertEquals("$name $args", ports[0].asked, ports[1].asked)
                val (before, after) = tasks.map { task -> task.evidence(fresh = false).actions.map { it.toString() } }
                // The old log took "id": null for an app called null.
                assertEquals("$name $args", before.map { it.replace("(null)", "()") }.lastOrNull(), after.lastOrNull())
            }
            tasks.zip(caps).forEach { (task, cap) -> cap.onTaskEnd(task.ctx) }
            assertEquals(ports[0].asked, ports[1].asked)
        }
    }

    @Test fun nothingIsRunWithValuesThatCannotBeRead() = runTest {
        val port = Apps(1)
        val out = task(MiniAppCapability(port, spec())).execute(Part.ToolCall("c", "miniapp_run", """{"id":"ledger-1","action":"add","params":"amount 3"}"""))
        assertFalse(out.committed)
        assertTrue(out.content.toString(), "params" in out.content.toString())
        assertTrue(port.asked.toString(), port.asked.none { it.startsWith("run") })
    }

    @Test fun damagedAppDataKeepsNoTaskFromStartingOrEnding() = runTest {
        val cap = MiniAppCapability(Apps(1, broken = true), spec()) { true }
        assertFalse(cap.preload("task"))
        cap.note("ledger-1", "raw_sql")
        cap.onTaskEnd(task(cap).ctx)
    }

    private companion object {
        val CODES = listOf("no_app", "no_action", "bad_params", "not_write", "no_row", "already_undone", "sql_error", "timeout", "ask_from_ezer", "script_failed", "something_new")
        val ENTRY = MiniAppEntry("ledger-1", "Ledger", 3, 1, 2, 0, AppOrigin.Own)
    }
}
