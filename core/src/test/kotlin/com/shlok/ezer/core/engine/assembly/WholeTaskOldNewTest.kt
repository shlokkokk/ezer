package com.shlok.ezer.core.engine.assembly

import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.engine.assembly.toolDispatcher as newDispatcher
import com.shlok.ezer.core.engine.tool.ToolDispatcher as NewDispatcher
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.general.SEVERAL_LOOKUPS
import com.shlok.ezer.core.engine.general.withFormerGeneral
import com.shlok.ezer.core.engine.general.without
import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.general.GeneralGroup
import com.shlok.ezer.core.engine.knowledge.ScriptEntry
import com.shlok.ezer.core.engine.memory.MemoryPersistence
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.ProfileBackend
import com.shlok.ezer.core.engine.memory.ProfileStore
import com.shlok.ezer.core.engine.memory.TaskMemoryPersistence
import com.shlok.ezer.core.engine.memory.TaskMemoryStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.proactive.NoticeSource
import com.shlok.ezer.core.engine.skills.InMemoryPersonalSkills
import com.shlok.ezer.core.engine.skills.SkillFetch
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.ChildRunHost
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.run.record.RunRecords
import com.shlok.ezer.core.engine.screen.user.UserScreenSource
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.self.SelfConfig
import com.shlok.ezer.core.self.SelfPort
import com.shlok.ezer.core.tool.ActionPass
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.readOnly
import com.shlok.ezer.core.tool.writesScreen
import com.shlok.ezer.core.trigger.ScheduleAdmin
import com.shlok.ezer.core.trigger.Scheduled
import java.lang.reflect.Proxy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** The dispatcher the app really builds, with everything on, next to the same one with the general tools of before. */
class WholeTaskOldNewTest {
    private inline fun <reified T> stub(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ -> error(m.name) } as T

    private val said = UserUtterances()
    private val own = InMemoryPersonalSkills()

    /** Every guide with scripts brings one that runs and one that does not. */
    private fun sandbox() = FakeSandbox().apply {
        val library = GuideCatalog.loadBundled()
        library.items.map(library::scriptSource).filter { it.isNotEmpty() }.forEach { manifests[it] = listOf(ScriptEntry("scripts/a.py", true), ScriptEntry("scripts/b.py", true, network = true), ScriptEntry("c.sh", false, reason = "too new")) }
    }

    private fun task(run: RunSpec, web: Boolean, scripts: Boolean = false): NewDispatcher = newDispatcher(
        FakeScreen(), visionEnabled = true, runSpec = run, conversationId = "chat", utterances = said, skills = GuideCatalog.withPersonal(GuideCatalog.loadBundled(), own),
        web = if (web) com.shlok.ezer.core.engine.web.FakeWebPort() else null, sandbox = if (scripts) sandbox() else null,
        personalSkills = own, skillFetch = SkillFetch(okhttp3.OkHttpClient()), memory = MemoryStore(stub<MemoryPersistence>(), { 1L }, { "m" }),
        profile = ProfileStore(stub<ProfileBackend>(), { 1L }, { "p" }), taskMemory = TaskMemoryStore(stub<TaskMemoryPersistence>(), { 1L }, { "t" }),
        runRecords = stub<RunRecords>(), notices = stub<NoticeSource>(), webSearch = stub<WebSearch>(), webFetch = stub<WebFetch>(),
        scheduleTrigger = { Scheduled(true) }, scheduleAdmin = stub<ScheduleAdmin>(), childHost = stub<ChildRunHost>(), selfConfig = stub<SelfConfig>(),
        self = stub<SelfPort>(), selfOperate = stub<SelfPort>(), userScreens = stub<UserScreenSource>(),
    )

    private fun before(run: RunSpec, web: Boolean, scripts: Boolean = false): ToolDispatcher = toolDispatcher(
        FakeScreen(), visionEnabled = true, runSpec = run, conversationId = "chat", utterances = said, skills = GuideCatalog.withPersonal(GuideCatalog.loadBundled(), own),
        web = if (web) com.shlok.ezer.core.engine.web.FakeWebPort() else null, sandbox = if (scripts) sandbox() else null,
        personalSkills = own, skillFetch = SkillFetch(okhttp3.OkHttpClient()), memory = MemoryStore(stub<MemoryPersistence>(), { 1L }, { "m" }),
        profile = ProfileStore(stub<ProfileBackend>(), { 1L }, { "p" }), taskMemory = TaskMemoryStore(stub<TaskMemoryPersistence>(), { 1L }, { "t" }),
        runRecords = stub<RunRecords>(), notices = stub<NoticeSource>(), webSearch = stub<WebSearch>(), webFetch = stub<WebFetch>(),
        scheduleTrigger = { Scheduled(true) }, scheduleAdmin = stub<ScheduleAdmin>(), childHost = stub<ChildRunHost>(), selfConfig = stub<SelfConfig>(),
        self = stub<SelfPort>(), selfOperate = stub<SelfPort>(), userScreens = stub<UserScreenSource>(),
    ).withFormerGeneral()

