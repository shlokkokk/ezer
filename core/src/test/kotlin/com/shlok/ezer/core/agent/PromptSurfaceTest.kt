package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.root.RootPort
import com.shlok.ezer.core.engine.root.RootRun
import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.engine.agent.AgentLoop
import com.shlok.ezer.core.engine.agent.context.SystemPrompt
import com.shlok.ezer.core.engine.agent.loop.SpeedFlags
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.KnowledgeStore
import com.shlok.ezer.core.engine.memory.MemoryItem
import com.shlok.ezer.core.engine.memory.MemoryPersistence
import com.shlok.ezer.core.engine.memory.MemoryStore
import com.shlok.ezer.core.engine.memory.UserUtterances
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.engine.tool.ToolDispatcher
import com.shlok.ezer.core.engine.web.FakeWebPort
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.sandbox.SandboxStatus
import com.shlok.ezer.core.screen.vision.JvmTestImageOps
import com.shlok.ezer.core.screen.vision.VisionService
import com.shlok.ezer.core.screen.vision.says
import com.shlok.ezer.core.testing.PromptSurface
import com.shlok.ezer.core.tool.FakeScreen
import kotlinx.coroutines.runBlocking
import org.junit.Test

class PromptSurfaceTest {
    private class Mem : MemoryPersistence {
        override fun load(): List<MemoryItem> = emptyList()
        override fun save(items: List<MemoryItem>) {}
    }

    
    private object NoMiniApps : com.shlok.ezer.core.miniapp.MiniAppPort {
        override fun list() = emptyList<com.shlok.ezer.core.miniapp.IndexApp>()
        override fun card(id: String): String? = null
        override fun file(id: String, path: String): String? = null
        override fun query(id: String, action: String?, sql: String?, params: kotlinx.serialization.json.JsonObject, forModel: Boolean) =
            com.shlok.ezer.core.miniapp.ActionResult.Rejected("no_app", id)
        override suspend fun run(id: String, action: String, params: kotlinx.serialization.json.JsonObject, source: String, allowAsk: Boolean, page: com.shlok.ezer.core.miniapp.PageCaller?) =
            com.shlok.ezer.core.miniapp.ActionResult.Rejected("no_app", id)
        override fun undo(id: String, batch: Long, source: String) = com.shlok.ezer.core.miniapp.ActionResult.Rejected("no_app", id)
        override fun batchOf(id: String, table: String, row: Long): Long? = null
        override suspend fun save(req: com.shlok.ezer.core.miniapp.SaveRequest) = com.shlok.ezer.core.miniapp.SaveOutcome.Invalid(listOf("not here"))
        override fun boundTo(conversationId: String): String? = null
        override fun signals(id: String, signals: Set<String>) {}
    }

    private class Combo(val tools: () -> ToolDispatcher, val flags: SpeedFlags = SpeedFlags.OFF, val memory: MemoryStore? = null)

    private val bundled = KnowledgeStore(KnowledgeStore.loadBundled())
    private val LAYERS = linkedMapOf("chat" to emptyList(), "phone" to listOf("phone"), "web" to listOf("web"), "all" to listOf("phone", "web", "sandbox"))
    private val combos: Map<String, Combo> = linkedMapOf(
        "phone" to Combo({ toolDispatcher(FakeScreen()) }),
        "phone-inline-batch" to Combo({ toolDispatcher(FakeScreen(), inlineScreen = true) }, SpeedFlags(inlineScreen = true, batchSteps = true)),
        "phone-web" to Combo({ toolDispatcher(FakeScreen(), web = FakeWebPort()) }),
        "phone-sandbox-offline" to Combo({ toolDispatcher(FakeScreen(), sandbox = FakeSandbox(), workspace = { "w" }) }),
        "phone-web-sandbox-online" to Combo({
            toolDispatcher(FakeScreen(), web = FakeWebPort(), sandbox = FakeSandbox(SandboxStatus.Ready(network = true)), workspace = { "w" })
        }),
        "phone-sandbox-preparing" to Combo({ toolDispatcher(FakeScreen(), sandbox = FakeSandbox(SandboxStatus.NotInstalled), workspace = { "w" }) }),
        "phone-root" to Combo({ toolDispatcher(FakeScreen(), root = object : RootPort {
            override suspend fun run(command: String, timeoutMs: Long): RootRun = RootRun.Unavailable
        }) }),
        "everything" to MemoryStore(Mem(), clock = { 1L }, ids = { "m" }).let { mem ->
            Combo({
                toolDispatcher(
                    FakeScreen(), visionEnabled = true, skills = GuideCatalog.loadBundled(), vision = VisionService(says(), JvmTestImageOps),
                    web = FakeWebPort(), inlineScreen = true, deepLinks = true,
                    memory = mem, utterances = UserUtterances(), sandbox = FakeSandbox(SandboxStatus.Ready(network = false)), workspace = { "w" },
                    personalSkills = com.shlok.ezer.core.engine.skills.InMemoryPersonalSkills(),
                    runSpec = com.shlok.ezer.core.run.RunSpec(com.shlok.ezer.core.run.RunId("t"), "t", "thread",
                        priorTurns = listOf(Turn("Earlier", "OK", "succeeded", runId = "r1"))),
                    childHost = com.shlok.ezer.core.run.ChildRunHost { spec, _ ->
                        com.shlok.ezer.core.run.ChildResult(spec.id, com.shlok.ezer.core.run.ChildPhase.Completed, "") },
                    runRecords = NoRecords,
                    miniapps = NoMiniApps,
                )
            }, SpeedFlags(inlineScreen = true, batchSteps = true, deepLinks = true), mem)
        },
    )

    
    private fun offered(c: Combo, open: Boolean = true): FakeRequestCapture = runBlocking {
        val m = FakeRequestCapture()
        AgentLoop(m, c.tools(), SystemPrompt.identity(), flags = c.flags, memory = c.memory)
            .run("t", if (open) listOf(Turn("Earlier", "OK", "succeeded", groups = listOf("phone", "web", "sandbox"))) else emptyList())
        m
    }

    
    @Test fun systemPromptPerCombination() {
        for ((name, c) in combos) {
            val m = offered(c)
            PromptSurface.check("system/$name", PromptSurface.system(m.system!!, m.tools))
        }
    }

