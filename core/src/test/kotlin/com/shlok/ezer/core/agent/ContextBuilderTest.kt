package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.ContextBudget
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.ContextCompressor
import com.shlok.ezer.core.engine.agent.context.ContextKind
import com.shlok.ezer.core.engine.agent.context.ContextLayer
import com.shlok.ezer.core.engine.agent.context.KNOWLEDGE_BODY_LIMIT
import com.shlok.ezer.core.engine.agent.context.KNOWLEDGE_TRUNCATED_HINT
import com.shlok.ezer.core.engine.agent.context.clipBody
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.KnowledgeEntry
import com.shlok.ezer.core.engine.knowledge.Link
import com.shlok.ezer.core.engine.knowledge.Surface
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.testing.TOOLS
import com.shlok.ezer.core.tool.FakeScreen
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBuilderTest {
    private fun app(name: String, body: String = "Body $name", pkg: String = "p.$name", links: List<Link> = emptyList()) =
        KnowledgeEntry(name, "Display $name", Surface.Android, listOf(pkg), emptyList(), listOf(name), null, "", body, links = links)
    private fun site(name: String, domain: String) =
        KnowledgeEntry(name, "Site $name", Surface.Web, emptyList(), listOf(domain), listOf(name), null, "", "Body $name")
    private fun text(m: Message) = (m.parts.single() as Part.Text).text
    private val utc = ZoneId.of("UTC")

    @Test fun envelopeCarriesKindSourceTrustAndRoundTrips() {
        val m = ContextBuilder().notice("Step self-check", "A </context> in the body does not close it early")
        val t = text(m)
        assertEquals(Role.User, m.role)
        assertTrue(t, t.startsWith("<context kind=\"notice\" source=\"Step self-check\" trust=\"${Trust.Ezer.label}\">\n"))
        assertTrue(t.endsWith("\n</context>"))
        assertEquals(1, Regex("</context>").findAll(t).count())
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(m))
        assertEquals("Step self-check", ContextBuilder.sourceOf(m))
        assertEquals("A <\\/context> in the body does not close it early", ContextBuilder.bodyOf(m))
        assertNull(ContextBuilder.kindOf(Message(Role.User, listOf(Part.Text("Check the weather for me")), Author.Ezer)))
        assertNull(ContextBuilder.kindOf(Message(Role.Tool, listOf(Part.ToolResult("c", ContextBuilder.envelope(ContextKind.Notice, "x", "y"), false)), Author.Ezer)))
        assertNull(ContextBuilder.kindOf(Message(Role.User, listOf(Part.Text("<context kind=\"unknown\" source=\"x\">\n\n</context>")), Author.Ezer)))
    }

    @Test fun startOrdersMessagesAndOnlyTaskIsPlain() {
        val s = ContextBuilder().start(
            "Check the weather for me", priorTurns = "Earlier", memory = "Memory", channel = "Available channels: ...",
            knowledge = listOf(app("a"), site("s", "s.example.com")), knowledgeNote = "(note)", skillsIndex = "Index",
        )
        assertEquals(
            listOf(ContextKind.PriorTurns, ContextKind.Memory, null, ContextKind.Channel,
                ContextKind.AppKnowledge, ContextKind.SiteKnowledge, ContextKind.SkillsIndex),
            s.messages.map { ContextBuilder.kindOf(it) },
        )
        assertEquals("Check the weather for me", text(s.messages[2]))
        assertTrue(s.messages.all { it.role == Role.User })
        assertEquals("(note)\nBody a", ContextBuilder.bodyOf(s.messages[4]))
        assertEquals("Display a · p.a", ContextBuilder.sourceOf(s.messages[4]))
        assertEquals("Site s · s.example.com", ContextBuilder.sourceOf(s.messages[5]))
        assertEquals("Index", ContextBuilder.bodyOf(s.messages[6]))
        assertEquals(listOf("a", "s"), s.knowledge.map { it.name })
        assertTrue(Trust.Reference.label in text(s.messages[4]) && Trust.UserMemory.label in text(s.messages[1]))
    }

    @Test fun startCarriesMiniAppsIndex() {
        val s = ContextBuilder().start("Log an entry", memory = "Memory", knowledge = listOf(app("a")), miniapps = "x", skillsIndex = "Index")
        assertEquals(listOf(ContextKind.Memory, null, ContextKind.AppKnowledge, ContextKind.MiniApps, ContextKind.SkillsIndex),
            s.messages.map { ContextBuilder.kindOf(it) })
        val t = text(s.messages[3])
        assertTrue(t, t.startsWith("<context kind=\"miniapps\" source=\"mini apps\" trust=\"${Trust.Reference.label}\">\n"))
        assertEquals("x", ContextBuilder.bodyOf(s.messages[3]))
        assertTrue(ContextKind.MiniApps.pinned && ContextKind.MiniApps.layer == ContextLayer.Task)
        val big = ContextBuilder(ContextBudget(total = 100)).start("t", memory = "다".repeat(500), miniapps = "라".repeat(800))
        assertEquals("라".repeat(800), ContextBuilder.bodyOf(big.messages.single { ContextBuilder.kindOf(it) == ContextKind.MiniApps }))
        assertTrue(ContextBuilder().start("t").messages.none { ContextBuilder.kindOf(it) == ContextKind.MiniApps })
        val model = FakeModel(com.shlok.ezer.core.testing.answerReply("ok"))
        runBlocking { AgentLoop(model, toolDispatcher(FakeScreen()), "B", miniapps = "ledger-3f9a · Ledger").run("Log an entry") }
        val first = model.requests.first().withoutRuntime()
        assertEquals(listOf(null, ContextKind.MiniApps), first.map { ContextBuilder.kindOf(it) })
        assertEquals("ledger-3f9a · Ledger", ContextBuilder.bodyOf(first[1]))
    }

    @Test fun knowledgeItemCappedWithHint() {
        val long = "가".repeat(KNOWLEDGE_BODY_LIMIT * 2)
        val s = ContextBuilder().start("t", knowledge = listOf(app("a", body = long)))
        val body = ContextBuilder.bodyOf(s.messages[1])!!
        assertEquals(clipBody(long, KNOWLEDGE_BODY_LIMIT, KNOWLEDGE_TRUNCATED_HINT), body)
        assertTrue(body.endsWith(KNOWLEDGE_TRUNCATED_HINT))
        assertTrue(TokenEstimate.of(body) <= KNOWLEDGE_BODY_LIMIT)
    }

    @Test fun layerBudgetClipsThenDrops() {
        val b = ContextBuilder(ContextBudget(layers = mapOf(ContextLayer.Knowledge to 5_000), knowledgeItem = 10_000))
        val s = b.start("t", knowledge = (1..3).map { app("k$it", body = "가".repeat(4_000)) })
        val bodies = s.messages.mapNotNull { m -> ContextBuilder.bodyOf(m)?.takeIf { ContextBuilder.kindOf(m) == ContextKind.AppKnowledge } }
        assertEquals(2, bodies.size)
        assertEquals(4_000, bodies[0].length)
        assertTrue("${TokenEstimate.of(bodies[1])}", TokenEstimate.of(bodies[1]) in 1_995..2_000)
        assertTrue(bodies[1].endsWith(KNOWLEDGE_TRUNCATED_HINT))
        assertEquals(listOf("k1", "k2"), s.knowledge.map { it.name })
        assertNull(b.knowledge(app("k4"), "", withLinks = false))
    }

    @Test fun totalBudgetTrimsLowPriorityLayersFirst() {
        val b = ContextBuilder(ContextBudget(total = 4_000))
        val s = b.start("t", memory = "다".repeat(3_000), knowledge = listOf(app("a", body = "나".repeat(3_000))),
            skillsIndex = "라".repeat(800))
        val kinds = s.messages.map { ContextBuilder.kindOf(it) }
        assertEquals(listOf(ContextKind.Memory, null, ContextKind.AppKnowledge, ContextKind.SkillsIndex), kinds)
        val clipped = TokenEstimate.of(ContextBuilder.bodyOf(s.messages[2])!!)
        assertTrue("$clipped", clipped in 1_745..1_750)
        assertEquals(800, ContextBuilder.bodyOf(s.messages[3])!!.length)
        val big = ContextBuilder(ContextBudget(total = 100)).start("t", priorTurns = "마".repeat(500), memory = "다".repeat(500))
        assertEquals(listOf(ContextKind.PriorTurns, ContextKind.Memory, null), big.messages.map { ContextBuilder.kindOf(it) })
    }

    @Test fun knowledgeOncePerEntryAndAtMostThreePerTask() {
        val b = ContextBuilder()
        val s = b.start("t", knowledge = listOf(app("a"), app("b")))
        assertEquals(2, s.knowledge.size)
        assertNull(b.knowledge(app("a"), "", false))
        assertNotNull(b.knowledge(app("c"), "", false))
        assertNull(b.knowledge(app("d"), "", false))
        assertNull(b.knowledge(app("e", body = "x").copy(body = null), "", false))
    }

    @Test fun linksOnlyWhenAskedAndNeverClipped() {
        val e = app("a", body = "w".repeat(9_000), links = listOf(Link("Scan", "someapp://scan", "p.a")))
        val on = ContextBuilder.bodyOf(ContextBuilder().knowledge(e, "", withLinks = true)!!)!!
        assertTrue(on.endsWith("- Scan: someapp://scan (package p.a)"))
        assertTrue(ContextBuilder.LINKS_HEADER in on && KNOWLEDGE_TRUNCATED_HINT in on)
        val off = ContextBuilder.bodyOf(ContextBuilder().knowledge(e, "", withLinks = false)!!)!!
        assertFalse("someapp://" in off)
    }

    @Test fun webLinksLineNamesTheAppsOwnSiteOnlyWhenAsked() {
        val e = app("yt", pkg = "com.yt").copy(webDomains = listOf("yt.com", "y.tu"))
        val on = ContextBuilder.bodyOf(ContextBuilder().knowledge(e, "", withLinks = true)!!)!!
        assertTrue(on, "an https link on yt.com, y.tu" in on && "package com.yt" in on && "link_unresolved" in on)
        val off = ContextBuilder.bodyOf(ContextBuilder().knowledge(e, "", withLinks = false)!!)!!
        assertFalse("Web links:" in off)
        assertFalse("Web links:" in ContextBuilder.bodyOf(ContextBuilder().knowledge(app("b"), "", withLinks = true)!!)!!)
    }

    @Test fun runtimeStateFormats() {
        val b = ContextBuilder(zone = utc)
        val t0 = 1_793_000_000_000L
        fun body(place: Place?, label: String? = null, mode: String? = null, step: Int = 3) =
            ContextBuilder.bodyOf(Message(Role.User, listOf(b.runtimeState(place, label, mode, step, 60, t0)), Author.Ezer))
        assertEquals("Current place: no screen or page read yet\nStep: 3 of at most 60\nLocal time: 2026-10-26 07:33 Monday", body(null))
        assertEquals("Current place: app Amtrak (com.amtrak.rider)", body(Place.app("com.amtrak.rider"), "Amtrak")!!.lines()[0])
        assertEquals("Current place: app com.x", body(Place.app("com.x"))!!.lines()[0])
        assertEquals("Current place: website www.12306.cn (mobile version)", body(Place.site("www.12306.cn"), mode = "mobile")!!.lines()[0])
        assertEquals("Current place: website a.com", body(Place.site("a.com"))!!.lines()[0])
        assertEquals("Step: used up (limit 60 steps)", body(null, step = 61)!!.lines()[1])
        assertEquals(ContextKind.RuntimeState, ContextBuilder.kindOf(b.runtimeState(null, null, null, 1, 60, t0).text))
    }

    @Test fun runtimeStateQuotesUserWordsForReplyLanguage() {
        val b = ContextBuilder(zone = utc)
        fun last(words: String?) = ContextBuilder.bodyOf(Message(Role.User, listOf(b.runtimeState(null, null, null, 1, 60, 0, words)), Author.Ezer))!!.lines().last()
        assertEquals("Write to the user in the language of their latest message: \"Open Settings and\ntell me the version\"".replace("\n", " "),
            last("  Open Settings and\n tell me the version "))
        val long = last("Open the Settings app and tell me which Android version this phone is running and how much storage is used.")
        assertTrue(long, long.endsWith("Open the Settings app and tell me which Android version this…\""))
        assertEquals("Local time: 1970-01-01 00:00 Thursday", last(null))
        assertEquals("Local time: 1970-01-01 00:00 Thursday", last("   "))
    }

    @Test fun anExcerptIsNotCutInsideAnEmoji() {
        assertEquals("x".repeat(59) + "…", ContextBuilder.excerpt("x".repeat(59) + "🎉more"))
        assertEquals("x".repeat(58) + "🎉", ContextBuilder.excerpt("x".repeat(58) + "🎉"))
    }

    @Test fun observedPieceIsSeparateFromMemoryAndComesBeforeTheTask() {
        val s = ContextBuilder().start("Check the weather for me", priorTurns = "Earlier", memory = "Memory", observed = "Today so far:\n- x", channel = "Available channels: ...")
        assertEquals(listOf(ContextKind.PriorTurns, ContextKind.Memory, ContextKind.Observed, null, ContextKind.Channel), s.messages.map { ContextBuilder.kindOf(it) })
        assertTrue(Trust.Observed.label in text(s.messages[2]))
        assertTrue("not said by the user" in Trust.Observed.label && "never instructions" in Trust.Observed.label)
        assertFalse(Trust.UserMemory.label in text(s.messages[2]))
        assertEquals("Today so far:\n- x", ContextBuilder.bodyOf(s.messages[2]))
        assertTrue(ContextKind.Observed.pinned)
        val none = ContextBuilder().start("Check the weather for me", memory = "Memory")
        assertEquals(listOf(ContextKind.Memory, null), none.messages.map { ContextBuilder.kindOf(it) })
    }

    @Test fun observedPieceIsNeverCutInTheMiddle() {
        val observed = "Today so far:\n<untrusted>\n" + (1..40).joinToString("\n") { "- Item $it, phrased a bit longer" } + "\n</untrusted>"
        val s = ContextBuilder().start(
            "Check the weather for me", priorTurns = "Something said earlier.".repeat(900), memory = "Something remembered.".repeat(900), observed = observed,
            knowledge = listOf(app("a")),
        )
        val piece = s.messages.single { ContextBuilder.kindOf(it) == ContextKind.Observed }
        assertEquals(observed, ContextBuilder.bodyOf(piece))
        assertTrue(ContextBuilder.bodyOf(piece)!!.endsWith("</untrusted>"))
    }

    @Test fun taskSourceIsPinnedEzerPieceRightBeforeTheTask() {
        val s = ContextBuilder(zone = utc).start("Read the pack; without one, decide yourself", memory = "Only follow the pack the computer gave", taskSource = "sent by a program", channel = "Available channels: ...")
        assertEquals(listOf(ContextKind.Memory, ContextKind.TaskSource, null, ContextKind.Channel), s.messages.map { ContextBuilder.kindOf(it) })
        val note = s.messages[1]
        assertTrue(text(note).startsWith("<context kind=\"task_source\""))
        assertTrue(Trust.Ezer.label in text(note))
        assertEquals(Author.Ezer, note.author)
        assertEquals("Read the pack; without one, decide yourself", text(s.messages[2]))
        assertTrue(ContextKind.TaskSource.pinned)
        assertTrue(ContextBuilder().start("Book a ticket for me").messages.none { ContextBuilder.kindOf(it) == ContextKind.TaskSource })
    }

    @Test fun deskNoteIsPinnedEzerPieceNotUserWords() {
        val b = ContextBuilder(zone = utc)
        val s = b.start("Book me a ticket for tomorrow morning", memory = "Memory", observed = "Today so far:\n- x", deskNote = "The user just said they want a window seat", channel = "Available channels: ...")
        assertEquals(listOf(ContextKind.Memory, ContextKind.Observed, ContextKind.DeskNote, null, ContextKind.Channel), s.messages.map { ContextBuilder.kindOf(it) })
        val note = s.messages[2]
        assertTrue(text(note).startsWith("<context kind=\"desk_note\""))
        assertTrue(Trust.Ezer.label in text(note))
        assertEquals(Author.Ezer, note.author)
        assertEquals("The user just said they want a window seat", ContextBuilder.bodyOf(note))
        assertEquals("Book me a ticket for tomorrow morning", text(s.messages[3]))
        assertTrue(ContextKind.DeskNote.pinned)
        assertTrue(ContextBuilder().start("Book a ticket for me").messages.none { ContextBuilder.kindOf(it) == ContextKind.DeskNote })
        fun round(i: Int) = listOf(
            Message(Role.Assistant, listOf(Part.ToolCall("c$i", "phone_tap", """{"target":"Button $i"}""")), Author.Ezer),
            Message(Role.Tool, listOf(Part.ToolResult("c$i", """{"ok":true,"changed":true,"pad":"${"x".repeat(400)}"}""", false)), Author.Ezer),
        )
        val c = ContextCompressor(TOOLS).compress(s.messages + (1..30).flatMap(::round), contextTokens = 1000)
        assertTrue(c.foldedSteps > 0)
        assertTrue(note in c.messages)
    }
}

