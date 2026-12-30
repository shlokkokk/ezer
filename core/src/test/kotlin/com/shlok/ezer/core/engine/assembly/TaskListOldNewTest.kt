package com.shlok.ezer.core.engine.assembly

import com.shlok.ezer.core.assembly.DeskToolIndex
import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.engine.general.AskForListTool
import com.shlok.ezer.core.engine.general.MemoryDesk
import com.shlok.ezer.core.engine.general.OldNew
import com.shlok.ezer.core.engine.general.PlanDesk
import com.shlok.ezer.core.engine.general.ScreenChoice
import com.shlok.ezer.core.engine.general.withFormerGeneral
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.memory.MemoryPersistence
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.ProfileBackend
import com.shlok.ezer.core.engine.memory.ProfileStore
import com.shlok.ezer.core.engine.memory.TaskMemoryPersistence
import com.shlok.ezer.core.engine.memory.TaskMemoryStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.skills.InMemoryPersonalSkills
import com.shlok.ezer.core.engine.skills.SkillFetch
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.engine.proactive.NoticeSource
import com.shlok.ezer.core.run.Attendance
import com.shlok.ezer.core.run.ChildRunHost
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.agent.Turn
import com.shlok.ezer.core.run.record.RunRecords
import com.shlok.ezer.core.search.WebFetch
import com.shlok.ezer.core.search.WebSearch
import com.shlok.ezer.core.self.SelfConfig
import com.shlok.ezer.core.self.SelfPort
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.trigger.ScheduleAdmin
import com.shlok.ezer.core.trigger.Scheduled
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

/** Which general tools a task gets and in which order, for every kind of task, side by side. */
class TaskListOldNewTest {
    /** Something nobody calls here. */
    private inline fun <reified T> stub(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, _ -> error(m.name) } as T

    private object OneScreen : ScreenChoice {
        override val kinds = listOf("phone")
        override val current = "phone"
        override suspend fun inFront(kind: String?) = "com.x"
    }

    private val said = UserUtterances()
    private val own = InMemoryPersonalSkills()
    private val library = GuideCatalog.withPersonal(GuideCatalog.loadBundled(), own)
    private val fetch = SkillFetch(okhttp3.OkHttpClient())
    private val memory = MemoryStore(stub<MemoryPersistence>(), { 1L }, { "m" })
    private val profile = ProfileStore(stub<ProfileBackend>(), { 1L }, { "p" })
    private val tasks = TaskMemoryStore(stub<TaskMemoryPersistence>(), { 1L }, { "t" })
    private val records = stub<RunRecords>(); private val notices = stub<NoticeSource>(); private val search = stub<WebSearch>(); private val page = stub<WebFetch>()
    private val admin = stub<ScheduleAdmin>(); private val children = stub<ChildRunHost>(); private val config = stub<SelfConfig>(); private val self = stub<SelfPort>()
    private val screenTools = setOf("view_past_screens", "view_user_screen", "do_steps", "do_each")

    private fun compare(run: RunSpec, all: Boolean) {
        val old = toolDispatcher(FakeScreen(), runSpec = run, conversationId = "chat", utterances = said, skills = library, personalSkills = own.takeIf { all }, skillFetch = fetch.takeIf { all }, memory = memory.takeIf { all }, profile = profile.takeIf { all },
            taskMemory = tasks.takeIf { all }, runRecords = records.takeIf { all }, notices = notices.takeIf { all }, webSearch = search.takeIf { all }, webFetch = page.takeIf { all }, scheduleTrigger = if (all) { _ -> Scheduled(true) } else null,
            scheduleAdmin = admin.takeIf { all }, childHost = children.takeIf { all }, selfConfig = config.takeIf { all }, self = self, selfOperate = self.takeIf { all }).withFormerGeneral()
        val parts = GeneralParts(run, OneScreen, said, { emptySet() }, library = library, ownSkills = own.takeIf { all }, skillFetch = fetch.takeIf { all }, memory = if (all) MemoryDesk(memory, said, "chat", "Ui") {} else null, profile = profile.takeIf { all },
            tasks = tasks.takeIf { all }, records = records.takeIf { all }, notices = notices.takeIf { all }, webSearch = search.takeIf { all }, webFetch = page.takeIf { all }, plans = PlanDesk("chat", if (all) { _ -> Scheduled(true) } else null, admin.takeIf { all }, { null }, { false }),
            helpers = children.takeIf { all }, settings = config.takeIf { all }, self = self, selfOperate = self.takeIf { all })
        val before = old.definitions().map { it.name }.filter { !it.startsWith("phone_") && it !in screenTools }
        assertEquals("$run all=$all", before.joinToString("\n"), parts.tools().joinToString("\n") { it.name })
    }

