package com.shlok.ezer.settings

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

class OneShotModelFailoverTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val calls = mutableMapOf<String, Int>()
    private val failing = mutableSetOf<String>()

    private fun store() = ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "Ezer/test") { cfg, _, _, _ ->
        object : ChatModel {
            override val name = cfg.model
            override val capabilities = cfg.capabilities
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                calls[cfg.model] = (calls[cfg.model] ?: 0) + 1
                if (cfg.model in failing) throw ModelError.Server(503)
                return ModelReply(listOf(Part.Text(cfg.model)), StopReason.EndTurn, Usage(1, 1))
            }
        }
    }

    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
    private val hi = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.Ezer))

    @Test fun `a 5xx on the main model is retried and then handed to the fallback`() = runTest {
        val s = store()
        val p = s.connect("P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "k", listOf(ListedModel("main"), ListedModel("backup")))
        val main = s.ensureConfig(p.id, "main", caps)!!
        assertTrue(s.choose(ModelRole.Main, RoleChoice.Model(main)))
        val backup = s.ensureConfig(p.id, "backup", caps)!!
        assertTrue(s.setFallback(ModelRole.Main, 0, backup))
        failing += "main"

        val reply = s.modelFor(ModelRole.Main)!!.complete("", hi, emptyList())

        assertEquals("backup", reply.parts.filterIsInstance<Part.Text>().single().text)
        assertTrue("main retried before failing over", calls.getValue("main") > 1)
    }

    @Test fun `a model without fallbacks still retries a 5xx before giving up`() = runTest {
        val s = store()
        val p = s.connect("P", ProviderConfig.Kind.OpenAiCompat, "https://p.test/v1", "k", listOf(ListedModel("light")))
        val light = s.ensureConfig(p.id, "light", caps)!!
        assertTrue(s.choose(ModelRole.Light, RoleChoice.Model(light)))
        val model = s.modelFor(ModelRole.Light)!!
        failing += "light"
        val first = runCatching { model.complete("", hi, emptyList()) }
        assertTrue(first.exceptionOrNull() is ModelError.Server)
        assertTrue(calls.getValue("light") > 1)
    }
}
