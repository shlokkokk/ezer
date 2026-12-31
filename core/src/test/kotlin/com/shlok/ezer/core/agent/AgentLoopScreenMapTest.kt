package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.ContextCompressor
import com.shlok.ezer.core.engine.agent.context.ContextKind
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.KnowledgeEntry
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.knowledge.Surface
import com.shlok.ezer.core.engine.screen.map.ScreenGraph
import com.shlok.ezer.core.engine.screen.map.ScreenMapStore
import com.shlok.ezer.core.engine.screen.map.ScreenNode
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class MapScreen(private val els: List<UiElement>, private val pkg: String = "p.a") : ScreenPort by FakeScreen() {
    var peekCount = 0
    override suspend fun snapshot() = ScreenSnapshot("s", pkg, els, 1080, 2400)
    override suspend fun peek(): ScreenSnapshot {
        peekCount++
        return ScreenSnapshot("peek", pkg, els, 1080, 2400)
    }
}

private class MemMapStore(private val graphs: Map<String, ScreenGraph>) : ScreenMapStore {
    override fun load(app: String) = graphs[app]
    override fun save(app: String, graph: ScreenGraph) {}
    override fun apps() = graphs.keys.toList()
}

class AgentLoopScreenMapTest {
    private val graph = ScreenGraph("p.a", mapOf(
        "home" to ScreenNode("home", "p.a", anchors = mapOf("Home" to 1, "Me" to 1)),
        "search" to ScreenNode("search", "p.a", anchors = mapOf("Search" to 1, "Results" to 1)),
    ))

    private fun el(id: String, name: String) =
        UiElement(id, "text", name, 100, 100, listOf(0, 0, 999, 60), null, true, false, false)

    private fun call(name: String, args: String = "{}") = Part.ToolCall("k$name${args.hashCode()}", name, args)
    private fun reply(vararg c: Part.ToolCall) = com.shlok.ezer.core.model.ModelReply(
        c.toList(), com.shlok.ezer.core.model.StopReason.ToolUse, null)

    private fun run(screen: ScreenPort, store: ScreenMapStore?, vararg script: Any): List<Message> {
        val knowledge = KnowledgeStore(listOf(KnowledgeEntry("alpha", "alpha", Surface.Android, listOf("p.a"),
            emptyList(), listOf("alpha"), null, "", "APP.md body")))
        val model = FakeModel(*script)
        runBlocking { AgentLoop(model, toolDispatcher(screen), "B", knowledge = knowledge, screenMaps = store).run("Whatever") }
        return model.requests.last()
    }

    private fun List<Message>.screenMaps() = filter { ContextBuilder.kindOf(it) == ContextKind.ScreenMap }
        .map { "${ContextBuilder.sourceOf(it)}\n${ContextBuilder.bodyOf(it)}" }

    private val finish = com.shlok.ezer.core.testing.answerReply("ok")

    @Test fun injectsScreenMapAfterAppKnowledgeOnForeground() {
        val msgs = run(MapScreen(listOf(el("@h", "Home"), el("@m", "Me"))), MemMapStore(mapOf("p.a" to graph)),
            reply(call("phone_observe")), reply(call("phone_list_elements")), finish)
        assertTrue(msgs.refs().toString(), msgs.refs().any { it.contains("APP.md body") })
        val maps = msgs.screenMaps()
        assertEquals(1, maps.size)
        val map = maps.single()
        assertTrue(map.contains("Screens (2)"))
        assertTrue(map.contains("Home"))
        assertTrue(map.contains("Me"))
        assertTrue(map.contains("Search"))
        assertTrue(map.contains("Results"))
        assertTrue(map.contains("Currently on the \""))
    }

    @Test fun noScreenMapWhenNoGraph() {
        val msgs = run(MapScreen(listOf(el("@h", "Home"))), MemMapStore(emptyMap()),
            reply(call("phone_observe")), reply(call("phone_list_elements")), finish)
        assertTrue(msgs.refs().any { it.contains("APP.md body") })
        assertEquals(0, msgs.screenMaps().size)
    }

    @Test fun noScreenMapWhenScreenUnreadable() {
        val unreadable = object : ScreenPort by FakeScreen() {
            override suspend fun peek(): ScreenSnapshot = throw RuntimeException("unreadable")
        }
        val msgs = run(unreadable, MemMapStore(mapOf("p.a" to graph)),
            reply(call("phone_observe")), reply(call("phone_list_elements")), finish)
        assertEquals(0, msgs.screenMaps().size)
    }

    @Test fun doesNotReReadScreenAfterInjection() {
        val screen = MapScreen(listOf(el("@h", "Home"), el("@m", "Me")))
        val msgs = run(screen, MemMapStore(mapOf("p.a" to graph)),
            reply(call("phone_observe")), reply(call("phone_list_elements")), finish)
        assertEquals(1, msgs.screenMaps().size)
        assertEquals(1, screen.peekCount)
    }

    @Test fun screenMapSurvivesCompression() {
        val model = FakeModel(reply(call("phone_observe")),
            *(1..15).map { reply(call("wait", """{"seconds":${it / 10.0}}""")) }.toTypedArray(), finish, contextTokens = 100)
        runTest {
            AgentLoop(model, toolDispatcher(MapScreen(listOf(el("@h", "Home"), el("@m", "Me")))),
                "B", knowledge = KnowledgeStore(listOf(KnowledgeEntry("alpha", "alpha", Surface.Android, listOf("p.a"),
                    emptyList(), listOf("alpha"), null, "", "APP.md body"))),
                screenMaps = MemMapStore(mapOf("p.a" to graph))).run("Whatever")
        }
        val last = model.requests.last()
        assertEquals(1, last.screenMaps().size)
        assertTrue(last.any { m -> m.plainText().startsWith(ContextCompressor.HEADER) })
    }

    private fun List<Message>.refs() = filter { ContextBuilder.kindOf(it) == ContextKind.AppKnowledge }
        .map { "${ContextBuilder.sourceOf(it)}\n${ContextBuilder.bodyOf(it)}" }
}