    @Test fun toolDefinitions() {
        val all = combos.values.flatMap { offered(it).tools + offered(it, open = false).tools }
            .distinctBy { it.name + it.description + it.parametersJsonSchema }.sortedBy { it.name }
        PromptSurface.check("tools", PromptSurface.tools(all))
    }

    
    @Test fun layeredSurfaces() {
        val c = combos.getValue("everything")
        val sizes = StringBuilder()
        for ((name, groups) in LAYERS) {
            val m = FakeRequestCapture()
            val prior = if (groups.isEmpty()) emptyList() else listOf(Turn("Earlier", "OK", "succeeded", groups = groups))
            runBlocking { AgentLoop(m, c.tools(), SystemPrompt.identity(), flags = c.flags, memory = c.memory, confirmations = null).run("t", prior) }
            PromptSurface.check("layers/$name", PromptSurface.layer(m.system!!, m.tools))
            val system = m.system!!.toByteArray().size
            val tools = m.tools.sumOf { (it.name + it.description + it.parametersJsonSchema).toByteArray().size }
            val tokens = TokenEstimate.of(listOf(com.shlok.ezer.core.model.Message(com.shlok.ezer.core.model.Role.User,
                listOf(Part.Text(m.system!! + m.tools.joinToString("") { it.name + it.description + it.parametersJsonSchema })), com.shlok.ezer.core.model.Author.Ezer)))
            sizes.appendLine("$name: system $system bytes, ${m.tools.size} tools $tools bytes, total ${system + tools} bytes, ~$tokens tokens")
        }
        print(sizes)
        PromptSurface.check("layers/sizes", sizes.toString())
    }

    @Test fun rolePrompts() {
        PromptSurface.check("roles", PromptSurface.roles())
    }

    
    @Test fun personaLayer() {
        PromptSurface.check("persona/layer", com.shlok.ezer.core.engine.prompt.PersonaPrompt.layer("Test persona", "Lead with the conclusion, then expand; few exclamation marks.")!!)
    }

    
    @Test fun personaRenamed() {
        val identity = SystemPrompt.identity("Kaguya").substringBefore("\n\nPrinciples:")
        val layer = com.shlok.ezer.core.engine.prompt.PersonaPrompt.layer("Test persona", "Lead with the conclusion.", assistant = "Kaguya")!!.substringBefore("\n\nWhat the persona may change")
        PromptSurface.check("persona/renamed", identity + "\n\n---\n\n" + layer)
    }

    
    @Test fun personaLayerWithOptions() {
        val style = com.shlok.ezer.core.prompt.PersonaStyle(
            base = com.shlok.ezer.core.prompt.PersonaStyle.Base.Crisp,
            emoji = com.shlok.ezer.core.prompt.PersonaStyle.Level.Less,
            length = com.shlok.ezer.core.prompt.PersonaStyle.Level.Less,
            progress = com.shlok.ezer.core.prompt.PersonaStyle.Level.Less,
        )
        PromptSurface.check("persona/layer-options", com.shlok.ezer.core.engine.prompt.PersonaPrompt.layer("Test persona", "Lead with the conclusion, then expand; few exclamation marks.", style)!!)
    }

    @Test fun feedbackFromTools() {
        PromptSurface.check("feedback-tools", runBlocking { PromptSurfaceFeedback.tools() })
    }

    @Test fun feedbackFromLoop() {
        PromptSurface.check("feedback-loop", PromptSurfaceFeedback.loop())
    }

    private object NoRecords : com.shlok.ezer.core.run.record.RunRecords {
        override suspend fun summary(runId: String): com.shlok.ezer.core.run.record.RunSummary? = null
        override suspend fun events(runId: String) = emptyList<com.shlok.ezer.core.run.record.RunEvent>()
    }

    
    private class FakeRequestCapture : com.shlok.ezer.core.model.ChatModel {
        override val capabilities = com.shlok.ezer.core.model.Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
        var system: String? = null
        var tools: List<com.shlok.ezer.core.model.ToolSpec> = emptyList()
        override suspend fun complete(system: String, messages: List<com.shlok.ezer.core.model.Message>, tools: List<com.shlok.ezer.core.model.ToolSpec>): ModelReply {
            if (this.system == null) { this.system = system; this.tools = tools }
            return com.shlok.ezer.core.testing.answerReply("ok")
        }
    }
}