    @Test fun `every kind of task gets the same tools in the same order`() {
        val turns = listOf(Turn("t", "Hello", "Hi", runId = "a"))
        for (all in listOf(true, false)) for (origin in RunOrigin.entries) for (there in Attendance.entries) for (readOnly in listOf(false, true)) for (guest in listOf(false, true)) for (group in listOf(false, true))
            compare(RunSpec(RunId("r"), "goal", "chat", priorTurns = turns, provenance = RunProvenance(origin, there, group), readOnly = readOnly, guest = guest), all)
        compare(RunSpec(RunId("r"), "goal", "chat"), true)
        compare(RunSpec(RunId("r"), "goal", "chat", priorTurns = turns.map { it.copy(runId = null) }), true)
    }

    @Test fun `one question for several messages is the same`() = runTest {
        val b = OldNew(toolDispatcher(FakeScreen()), listOf(AskForListTool { it }))
        b.sheets()
        fun people(n: Int, text: String = "hi") = (1..n).joinToString(",", "[", "]") { "{\"to\":\"P$it\",\"text\":\"$text\"}" }
        for (app in listOf("\"com.x\"", "\"sms\"", "\" sms \"", "\" \"", "null", "3")) b.call("ask_for_list", "{\"app\":$app,\"messages\":${people(2)}}")
        for (m in listOf(people(0), people(1), people(2), people(30), people(31), people(30, "t".repeat(200)), "null", "3", "[3,4]", "[{\"to\":\"a\"},{\"to\":\"b\",\"text\":\"x\"}]", "[{\"to\":\" a \",\"text\":\" x \"},{\"to\":\"b\",\"text\":\"x\"}]", "[{\"to\":\"a\",\"text\":\"x\"},{\"to\":\"a\",\"text\":\"x\"}]",
            "[{\"to\":\"a\",\"text\":\" \"},{\"to\":\"b\",\"text\":\"x\"}]")) b.call("ask_for_list", "{\"app\":\"com.x\",\"messages\":$m}")
        b.call("ask_for_list", "{}")
        b.expect()
    }

    @Test fun `the one who hands work on reads the same words`() {
        assertEquals(DeskToolIndex.knownCapabilities(), DeskList.GROUPS.keys)
        for ((id, words) in DeskList.GROUPS) assertEquals(DeskToolIndex.label(id), words)
        val general = GeneralParts(null, OneScreen, said, { emptySet() }, library = library, ownSkills = own, skillFetch = fetch, memory = MemoryDesk(memory, said, "chat", "Ui") {}, profile = profile, tasks = tasks, records = records, notices = notices, webSearch = search, webFetch = page,
            plans = PlanDesk("chat", { Scheduled(true) }, admin, { null }, { false }), helpers = children, settings = config, self = self, selfOperate = self).tools().map { it.name }
        val now = DeskList.text(GeneralParts(null, OneScreen, said, { emptySet() }, library = library, self = self).tools())
        assertEquals(DeskToolIndex.text.lines().take(3), now.lines().take(3))
        val before = DeskToolIndex.text.split("\n\n")[1].lines().drop(1).map { it.removePrefix("- ") }.filter { it !in screenTools && it != "history_read" && it != "spawn_agent" }
        assertEquals(before, general.filter { it != "spawn_agent" })
    }
}
