package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.engine.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Everything a run gets from outside goes through one of these. [Off] only passes it on, [RunRecorder] writes it down as well and
 * [RunReplay] gives back what was written down.
 */
interface RunTape {
    /** [label] is the part the model plays in the run. Each model of a run needs its own. A group of models is wrapped member by member. */
    fun model(label: String, inner: () -> ChatModel): ChatModel

    val tools: ToolEdge

    /** The phone. See [through] for a screen. */
    val ports: PortEdge

    fun clock(inner: () -> Long): () -> Long

    /** A random id or number. [of] says what it is for. */
    fun made(of: String, make: () -> String): String

    /** The goal, an answer, a new message: what somebody outside of the run puts in. */
    fun given(kind: String, value: () -> String): String

    fun end(state: String, text: String)

    object Off : RunTape {
        override fun model(label: String, inner: () -> ChatModel) = inner()
        override val tools = object : ToolEdge {
            override suspend fun call(name: String, args: JsonObject, changes: Boolean, run: suspend () -> ToolExecution) = run()
        }
        override val ports = object : PortEdge {
            override suspend fun <T> call(port: String, name: String, args: JsonObject, write: ((T) -> JsonElement)?, read: ((JsonElement) -> T)?, run: suspend () -> T) = run()
        }
        override fun clock(inner: () -> Long) = inner
        override fun made(of: String, make: () -> String) = make()
        override fun given(kind: String, value: () -> String) = value()
        override fun end(state: String, text: String) {}
    }
}

/** [changes]: the tool may change something outside of the run, so doing it twice or not at all matters. */
interface ToolEdge {
    suspend fun call(name: String, args: JsonObject, changes: Boolean, run: suspend () -> ToolExecution): ToolExecution
}

/** The same tool, with every use of it going through [edge]. */
internal fun AgentTool.through(edge: ToolEdge): AgentTool = TapedTool(this, edge)

private class TapedTool(private val inner: AgentTool, private val edge: ToolEdge) : AgentTool by inner {
    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution =
        edge.call(inner.name, a.o, inner.risk != Risk.Read) { inner.execute(a, ctx) }
}

/** Marks what happens inside of a tool call, such as the steps of a batch or a subtask. Each tape numbers its calls itself, so each has its own [Key]. */
internal class InsideCall(key: Key, val call: Int) : AbstractCoroutineContextElement(key) {
    class Key : CoroutineContext.Key<InsideCall>
}
