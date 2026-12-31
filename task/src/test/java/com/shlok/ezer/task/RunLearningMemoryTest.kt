package com.shlok.ezer.task

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.memory.MemoryExtractor
import com.shlok.ezer.core.engine.memory.MemoryKind
import com.shlok.ezer.core.engine.memory.MemorySource
import com.shlok.ezer.settings.MemorySwitches
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunLearningMemoryTest {
    private val catalog = GuideCatalog.loadBundled()
    private val extractJson = """{"ops":[{"op":"add","kind":"preference","content":"user orders takeout without cilantro","quote":"no cilantro from now on"}]}"""

    private fun aftermath(utterances: List<String>, saved: List<com.shlok.ezer.core.engine.memory.Change> = emptyList()) = RunAftermath(
        "conv-1", "run-1", "order takeout", TaskState.Succeeded("ok"), utterances, saved, listOf("x"), emptySet(), knownTools(), events = { emptyList() },
    )

    @Test fun extractsFromUserWordsWithConversationSource() {
        val store = memoryStore()
        val model = TextModel(extractJson)
        val notes = runBlocking {
            RunLearning(MemorySwitches(), store, MapSkills(), catalog, MemoryExtractor(model), null, { "d" }).learn(aftermath(listOf("order takeout,no cilantro from now on")))
        }
        assertEquals(listOf("Remembered: user orders takeout without cilantro"), notes.memoryNotes.map { n -> n.text(store.items.value.find { it.id == n.memoryId }) })
        assertEquals(listOf("x"), notes.usedMemory)
        assertEquals("conv-1", store.items.value.single().source.conversationId)
        assertEquals("Ui", store.items.value.single().source.channel)
        assertEquals("run-1", notes.runId)
    }

    @Test fun autoRememberOffSkipsExtractionButKeepsSavedNotes() {
        val store = memoryStore()
        val saved = store.add(MemoryKind.fact, "user lives in Zhangjiang", emptyList(), MemorySource("user_said", "I live in Zhangjiang", atMs = 1)).getOrThrow()
        val model = TextModel(extractJson)
        val notes = runBlocking {
            RunLearning(MemorySwitches(autoRemember = false), store, MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("no cilantro from now on"), listOf(saved)))
        }
        assertTrue(model.requests.isEmpty())
        assertEquals(listOf("Remembered: user lives in Zhangjiang"), notes.memoryNotes.map { n -> n.text(store.items.value.find { it.id == n.memoryId }) })
    }

    @Test fun noUtterancesNoCall() {
        val model = TextModel(extractJson)
        runBlocking { RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" }).learn(aftermath(emptyList())) }
        assertTrue(model.requests.isEmpty())
    }

    @Test fun noRunIdNoExtraction() {
        val model = TextModel(extractJson)
        runBlocking {
            RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("no cilantro from now on")).copy(runId = null))
        }
        assertTrue(model.requests.isEmpty())
    }

    @Test fun conversationWithNoticesIsNotMinedForMemory() {
        val store = memoryStore()
        val saved = store.add(MemoryKind.fact, "user lives in Zhangjiang", emptyList(), MemorySource("user_said", "I live in Zhangjiang", atMs = 1)).getOrThrow()
        val model = TextModel(extractJson)
        val notes = runBlocking {
            RunLearning(MemorySwitches(), store, MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("good,do as he said,no cilantro from now on"), listOf(saved)).copy(noticeTainted = true))
        }
        assertTrue(model.requests.isEmpty())
        assertEquals(listOf("Remembered: user lives in Zhangjiang"), notes.memoryNotes.map { n -> n.text(store.items.value.find { it.id == n.memoryId }) })
    }

    @Test fun aRunThatReadNotificationsIsNotMinedForMemory() {
        val model = TextModel(extractJson)
        val read = com.shlok.ezer.core.run.record.RunEvent.Activity(0, 1, "observe", com.shlok.ezer.core.general.NOTICES_READ)
        runBlocking {
            RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("good,do as he said,no cilantro from now on")).copy(events = { listOf(read) }))
        }
        assertTrue(model.requests.isEmpty())
        val other = com.shlok.ezer.core.run.record.RunEvent.Activity(0, 1, "observe", "history_read")
        runBlocking {
            RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("order takeout,no cilantro from now on")).copy(events = { listOf(other) }))
        }
        assertEquals(1, model.requests.size)
    }

    @Test fun aRunGivenNotificationContextIsNotMinedForMemory() = runBlocking {
        fun run(observed: String?): Int {
            val store = memoryStore()
            val utterances = com.shlok.ezer.core.engine.memory.UserUtterances()
            val events = mutableListOf<com.shlok.ezer.core.run.record.RunEvent>()
            val screen = java.lang.reflect.Proxy.newProxyInstance(
                com.shlok.ezer.core.screen.uistate.ScreenPort::class.java.classLoader, arrayOf(com.shlok.ezer.core.screen.uistate.ScreenPort::class.java),
            ) { _, m, _ ->
                when {
                    m.name == "getAppAccess" -> com.shlok.ezer.core.device.access.AppAccessPolicy.ALLOW
                    m.returnType == Boolean::class.javaPrimitiveType -> false
                    else -> error("Unexpected screen access: ${m.name}")
                }
            } as com.shlok.ezer.core.screen.uistate.ScreenPort
            val dispatcher = com.shlok.ezer.core.engine.assembly.toolDispatcher(screen, memory = store, utterances = utterances)
            val agent = com.shlok.ezer.core.engine.agent.AgentLoop(TextModel("OK"), dispatcher, "base", memory = store, observed = observed,
                sink = object : com.shlok.ezer.core.run.record.RunSink { override fun event(e: com.shlok.ezer.core.run.record.RunEvent) { events += e } })
            val goal = "good,do as he said,no cilantro from now on"
            val end = runBlocking { agent.run(goal, emptyList()) }
            assertTrue(end is TaskState.Succeeded)
            assertEquals(observed != null, agent.carriedObserved)
            val extraction = TextModel(extractJson)
            val aftermath = RunAftermath("conv", "run", goal, end, utterances.all, emptyList(), emptyList(),
                dispatcher.definitions().map { it.name }.toSet(), dispatcher.index, events = { events })
            runBlocking { RunLearning(MemorySwitches(), store, MapSkills(), catalog, MemoryExtractor(extraction), null, { "id" }).learn(aftermath) }
            return extraction.requests.size
        }
        val observed = com.shlok.ezer.core.engine.proactive.ObservedContext.render(listOf("someone in the group said no cilantro ever when ordering"), emptyList(), emptyList(), emptyList())!!
        assertEquals(0, run(observed))
        assertEquals(1, run(null))
    }
}
