package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.engine.model.RequestWatch
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** The run asked for something else than the recorded one. An [Error], so that a run which handles exceptions cannot carry on with it. */
class ReplayMismatch(message: String) : Error(message)

enum class ToolReplay {
    /**
     * Needs no phone and no network. A call gets the recorded result, and what happened inside of it is skipped. Only tools that asked the
     * phone do run, on the recorded answers of the phone, because the engine remembers what they read. Their results are compared.
     */
    Recorded,

    /** All tools run, for example with a fake web page, and each result has to be the recorded one. */
    Checked,
}

/**
 * Plays a [recording] back. Every request and every tool call has to be the recorded one, in the recorded order of that model and of the
 * tools. The first difference is thrown at once, and again by everything that comes after it. Call [finish] at the end: it reports what was
 * recorded and never asked for.
 *
 * The clock is not compared, because a new engine may look at it more or less often. Between two recorded steps it shows the times that were
 * read there, and then keeps showing the last one.
 *
 * With [pace] the recorded waiting times are waited again. A call that was stopped in the recording has to be stopped again within
 * [stopWaitMs].
 */
class RunReplay(
    private val recording: Recording,
    private val toolReplay: ToolReplay = ToolReplay.Recorded,
    private val pace: Boolean = false,
    private val stopWaitMs: Long = 30_000,
) : RunTape {
    private class Step(val index: Int, val line: JsonObject) {
        var used = false
        val inside: Int? get() = line.int("in")
        val call: Int get() = requireNotNull(line.call) { "Line ${index + 1} of the recording has no call number" }
    }

    private val lock = Any()
    private val insideKey = InsideCall.Key()
    private val lines = recording.lines
    private val steps = lines.withIndex().filter { it.value.type in STEPS }.map { Step(it.index, it.value) }
    private val following: Map<Int, List<Step>> = lines.withIndex()
        .filter { it.value.type in ANSWERS }.map { Step(it.index, it.value) }.groupBy { it.call }
    private val asked: Map<Int, FullRequest> = HashMap<String, RequestView>().let { views ->
        steps.filter { it.line.type == Recording.REQUEST }.associate { s ->
            s.call to views.getOrPut(s.line.str("model").orEmpty()) { RequestView() }.restore(s.line)
        }
    }
    private val detail = if (asked.values.any { it.system is JsonObject }) PromptDetail.Mark else PromptDetail.Full
    private var problem: ReplayMismatch? = null

    private var position = 0
    private var clockLine = -1
    private var clockReads = 0L
    private var lastTime: Long? = null

    val settings: Map<String, String> get() = recording.settings

    private fun fail(message: String): Nothing {
        val first = synchronized(lock) { problem ?: ReplayMismatch(message).also { problem = it } }
        throw first
    }

    private fun check() { synchronized(lock) { problem }?.let { throw it } }

    private fun reached(index: Int) = synchronized(lock) { if (index > position) position = index }

    /** The next unused step that [wanted] takes. */
    private fun next(what: String, wanted: (JsonObject) -> Boolean): Step = synchronized(lock) {
        check()
        val step = steps.firstOrNull { !it.used && wanted(it.line) }
            ?: fail("$what, but the recording \"${recording.name}\" holds no more of them" + if (recording.complete) "" else ". It was broken off before its end")
        step.used = true
        reached(step.index)
        step
    }

    override fun model(label: String, inner: () -> ChatModel): ChatModel = model(label)

    /** Needs no real model: name and capabilities come from the recording as well. */
    fun model(label: String): ChatModel {
        val line = lines.firstOrNull { it.type == Recording.MODEL && it.str("label") == label } ?: fail("The recording has no model \"$label\"")
        val capabilities = MessageJson.capabilities(line.obj("capabilities") ?: JsonObject(emptyMap()))
        val name = line.str("name").orEmpty()
        return if (line.bool("stream") == true) PlayedStreamingModel(label, name, capabilities) else PlayedModel(label, name, capabilities)
    }

    private open inner class PlayedModel(private val label: String, override val name: String, override val capabilities: Capabilities) : ChatModel {
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            play(system, messages, tools, stream = false) {}

        protected suspend fun play(system: String, messages: List<Message>, tools: List<ToolSpec>, stream: Boolean, onText: (String) -> Unit): ModelReply {
            val step = next("Model \"$label\" is asked once more") { it.type == Recording.REQUEST && it.str("model") == label }
            val call = step.call
            val was = asked.getValue(call)
            val now = MessageJson.request(system, messages, tools, detail)
            val difference = JsonDifference.first(was.system, now.system, "system text")
                ?: JsonDifference.first(was.tools, now.tools, "tools")
                ?: JsonDifference.first(JsonArray(was.messages), JsonArray(now.messages), "messages")
                ?: if (stream != (step.line.bool("stream") == true)) "streaming was ${!stream} and is $stream now" else null
            if (difference != null) fail("Request $call to model \"$label\" is not the recorded one: $difference")
            var text = ""
            for (answer in following[call].orEmpty()) {
                val line = answer.line
                pause(call, line)
                when (line.type) {
                    Recording.PIECE -> {
                        reached(answer.index)
                        text = line.str("text") ?: (text + line.str("add").orEmpty())
                        currentCoroutineContext()[RequestWatch]?.moved()
                        onText(text)
                    }
                    Recording.REPLY -> { reached(answer.index); return MessageJson.reply(line) }
                    else -> broken(call, answer)
                }
            }
            cutOff(call)
        }
    }

    private inner class PlayedStreamingModel(label: String, name: String, capabilities: Capabilities) :
        PlayedModel(label, name, capabilities), StreamingChatModel {
        override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply =
            play(system, messages, tools, stream = true, onText)
    }

    private fun cutOff(call: Int): Nothing = fail("The recording ends in the middle of call $call, so nobody knows what came back")

    private suspend fun pause(call: Int, line: JsonObject) {
        val wait = line.long("afterMs") ?: 0
        if (!pace || wait <= 0) return
        try {
            delay(wait)
        } catch (e: CancellationException) {
            if (line.type != Recording.STOPPED) note("Call $call was stopped, but in the recording it went on")
            throw e
        }
    }

    private fun note(message: String) = synchronized(lock) { if (problem == null) problem = ReplayMismatch(message) }

    private suspend fun broken(call: Int, answer: Step): Nothing {
        if (answer.line.type == Recording.ERROR) {
            reached(answer.index)
            throw ErrorJson.read(answer.line.obj("error") ?: JsonObject(emptyMap()))
        }
        if (answer.line.type != Recording.STOPPED) fail("Call $call has an answer of type ${answer.line.type}, which does not belong there")
        try {
            delay(stopWaitMs)
        } finally {
            reached(answer.index)
        }
        fail("Call $call was stopped in the recording, and now nobody stopped it within $stopWaitMs ms")
    }

    override val tools: ToolEdge = object : ToolEdge {
        override suspend fun call(name: String, args: JsonObject, changes: Boolean, run: suspend () -> ToolExecution): ToolExecution {
            val inside = currentCoroutineContext()[insideKey]?.call
            val step = next("Tool $name is called once more") { it.type == Recording.TOOL && it.int("in") == inside }
            val was = step.line
            if (was.str("name") != name) fail("Tool call ${step.call} is $name, recorded was ${was.str("name")}")
            JsonDifference.first(was["args"], args, "arguments")?.let { fail("Tool call ${step.call} to $name is not the recorded one: $it") }
            if (changes != (was.bool("changes") == true)) fail("Tool call ${step.call}: $name counts as a tool that ${if (changes) "changes something" else "only reads"}, recorded was the opposite")
            val answer = following[step.call].orEmpty().firstOrNull() ?: cutOff(step.call)
            return if (toolReplay == ToolReplay.Checked || onlyAskedPhone(step.call)) checked(step, answer, name, run) else played(step, answer)
        }
    }

    private suspend fun played(step: Step, answer: Step): ToolExecution {
        skipInside(step.call)
        pause(step.call, answer.line)
        if (answer.line.type != Recording.RESULT) broken(step.call, answer)
        reached(answer.index)
        return ToolJson.read(answer.line)
    }

    /** Not for a subtask: it has its own models, and those may not be there. */
    private fun onlyAskedPhone(call: Int): Boolean {
        val all = generateSequence(steps.filter { it.inside == call }) { level -> steps.filter { s -> level.any { it.call == s.inside } } }
            .takeWhile { it.isNotEmpty() }.flatten().toList()
        return all.any { it.line.type == Recording.PORT } && all.none { it.line.type == Recording.REQUEST }
    }

    private fun skipInside(call: Int): Unit = synchronized(lock) {
        steps.filter { !it.used && it.inside == call }.forEach { it.used = true; skipInside(it.call) }
    }

    private suspend fun checked(step: Step, answer: Step, name: String, run: suspend () -> ToolExecution): ToolExecution {
        val call = step.call
        val result = try {
            withContext(InsideCall(insideKey, call)) { run() }
        } catch (e: CancellationException) {
            if (answer.line.type != Recording.STOPPED) note("Tool call $call to $name was stopped, but in the recording it went on")
            reached(answer.index)
            throw e
        } catch (e: Exception) {
            val was = answer.line["error"]
            JsonDifference.first(was, ErrorJson.write(e), "error")?.let { fail("Tool call $call to $name failed in another way than recorded: $it") }
            reached(answer.index)
            throw e
        }
        if (answer.line.type != Recording.RESULT) fail("Tool call $call to $name gave a result, the recorded one ended with ${answer.line.type}")
        val was = JsonObject(answer.line.filterKeys { it !in FRAME })
        JsonDifference.first(was, ToolJson.write(result), "result")?.let { fail("Tool call $call to $name gave another result than recorded: $it") }
        reached(answer.index)
        return result
    }

    /** The phone is never asked, in both kinds of [ToolReplay]. */
    override val ports: PortEdge = object : PortEdge {
        override suspend fun <T> call(
            port: String, name: String, args: JsonObject, write: ((T) -> JsonElement)?, read: ((JsonElement) -> T)?, run: suspend () -> T,
        ): T {
            val inside = currentCoroutineContext()[insideKey]?.call
            val step = next("The $port is asked once more, for $name") { it.type == Recording.PORT && it.str("port") == port && it.int("in") == inside }
            val was = step.line.str("name")
            if (was != name) fail("Call ${step.call} to the $port is $name, recorded was $was")
            JsonDifference.first(step.line["args"], args, "arguments")?.let { fail("Call ${step.call} to the $port, $name, is not the recorded one: $it") }
            val answer = following[step.call].orEmpty().firstOrNull() ?: cutOff(step.call)
            pause(step.call, answer.line)
            if (answer.line.type != Recording.RESULT) broken(step.call, answer)
            reached(answer.index)
            if (read == null || answer.line.bool("notKept") == true) fail("The $port answered $name, and that answer is not kept in recordings")
            return try {
                read(answer.line["value"] ?: JsonNull)
            } catch (e: ReplayMismatch) {
                fail(e.message.orEmpty())
            }
        }
    }

    override fun clock(inner: () -> Long): () -> Long = { time() }

    private fun time(): Long = synchronized(lock) {
        val here = lines.getOrNull(position + 1)?.takeIf { it.type == Recording.CLOCK }
        if (here != null) {
            if (clockLine != position + 1) { clockLine = position + 1; clockReads = 0 }
            var left = clockReads++
            for (read in here["reads"] as? JsonArray ?: JsonArray(emptyList())) {
                val pair = read as? JsonArray ?: continue
                val at = pair.getOrNull(0).number() ?: continue
                lastTime = at
                val times = pair.getOrNull(1).number() ?: 1
                if (left < times) return at
                left -= times
            }
        }
        lastTime ?: lines.firstOrNull { it.type == Recording.CLOCK }?.let { ((it["reads"] as? JsonArray)?.firstOrNull() as? JsonArray)?.firstOrNull().number() }
            ?: fail("The run looks at the clock, but the recording holds no time")
    }

    private fun JsonElement?.number(): Long? = (this as? JsonPrimitive)?.longOrNull

    override fun made(of: String, make: () -> String): String =
        next("A value for \"$of\" is made once more") { it.type == Recording.MADE && it.str("of") == of }.line.str("value").orEmpty()

    override fun given(kind: String, value: () -> String): String =
        next("The run is given \"$kind\" once more") { it.type == Recording.GIVEN && it.str("kind") == kind }.line.str("value").orEmpty()

    override fun end(state: String, text: String) {
        val was = next("The run ends once more") { it.type == Recording.END }.line
        JsonDifference.first(was["state"], JsonPrimitive(state), "state")?.let { fail("The run ended in another way: $it") }
        JsonDifference.first(was["text"], JsonPrimitive(text), "text")?.let { fail("The run ended with other words: $it") }
    }

    /** What was recorded and not asked for. */
    fun leftovers(): List<String> = synchronized(lock) {
        steps.filter { !it.used }.map { s ->
            val o = s.line
            when (o.type) {
                Recording.REQUEST -> "request ${s.call} to model \"${o.str("model")}\""
                Recording.TOOL -> "tool call ${s.call} to ${o.str("name")} with ${JsonDifference.short(o["args"].toString())}"
                Recording.PORT -> "call ${s.call} to the ${o.str("port")}, ${o.str("name")}"
                Recording.GIVEN -> "given \"${o.str("kind")}\""
                Recording.MADE -> "value made for \"${o.str("of")}\""
                else -> "the end of the run"
            }
        }
    }

    /** Throws the first difference, or a list of what is left over. */
    fun finish() {
        check()
        val left = leftovers()
        if (left.isNotEmpty()) fail("The recording \"${recording.name}\" holds ${left.size} more steps that did not happen now: ${left.joinToString("; ")}")
    }

    private companion object {
        val STEPS = setOf(Recording.REQUEST, Recording.TOOL, Recording.PORT, Recording.GIVEN, Recording.MADE, Recording.END)
        val ANSWERS = setOf(Recording.PIECE, Recording.REPLY, Recording.RESULT, Recording.ERROR, Recording.STOPPED)
        val FRAME = setOf("type", "call", "afterMs")
    }
}

