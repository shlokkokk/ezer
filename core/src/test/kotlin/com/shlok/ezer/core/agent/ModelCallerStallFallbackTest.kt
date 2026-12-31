package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.agent.model.ModelCaller
import com.shlok.ezer.core.engine.agent.model.RetryPolicy
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.model.OpenAiCompatModel
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.KeepAliveSseServer
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.testing.answerReply
import com.shlok.ezer.core.tool.FakeScreen
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCallerStallFallbackTest {
    private class Answerer(override val name: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)

        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = answerReply("ok-$name")
    }

    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)
    private val history = listOf(Message(Role.User, listOf(Part.Text("Hello")), Author.User))

    @Test fun stalledMainStreamFallsBackToTheBackup() = runBlocking {
        val server = KeepAliveSseServer { while (comment()) pause(50) }
        try {
            val http = OkHttpClient.Builder().readTimeout(500, TimeUnit.MILLISECONDS).build()
            val main = OpenAiCompatModel("${server.baseUrl}/v1", "k", "m", caps, http)
            val backup = Answerer("backup")
            val events = mutableListOf<RunEvent>()
            val caller = ModelCaller(main, toolDispatcher(FakeScreen()), null, SpeedFlags.OFF, RetryPolicy.NONE, events::add, { 0 }, fallbacks = listOf(backup))
                .also { it.reset("") }
            val reply = withTimeout(10_000) { caller.ask(history, emptyList(), step = 1, onText = {}) }
            assertEquals(listOf(Part.Text("ok-backup")), reply.parts)
            assertSame(backup, caller.lastMainUsed)
            assertTrue(events.filterIsInstance<RunEvent.State>().any { it.name == "model_switch" && it.detail.endsWith("network") })
            server.awaitClientClosed()
        } finally {
            server.close()
        }
    }
}