    private fun asked(web: Boolean) = listOf(JsonObject(emptyMap())) + listOf("create", "list", "edit", "pause", "resume", "delete", "run_now", "reschedule").map { JsonObject(mapOf("op" to JsonPrimitive(it))) } +
        listOf("https://a.example.com/x?y=1", "nonsense").map { JsonObject(mapOf("url" to JsonPrimitive(it))) } + JsonObject(mapOf("op" to JsonPrimitive("add"), "host" to JsonPrimitive("a.com"), "query" to JsonPrimitive("tea"))) +
        listOf("web", "phone").filter { web }.map { JsonObject(mapOf("surface" to JsonPrimitive(it))) }

    private fun facts(tool: AgentTool?, ctx: ToolContext, web: Boolean) = tool!!.let { t -> listOf(
        t.name, t.verb, t.capability, t.risk, t.label, t.offScreen, t.batchable, t.routable, t.yieldsToSteer, t.boundedInside, t.composite, t.withScreens, t.entry, t.sandboxCallable,
        t.gateTarget, t.logged, t.readOnly, t.writesScreen, t.def.ownReason, t.reportsEffect, t.showsScreenAfter, t.wideTarget,
        asked(web).map { listOf(t.approvalRisk(it), t.askFirst(it), t.recipient(it), t.readOnly(it), t.aimAt(it), t.logTarget(it, ToolExecution(JsonObject(emptyMap())), ctx), t.logTyped(it, ToolExecution(JsonObject(emptyMap())))) },
    ).joinToString("\n") }

    @Test fun everyKindOfTaskHasTheSameTools() {
        val turns = listOf(Turn("t", "Hello", "Hi", runId = "a"))
        for (origin in RunOrigin.entries) for (there in Attendance.entries) for (readOnly in listOf(false, true)) for (guest in listOf(false, true)) for (web in listOf(false, true)) {
            val run = RunSpec(RunId("r"), "goal", "chat", priorTurns = turns, provenance = RunProvenance(origin, there), readOnly = readOnly, guest = guest)
            val now = task(run, web); val was = before(run, web)
            assertEquals("$run", was.definitions().joinToString("\n") { "$it" }, now.definitions().joinToString("\n") { spec -> "${SEVERAL_LOOKUPS[spec.name]?.let { without(spec, it) } ?: spec}" })
            for (name in was.definitions().map { it.name }) assertEquals("$run", facts(was.declared(name), was.ctx, web), facts(now.declared(name), now.ctx, web))
            assertEquals(was.batchable(), now.batchable())
            for (tool in GeneralGroup.tools) was.verb(tool.name)?.let { assertEquals(it, now.verb(tool.name)) }
        }
    }

    @Test fun aToolWithoutItsPartIsStillKnownByName() {
        val now = newDispatcher(FakeScreen()); val was = toolDispatcher(FakeScreen()).withFormerGeneral(RunSpec(RunId("r"), "goal", "chat"))
        for (tool in GeneralGroup.tools) assertEquals(was.verb(tool.name), now.verb(tool.name))
        assertEquals(was.definitions(), now.definitions())
    }

    @Test fun aGuideStillSaysWhichScriptsItBrings() = runTest {
        val run = RunSpec(RunId("r"), "goal", "chat")
        val now = task(run, web = true, scripts = true); val was = before(run, web = true, scripts = true)
        var with = 0
        for (info in GuideCatalog.loadBundled().items) for (tool in listOf("knowledge_read", "skill_read")) {
            val call = Part.ToolCall("c", tool, "{\"name\":\"${info.name}\"}")
            val before = was.execute(call, ActionPass()).content
            assertEquals(before.toString(), now.execute(call, ActionPass()).content.toString())
            if ("scripts" in before) with++
        }
        assertEquals(true, with > 0)
    }
}