/** Finds the first place where two JSON values differ and shows it with a little text around it. */
internal object JsonDifference {
    private const val AROUND = 60

    fun first(was: JsonElement?, now: JsonElement?, where: String): String? {
        if (was == now) return null
        if (was is JsonObject && now is JsonObject) {
            for (k in was.keys + now.keys) first(was[k], now[k], "$where, $k")?.let { return it }
            return null
        }
        if (was is JsonArray && now is JsonArray) {
            for (i in 0 until minOf(was.size, now.size)) first(was[i], now[i], "$where, number ${i + 1}")?.let { return it }
            val (longer, more) = if (was.size > now.size) was to "missing" else now to "new"
            return "$where: ${was.size} recorded, ${now.size} now; $more is ${short(longer[minOf(was.size, now.size)].toString())}"
        }
        if (was is JsonPrimitive && now is JsonPrimitive && was.isString && now.isString) return text(was.content, now.content, where)
        return "$where: recorded ${shown(was)}, now ${shown(now)}"
    }

    private fun text(was: String, now: String, where: String): String {
        val at = was.zip(now).takeWhile { (a, b) -> a == b }.size
        fun around(s: String) = (if (at > AROUND) "…" else "") + s.substring(maxOf(0, at - AROUND), minOf(s.length, at + AROUND)) + if (s.length > at + AROUND) "…" else ""
        return "$where, character ${at + 1}: recorded \"${around(was)}\", now \"${around(now)}\""
    }

    private fun shown(e: JsonElement?) = when {
        e == null -> "nothing"
        e is JsonPrimitive && e.isString -> "\"${short(e.contentOrNull.orEmpty())}\""
        else -> short(e.toString())
    }

    fun short(s: String): String = if (s.length <= 160) s else s.take(160) + "… (${s.length} characters)"
}
