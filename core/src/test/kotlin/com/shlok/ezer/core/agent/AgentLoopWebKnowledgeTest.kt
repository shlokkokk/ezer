package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.agent.context.ContextKind
import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.ChannelFacts
import com.shlok.ezer.core.engine.knowledge.KnowledgeEntry
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.web.FakeWebPort
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopWebKnowledgeTest {
    private var n = 0
    private fun call(name: String, args: String = "{}") = Part.ToolCall("w${++n}", name, args)
    private fun reply(vararg c: Part.ToolCall) = ModelReply(c.toList(), StopReason.ToolUse, null)
    private fun go(url: String) = reply(call("web_navigate", """{"url":"$url"}"""))
    private val observe get() = reply(call("phone_observe"))
    private val finish get() = com.shlok.ezer.core.testing.answerReply("ok")

    private fun List<Message>.userTexts() = filter { it.role == Role.User }.map { it.plainText() }
    private fun List<Message>.refs() = contextBodies(ContextKind.AppKnowledge, ContextKind.SiteKnowledge)

    private fun entry(name: String, display: String = name, packages: List<String> = emptyList(), domains: List<String> = emptyList(), body: String? = "Body $name") =
        KnowledgeEntry(name, display, com.shlok.ezer.core.engine.knowledge.Surface.Android, packages, domains, emptyList(), null, "", body)
    private val shop = entry("shop", "Good shop", domains = listOf("shop.example.com"))
    private val news = entry("news", "News", domains = listOf("news.example.org"))

    private suspend fun run(task: String, store: KnowledgeStore, vararg script: ModelReply, web: FakeWebPort? = FakeWebPort(),
                            facts: (suspend () -> ChannelFacts)? = null): FakeModel {
        val m = FakeModel(*script)
        AgentLoop(m, toolDispatcher(FakeScreen(), web = web), "BASE", knowledge = store, channelFacts = facts).run(task)
        return m
    }

    @Test fun domainKnowledgeInjectedOnFirstVisit() = runTest {
        val m = run("Look", KnowledgeStore(listOf(shop)), go("https://shop.example.com/a"), observe, finish)
        assertTrue(m.requests[0].refs().isEmpty())
        assertEquals(1, m.requests[1].refs().size)
        assertEquals(1, m.requests[2].refs().size)
        assertTrue(m.requests[2].refs()[0].contains("Body shop"))
    }

    @Test fun injectedFromNavigateAndReadPageResults() = runTest {
        val nav = run("Look", KnowledgeStore(listOf(shop)), go("https://shop.example.com/a"), finish)
        assertEquals(1, nav.requests[1].refs().size)
        val web = FakeWebPort().apply { page = page.copy(url = "https://news.example.org/today") }
        val read = run("Look", KnowledgeStore(listOf(shop, news)), go("https://shop.example.com/a"), reply(call("web_read_page")), finish, web = web)
        assertTrue(read.requests[2].refs().any { "Body news" in it })
    }

    @Test fun sameSiteNotInjectedTwice() = runTest {
        val web = FakeWebPort()
        val m = run("Look", KnowledgeStore(listOf(shop)), go("https://shop.example.com/a"), observe,
            go("https://m.shop.example.com/b"), observe, finish, web = web)
        assertEquals(1, m.requests.last().refs().size)
    }

    @Test fun sharesQuotaWithPackages() = runTest {
        val a = entry("a", "AppA", packages = listOf("com.a")); val b = entry("b", "AppB", packages = listOf("com.b"))
        val m = run("Use AppA and AppB", KnowledgeStore(listOf(a, b, shop, news)),
            go("https://shop.example.com/"), observe, go("https://news.example.org/"), observe, finish)
        val refs = m.requests.last().refs()
        assertEquals(3, refs.size)
        assertFalse(refs.any { "Body news" in it })
    }

    @Test fun channelLineBeforeTask() = runTest {
        val insta = entry("insta", "Instagram", listOf("com.instagram.android"), listOf("instagram.com"))
        val m = run("Search Instagram for camping guides", KnowledgeStore(listOf(insta)), finish,
            facts = { ChannelFacts(setOf("com.instagram.android"), emptySet(), true) })
        val texts = m.requests[0].userTexts()
        val line = texts.single { it.startsWith("Available channels: ") }
        assertEquals("Available channels: Instagram: app: installed (com.instagram.android); web: instagram.com", line)
        val kinds = m.requests[0].map { ContextBuilder.kindOf(it) }
        assertTrue(kinds.indexOf(ContextKind.Channel) in 0 until kinds.indexOf(ContextKind.AppKnowledge))
        val none = run("Search Instagram for camping guides", KnowledgeStore(listOf(insta)), finish)
        assertTrue(none.requests[0].userTexts().none { it.startsWith("Available channels: ") })
    }

    @Test fun webPromptOnlyWhenWebAvailable() = runTest {
        val groups = { offered: Set<String> -> com.shlok.ezer.core.capability.PromptEnv(offered, false).gate(SystemPrompt.read("groups")) }
        val phone = SystemPrompt.read("phone").lines().filterNot { "<!-- needs: phone_open_link -->" in it || "<!-- needs: phone_find_visually -->" in it }.joinToString("\n")
        val web = SystemPrompt.read("web").lines().filterNot { "<!-- needs: share_file -->" in it || "<!-- needs: web_run_site_command -->" in it || "<!-- needs: web_fetch -->" in it }.joinToString("\n")
        val collapsed = run("t", KnowledgeStore(emptyList()), finish)
        val entries = groups(setOf("phone_launch_app", "phone_set_alarm", "phone_system_command", "web_read_page", "web_navigate"))
        assertEquals("BASE\n\n$entries\n\n" + SystemPrompt.read("channels"), collapsed.system)
        val withWeb = run("t", KnowledgeStore(emptyList()), go("https://shop.example.com/a"), reply(call("phone_launch_app", """{"package":"com.x"}""")), finish)
        assertEquals("BASE\n\n$entries\n\n" + SystemPrompt.read("channels") + "\n\n" + SystemPrompt.read("handover") + "\n\n" + phone + "\n\n" + web, withWeb.system)
        val phoneOnly = run("t", KnowledgeStore(emptyList()), reply(call("phone_launch_app", """{"package":"com.x"}""")), finish, web = null)
        assertEquals("BASE\n\n" + groups(setOf("phone_launch_app", "phone_set_alarm", "phone_system_command")) + "\n\n" + SystemPrompt.read("handover") + "\n\n" + phone, phoneOnly.system)
    }
}
