package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.agent.AgentLoop
import com.shlok.ezer.core.agent.CoreSections
import com.shlok.ezer.core.agent.RetryPolicy
import com.shlok.ezer.core.agent.SpeedFlags
import com.shlok.ezer.core.agent.SystemPrompt
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.cap.mcp.McpCapability
import com.shlok.ezer.core.cap.mcp.McpConnection
import com.shlok.ezer.core.assembly.LegacyWebPortAdapter
import com.shlok.ezer.core.engine.phone.PHONE_FAMILY
import com.shlok.ezer.core.engine.phone.PhoneCapability
import com.shlok.ezer.core.engine.screen.session.Interfaces
import com.shlok.ezer.core.engine.screen.tools.ScreenTool
import com.shlok.ezer.core.engine.web.PagePacing
import com.shlok.ezer.core.engine.web.WEB_FAMILY
import com.shlok.ezer.core.engine.web.WebCapability
import com.shlok.ezer.core.cap.web.WebPort
import com.shlok.ezer.core.general.GeneralGroup
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.run.ChildRunHost
import com.shlok.ezer.core.run.RunSpec
import com.shlok.ezer.core.screen.uistate.ScreenPort
import com.shlok.ezer.core.testing.FakeChatModel
import com.shlok.ezer.core.testing.FakeScript
import com.shlok.ezer.core.testing.fakeModel
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.tool.ToolConfig
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDispatcher
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.trigger.Scheduled
import com.shlok.ezer.core.trigger.TriggerDefinition
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.ZoneOffset

/** Builds a run of today's engine the way the app does, with everything from outside going through [tape]. */
internal class EngineStage(val tape: RunTape) {
    private var time = 1_761_300_000_000L
    val clock = tape.clock { time.also { time += 250 } }

    /** Tools make random ids of their own. The recorded files have to come out the same each time. */
    private val steady = LinkedHashMap<String, String>()

    fun given(kind: String, value: String): String = tape.given(kind) { value }

    fun model(label: String, script: FakeScript.() -> Unit): ChatModel = tape.model(label) { StreamedFake(fakeModel(label, script = script)) }

    fun tools(
        screen: ScreenPort = FakeScreen(), web: WebPort? = null, mcp: List<McpConnection> = emptyList(), childHost: ChildRunHost? = null,
        schedule: ((TriggerDefinition) -> Scheduled)? = null, spec: RunSpec? = null, tables: Boolean = false,
    ): ToolDispatcher {
        val capabilities = listOf(
            PhoneCapability(screen.through(tape), deepLinks = false, screenTools = ScreenTool.of(PHONE_FAMILY)),
            WebCapability(web?.let(::LegacyWebPortAdapter), null, PagePacing.Off, screenTools = ScreenTool.of(WEB_FAMILY)),
        ) + mcp.map { McpCapability(it, "mcp:${it.endpoint.serverId}") }
        val config = ToolConfig(visionEnabled = false, skills = null, recordFrames = false, vision = null, inlineScreen = tables, adaptiveVision = false,
            memory = null, profile = null, utterances = null, conversationId = "thread", imageOps = null, scheduleTrigger = schedule, childHost = childHost, runSpec = spec)
        return ToolDispatcher(capabilities, (GeneralGroup.tools + capabilities.flatMap { it.tools() }).map { SteadyIds(it).through(tape.tools) },
            listOf(CoreSections) + capabilities, config, { ctx -> Interfaces.attach(ctx, capabilities.mapNotNull { it.surface }, false) },
            emptyMap(), emptyMap(), emptyMap(), emptyMap(), dynamicCapabilities = capabilities.filter { it.dynamicAvailability }.map { it.id }.toSet())
    }

    fun loop(model: ChatModel, tools: ToolDispatcher, flags: SpeedFlags = SpeedFlags.OFF, backups: List<ChatModel> = emptyList(), maxSteps: Int = 20) =
        AgentLoop(model, tools, SystemPrompt.identity(), maxSteps, flags = flags, clock = clock, zone = ZoneOffset.UTC, streamReplies = true,
            retry = RetryPolicy(jitter = { tape.made("retry wait") { "0.5" }.toDouble() }), modelFallbacks = backups, reviewFinalAnswer = false)

    private inner class SteadyIds(private val inner: AgentTool) : AgentTool by inner {
        override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
            val r = inner.execute(a, ctx)
            val text = r.content.toString()
            if (UUID.find(text) == null) return r
            val fixed = UUID.replace(text) { m -> synchronized(steady) { steady.getOrPut(m.value) { "00000000-0000-0000-0000-%012d".format(steady.size + 1) } } }
            return r.with(content = Json.parseToJsonElement(fixed).jsonObject)
        }
    }

    private companion object {
        val UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}

/** Shows the text of a scripted reply in pieces of nine characters, each time with everything before it, like the real models. */
internal class StreamedFake(private val inner: FakeChatModel) : StreamingChatModel, ChatModel by inner {
    override suspend fun completeStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply = inner.complete(system, messages, tools).also { r ->
        val text = r.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        for (end in 9 until text.length step 9) onText(text.take(end))
        if (text.isNotEmpty()) onText(text)
    }
}

/** Records with [recorder] what [below] plays, so that the order of a replay can be compared as well. */
internal class RecordedAgain(private val recorder: RunRecorder, private val below: RunTape) : RunTape {
    override fun model(label: String, inner: () -> ChatModel) = recorder.model(label) { below.model(label, inner) }
    override val tools = object : ToolEdge {
        override suspend fun call(name: String, args: JsonObject, changes: Boolean, run: suspend () -> ToolExecution) =
            recorder.tools.call(name, args, changes) { below.tools.call(name, args, changes, run) }
    }
    override val ports = object : PortEdge {
        override suspend fun <T> call(port: String, name: String, args: JsonObject, write: ((T) -> JsonElement)?, read: ((JsonElement) -> T)?, run: suspend () -> T) =
            recorder.ports.call(port, name, args, write, read) { below.ports.call(port, name, args, write, read, run) }
    }
    override fun clock(inner: () -> Long) = recorder.clock(below.clock(inner))
    override fun made(of: String, make: () -> String) = recorder.made(of) { below.made(of, make) }
    override fun given(kind: String, value: () -> String) = recorder.given(kind) { below.given(kind, value) }
    override fun end(state: String, text: String) { below.end(state, text); recorder.end(state, text) }
}

internal val TaskState.words: String
    get() = when (this) {
        is TaskState.Succeeded -> answer
        is TaskState.Failed -> reason
        else -> ""
    }
