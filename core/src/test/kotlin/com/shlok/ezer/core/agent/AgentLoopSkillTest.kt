package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.GuideRecommender
import com.shlok.ezer.core.engine.agent.context.KNOWLEDGE_INDEX_HEADER
import com.shlok.ezer.core.engine.agent.context.SKILL_INDEX_HEADER
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.skills.InMemoryPersonalSkills
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.engine.skills.personalSkill
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.run.record.RunSink
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopSkillTest {
    private class ListSink : RunSink {
        val events = mutableListOf<RunEvent>()
        override fun event(e: RunEvent) { events += e }
    }

    private fun call(name: String, args: String = "{}") = Part.ToolCall("k$name${args.hashCode()}", name, args)
    private fun reply(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
    private val finish = com.shlok.ezer.core.testing.answerReply("ok")
    private val bundled = GuideCatalog.loadBundled()

    private class Run(val requests: List<List<Message>>, val events: List<RunEvent>)

    private fun run(task: String, vararg personal: PersonalSkill, recommend: Boolean = true, script: List<Any> = listOf(finish)): Run {
        val catalog = GuideCatalog.withPersonal(bundled, InMemoryPersonalSkills(*personal))
        val model = FakeModel(*script.toTypedArray())
        val sink = ListSink()
        runBlocking {
            AgentLoop(model, toolDispatcher(FakeScreen(), skills = catalog), "B", sink = sink,
                skills = catalog, recommendSkills = recommend).run(task)
        }
        return Run(model.requests, sink.events)
    }

    private fun List<Message>.userTexts() = filter { it.role == Role.User }.map { it.plainText() }
    private fun List<Message>.index() = userTexts().filter { it.startsWith(SKILL_INDEX_HEADER) || it.startsWith(KNOWLEDGE_INDEX_HEADER) }
    private fun List<Message>.skillLines() = index().flatMap { it.substringAfter(SKILL_INDEX_HEADER + "\n", "").lines() }.filter { it.startsWith("- ") }
    private val reddit = personalSkill("reddit-collections", display = "View Reddit saved list", description = "Open Reddit saved, count collections and items",
        extraMeta = "aliases: [Reddit saved, My saved, saved count]\n")

    @Test fun knowledgeIndexStillByTaskWords() {
        val r = run("Check phones on Amazon, then WhatsApp Sam, then search on Reddit")
        val idx = r.requests.first().index().single()
        assertTrue(idx.lines().first() == KNOWLEDGE_INDEX_HEADER && idx.lines().any { it.startsWith("- app:amazon(Amazon):") })
        assertTrue(SKILL_INDEX_HEADER in idx.lines())
        val texts = r.requests.first().userTexts()
        assertTrue(texts.indexOf(idx) > texts.indexOfFirst { it.startsWith("Use Amazon") })
    }

    @Test fun allSkillsListedEvenWithoutSharedWords() {
        val r = run("How many collections have I made on Reddit? Which one has the most items?", reddit, personalSkill("a-trip", display = "My trips"))
        val lines = r.requests.first().skillLines()
        val builtIn = bundled.items.filter { it.kind == "skill" }.map { it.name }.sorted()
        assertEquals(builtIn.map { "skill:$it" } + listOf("personal:a-trip", "personal:reddit-collections"), lines.map { it.removePrefix("- ").substringBefore('(') })
        assertTrue(lines.contains("- personal:reddit-collections(View Reddit saved list): Open Reddit saved, count collections and items"))
        assertTrue(run("Turn the screen brightness up a bit", reddit).requests.first().skillLines().any { it.startsWith("- personal:reddit-collections(") })
    }

    @Test fun suspendedAndPendingNotListedTrialMarked() {
        val store = InMemoryPersonalSkills(reddit.copy(status = SkillStatus.trial), personalSkill("old-one", status = SkillStatus.suspended))
        store.putPending("d1", personalSkill("draft-one"))
        val catalog = GuideCatalog.withPersonal(bundled, store)
        val lines = GuideRecommender.index(catalog, "Whatever")!!.lines()
        assertTrue(lines.any { it.startsWith("- personal:reddit-collections(View Reddit saved list): [unverified") })
        assertTrue(lines.none { "old-one" in it || "draft-one" in it })
    }

    @Test fun noPersonalFullTextAtStart() {
        val mine = personalSkill("max-msg", body = "## Entry point\nOpen WhatsApp and find Max", display = "Message Max")
        val r = run("Message Max that I will be late", mine)
        val first = r.requests.first()
        assertTrue(first.userTexts().none { "Open WhatsApp and find Max" in it })
        assertTrue(first.userTexts().any { "- personal:max-msg(Message Max):" in it })
        assertTrue(r.events.none { it is RunEvent.SkillUsed })
    }

    @Test fun skillReadOfPersonalRecordsSkillUsed() {
        val r = run("How many collections have I made on Reddit?", reddit, personalSkill("my-trip", display = "My trips"), script = listOf(
            reply(call("skill_read", """{"name":"reddit-collections"}""")),
            reply(call("knowledge_read", """{"name":"app:whatsapp"}""")),
            finish,
        ))
        assertTrue(r.requests.last().any { m -> m.parts.any { it is Part.ToolResult && "Open the app" in it.content } })
        val used = r.events.filterIsInstance<RunEvent.SkillUsed>().map { it.name to it.how }
        assertEquals(listOf("reddit-collections" to "viewed"), used)
    }

    @Test fun indexOffWhenRecommendDisabled() {
        val off = run("Message Max", personalSkill("max-msg", display = "Message Max"), recommend = false)
        assertTrue(off.requests.first().index().isEmpty())
    }
}
