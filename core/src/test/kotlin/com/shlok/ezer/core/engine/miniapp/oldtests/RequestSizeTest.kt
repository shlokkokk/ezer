package com.shlok.ezer.core.engine.miniapp.oldtests

import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.ContextBuilder
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.miniapp.LocalMiniAppPort
import com.shlok.ezer.core.engine.miniapp.MiniAppIndex
import com.shlok.ezer.core.engine.miniapp.MiniAppSaver
import com.shlok.ezer.core.engine.miniapp.MiniAppStore
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.miniapp.*
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.engine.prompt.Prompts
import com.shlok.ezer.core.run.RunId
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.core.run.RunProvenance
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.screen.vision.LocScreen
import com.shlok.ezer.core.testing.answerReply
import java.io.File
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RequestSizeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }) }
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), NoHost, ZoneOffset.UTC) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askEzer(appId: String, goal: String) = error("not used")
        override suspend fun ai(appId: String, prompt: String) = error("not used")
        override suspend fun script(appId: String, file: File, input: String) = error("not used")
    }

    
    private class Recorder : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
        var tokens = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            if (tokens == 0) tokens = TokenEstimate.of(system) + TokenEstimate.of(messages) +
                tools.sumOf { TokenEstimate.of(it.name) + TokenEstimate.of(it.description) + TokenEstimate.of(it.parametersJsonSchema) }
            return answerReply("Done")
        }
    }

    private val task = "Set an alarm for 9"

    
    private fun requestTokens(withMiniApps: Boolean): Int = runBlocking {
        val spec = RunSpec(RunId("r1"), task, "conv-1", provenance = RunProvenance(RunOrigin.Ui))
        val d = if (withMiniApps) toolDispatcher(LocScreen(), runSpec = spec, miniapps = port) else toolDispatcher(LocScreen(), runSpec = spec)
        val index = if (withMiniApps) ContextBuilder.miniAppIndex(port.list(), task, store.clock()) else null
        val model = Recorder()
        AgentLoop(model, d, "B", miniapps = index).run(task)
        model.tokens
    }

    private val samples = listOf(
        MiniAppSamples.LEDGER_JSON to MiniAppSamples.LEDGER_HTML,
        MiniAppSamples.PRICE_WATCH_JSON to MiniAppSamples.PRICE_WATCH_HTML,
        MiniAppSamples.PARCEL_JSON to MiniAppSamples.PARCEL_HTML,
    )

    
    private fun install(n: Int) = repeat(n) { i ->
        val (json, html) = samples[i % samples.size]
        val m = parseManifest(json).getOrThrow().let { it.copy(name = "${it.name} ${i + 1}") }
        store.create(m, mapOf(m.ui to html.toByteArray()), AppOrigin.Own, null)
    }

    @Test fun thirtyAppsCostAtMostTheEntryNotePlus600() {
        val off = requestTokens(withMiniApps = false)
        val none = requestTokens(withMiniApps = true)
        install(30)
        assertEquals(30, store.list().size)
        val thirty = requestTokens(withMiniApps = true)
        val entry = none - off
        println("request tokens: off=$off, 0 apps=$none (entry $entry), 30 apps=$thirty (index ${thirty - none})")
        assertTrue("entry $entry", entry in 1..ENTRY_CEILING)
        assertTrue("30 apps add ${thirty - none} over 0 apps", thirty - none <= MiniAppIndex.BUDGET_TOKENS)
        assertTrue("30 apps vs off: ${thirty - off}", thirty - off <= ENTRY_CEILING + MiniAppIndex.BUDGET_TOKENS)
    }

    
    @Test fun entryNoteStaysInTheTensOfTokens() {
        val note = TokenEstimate.of(Prompts.entry("miniapp_open"))
        assertTrue("entry note $note", note in 1..ENTRY_NOTE_CEILING)
    }

    private companion object {
        
        const val ENTRY_CEILING = 250
        const val ENTRY_NOTE_CEILING = 100
    }
}
