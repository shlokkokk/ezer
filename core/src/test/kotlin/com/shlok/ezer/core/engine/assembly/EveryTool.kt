package com.shlok.ezer.core.engine.assembly

import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.engine.general.withFormerGeneral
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
import com.shlok.ezer.core.sandbox.SandboxPort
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

private inline fun <reified T> stub(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ -> error(m.name) } as T

/** A task that has every part there is. The parts themselves can do nothing. */
internal fun fullTask(run: RunSpec = RunSpec(RunId("r"), "goal", "chat", priorTurns = listOf(Turn("t", "Hello", "Hi", runId = "a"))), web: Boolean = true, scripts: SandboxPort? = null): ToolDispatcher {
    val own = InMemoryPersonalSkills(); val said = UserUtterances()
    return toolDispatcher(
        FakeScreen(), visionEnabled = true, runSpec = run, conversationId = "chat", utterances = said, skills = GuideCatalog.withPersonal(GuideCatalog.loadBundled(), own),
        web = if (web) com.shlok.ezer.core.engine.web.FakeWebPort() else null, sandbox = scripts,
        personalSkills = own, skillFetch = SkillFetch(okhttp3.OkHttpClient()), memory = MemoryStore(stub<MemoryPersistence>(), { 1L }, { "m" }),
        profile = ProfileStore(stub<ProfileBackend>(), { 1L }, { "p" }), taskMemory = TaskMemoryStore(stub<TaskMemoryPersistence>(), { 1L }, { "t" }),
        runRecords = stub<RunRecords>(), notices = stub<NoticeSource>(), webSearch = stub<WebSearch>(), webFetch = stub<WebFetch>(),
        scheduleTrigger = { Scheduled(true) }, scheduleAdmin = stub<ScheduleAdmin>(), childHost = stub<ChildRunHost>(), selfConfig = stub<SelfConfig>(),
        self = stub<SelfPort>(), selfOperate = stub<SelfPort>(), userScreens = stub<UserScreenSource>(),
    )
}

/** All tools with everything they say about themselves. In the app the general ones only exist inside a task. */
internal fun everyTool(): List<AgentTool> {
    val task = fullTask()
    return allTools().map { if (it is KnownTool) task.declared(it.name)!! else it }
}

class KnownGeneralTest {
    @Test fun `what is known about a tool is what it says itself`() {
        val task = fullTask()
        for (known in KnownGeneral.all) {
            val real = task.declared(known.name)!!
            assertEquals(known.name, listOf(real.verb, real.label, real.risk, real.offScreen, real.batchable), listOf(known.verb, known.label, known.risk, known.offScreen, known.batchable))
        }
        assertEquals(task.definitions().map { it.name }.filter { task.declared(it)!!.capability == null && it != "view_past_screens" && it != "view_user_screen" }, KnownGeneral.all.map { it.name })
    }
}