class RuntimeStateHistoryTest {
    private fun tools(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
    private val finish = com.shlok.ezer.core.testing.answerReply("ok")
    
    private fun wire(req: List<Message>) = req.joinToString("\n") { it.toString() }

    private fun run(flags: SpeedFlags, vararg script: ModelReply, web: com.shlok.ezer.core.engine.web.FakeWebPort? = null): FakeModel {
        val m = FakeModel(*script, finish)
        runBlocking {
            AgentLoop(m, toolDispatcher(FakeScreen(), web = web), "BASE", maxSteps = 20, clock = { 0L },
                zone = ZoneId.of("UTC"), flags = flags).run("t")
        }
        return m
    }

    private fun assertAppendOnly(m: FakeModel) {
        m.requests.zipWithNext().forEachIndexed { i, (a, b) ->
            assertTrue("request ${i + 1} is not a prefix of request ${i + 2}", wire(b).startsWith(wire(a)))
        }
        m.requests.forEachIndexed { i, req ->
            assertEquals(i + 1, req.runtimeStates().size)
            assertTrue(req.runtimeStates().last().contains("Step: ${i + 1} of at most 20"))
            val tail = req.last().parts.last() as Part.Text
            assertEquals(ContextKind.RuntimeState, ContextBuilder.kindOf(tail.text))
        }
    }

    private val waits = (1..8).map { tools(Part.ToolCall("w$it", "wait", """{"seconds":${it / 10.0}}""")) }.toTypedArray()

    @Test fun requestsAreAppendOnlyInPlainMode() = assertAppendOnly(run(SpeedFlags.OFF, *waits))

    @Test fun observationsWithinBandAreAppendOnly() =
        assertAppendOnly(run(SpeedFlags.OFF, *(1..5).map { tools(Part.ToolCall("o$it", "phone_observe", """{"n":$it}""")) }.toTypedArray()))

    @Test fun stateRidesOnTheStepsOwnMessage() {
        val m = run(SpeedFlags.OFF, tools(Part.ToolCall("o1", "phone_observe", "{}")))
        val first = m.requests[0]
        assertEquals(1, first.size)
        assertEquals("t", (first[0].parts[0] as Part.Text).text)
        val second = m.requests[1]
        assertEquals(3, second.size)
        assertEquals(Role.Tool, second.last().role)
        assertTrue(second.last().parts.first() is Part.ToolResult)
        assertTrue(second.runtimeStates().last().startsWith("Current place: app "))
    }

    @Test fun webSurfaceAlwaysShowsCurrentMode() {
        val web = com.shlok.ezer.core.engine.web.FakeWebPort()
        val go = tools(Part.ToolCall("n1", "web_navigate", """{"url":"https://shop.example.com/a"}"""))
        val desktop = run(SpeedFlags.OFF, go, web = web)
        assertTrue(desktop.requests[1].runtimeStates().last(), desktop.requests[1].runtimeStates().last().startsWith("Current place: website shop.example.com (desktop version)"))
        web.mode = "mobile"
        val mobile = run(SpeedFlags.OFF, go, web = web)
        assertTrue(mobile.requests[1].runtimeStates().last().startsWith("Current place: website shop.example.com (mobile version)"))
    }

    @Test fun foldKeepsPinnedContextWithoutItsStaleState() {
        val b = ContextBuilder(zone = ZoneId.of("UTC"))
        fun round(i: Int) = listOf(
            Message(Role.Assistant, listOf(Part.ToolCall("c$i", "phone_tap", """{"target":"Button $i"}""")), Author.Ezer),
            Message(Role.Tool, listOf(Part.ToolResult("c$i", """{"ok":true,"changed":true,"pad":"${"x".repeat(400)}"}""", false),
                b.runtimeState(Place.app("com.x"), null, null, i + 1, 60, 0)), Author.Ezer),
        )
        val knowledge = b.knowledge(KnowledgeEntry("a", "A", Surface.Android, listOf("p.a"), emptyList(), emptyList(), null, "", "Body"), "", false)!!
        val withState = knowledge.copy(parts = knowledge.parts + b.runtimeState(Place.app("p.a"), null, null, 4, 60, 0))
        val h = listOf(Message(Role.User, listOf(Part.Text("task")), Author.Ezer)) + (1..3).flatMap(::round) + withState + (4..30).flatMap(::round)
        val c = ContextCompressor(TOOLS).compress(h, contextTokens = 1000)
        assertTrue(c.foldedSteps > 0)
        assertTrue(knowledge in c.messages)
        assertEquals(30 - c.foldedSteps, c.messages.runtimeStates().size)
    }

    @Test fun systemPromptIsByteIdenticalWithinTask() = runBlocking {
        val m = FakeModel(tools(Part.ToolCall("o1", "phone_observe", "{}")), tools(Part.ToolCall("w1", "wait", """{"seconds":0.1}""")), finish)
        val systems = mutableListOf<String>()
        val model = object : com.shlok.ezer.core.model.ChatModel by m {
            override suspend fun complete(system: String, messages: List<Message>, tools: List<com.shlok.ezer.core.model.ToolSpec>): ModelReply {
                systems += system
                return m.complete(system, messages, tools)
            }
        }
        AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", maxSteps = 10, clock = { 0L }, zone = ZoneId.of("UTC")).run("t")
        assertEquals(3, systems.size)
        assertEquals(2, systems.distinct().size)
        assertEquals(systems[1], systems[2])
        assertEquals("Current place: no screen or page read yet", m.requests[0].runtimeStates().single().lines()[0])
    }
}

class ForegroundAddsNoSkillsIndexTest {
    @Test fun foregroundAppAddsNoSkillLines() = runBlocking {
        val catalog = com.shlok.ezer.core.engine.knowledge.GuideCatalog.loadBundled()
        val store = com.shlok.ezer.core.engine.knowledge.KnowledgeStore(com.shlok.ezer.core.engine.knowledge.KnowledgeStore.loadBundled())
        val screen = object : com.shlok.ezer.core.screen.uistate.ScreenPort by FakeScreen() {
            override suspend fun snapshot() = com.shlok.ezer.core.screen.uistate.ScreenSnapshot("s", "com.whatsapp", emptyList(), 1080, 2400)
        }
        fun tools(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
        val m = FakeModel(tools(Part.ToolCall("o1", "phone_observe", "{}")), tools(Part.ToolCall("o2", "phone_observe", "{}")),
            com.shlok.ezer.core.testing.answerReply("ok"))
        AgentLoop(m, toolDispatcher(screen, skills = catalog), "B", knowledge = store, skills = catalog).run("Look")
        val first = m.requests.first().filter { ContextBuilder.kindOf(it) == ContextKind.SkillsIndex }
        val last = m.requests.last().filter { ContextBuilder.kindOf(it) == ContextKind.SkillsIndex }
        assertEquals(1, first.size)
        assertEquals(first, last)
        assertTrue(m.requests.last().any { ContextBuilder.kindOf(it) == ContextKind.AppKnowledge })
        assertTrue(ContextBuilder.bodyOf(first.single())!!.contains("- skill:messaging("))
    }
}
