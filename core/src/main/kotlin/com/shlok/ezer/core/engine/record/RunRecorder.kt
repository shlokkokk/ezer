package com.shlok.ezer.core.engine.record

import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.StreamingChatModel
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption

/**
 * Writes down what a run gets from outside. Every line is handed to the system at once, so after a crash the file is complete up to the last
 * line. When a line cannot be written, the recording stops and says why in [problem]; the run itself goes on.
 *
 * It is never on by itself: a run is only recorded when its models, tools and clock are built through this tape. What it writes is raw and
 * may hold anything the user said or saw. Use [RecordingCleaner] and read the result yourself before a recording leaves the machine.
 *
 * [elapsed] is a stopwatch in milliseconds. Without it the time between streamed pieces is not kept.
 */
class RunRecorder(
    file: File, name: String, settings: Map<String, String> = emptyMap(),
    private val detail: PromptDetail = PromptDetail.Full,
    private val elapsed: () -> Long = { 0L },
) : RunTape, Closeable {
    private val lock = Any()
    private val insideKey = InsideCall.Key()
    private val out = file.absoluteFile.let { f ->
        f.parentFile?.mkdirs()
        // An existing file belongs to another run, maybe to one that is still being recorded.
        Files.newOutputStream(f.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
    }
    private var calls = 0
    private val labels = HashSet<String>()
    private val reads = ArrayList<LongArray>()
    private var closed = false

    @Volatile var problem: IOException? = null
        private set

    init {
        line(Recording.HEAD) {
            put("version", Recording.VERSION); put("name", name)
            put("settings", JsonObject(settings.mapValues { JsonPrimitive(it.value) }))
        }
    }

    private fun line(type: String, call: Int? = null, build: JsonObjectBuilder.() -> Unit = {}) = synchronized(lock) {
        flushClock()
        write(buildJsonObject { put("type", type); call?.let { put("call", it) }; build() })
    }

    private fun write(o: JsonObject) {
        if (closed || problem != null) return
        try {
            out.write((JsonLine.write(o) + "\n").toByteArray())
        } catch (e: IOException) {
            problem = e
        }
    }

    private fun flushClock() {
        if (reads.isEmpty()) return
        write(buildJsonObject {
            put("type", Recording.CLOCK)
            put("reads", JsonArray(reads.map { (at, times) -> JsonArray(listOf(JsonPrimitive(at), JsonPrimitive(times))) }))
        })
        reads.clear()
    }

    private fun nextCall(): Int = synchronized(lock) { ++calls }

    override fun model(label: String, inner: () -> ChatModel): ChatModel {
        val model = inner()
        synchronized(lock) { require(labels.add(label)) { "Two models are recorded as \"$label\"" } }
        line(Recording.MODEL) {
            put("label", label); put("name", model.name); put("stream", model is StreamingChatModel)
            put("capabilities", MessageJson.capabilities(model.capabilities))
        }
        return if (model is StreamingChatModel) RecordedStreamingModel(label, model) else RecordedModel(label, model)
    }

    private open inner class RecordedModel(private val label: String, private val inner: ChatModel) : ChatModel {
        private val view = RequestView()
        override val capabilities get() = inner.capabilities
        override val name: String get() = inner.name

        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            recorded(system, messages, tools, stream = false) { inner.complete(system, messages, tools) }

        protected suspend fun recorded(
            system: String, messages: List<Message>, tools: List<ToolSpec>, stream: Boolean, ask: suspend (piece: (String) -> Unit) -> ModelReply,
        ): ModelReply {
            val inside = currentCoroutineContext()[insideKey]?.call
            val full = MessageJson.request(system, messages, tools, detail)
            val call = synchronized(lock) {
                nextCall().also { n ->
                    line(Recording.REQUEST, n) {
                        inside?.let { put("in", it) }
                        put("model", label)
                        if (stream) put("stream", true)
                        view.shorten(full).forEach { (k, v) -> put(k, v) }
                    }
                }
            }
            val watch = Watch()
            var shown = ""
            return outcomeOf(call, watch) {
                ask { text ->
                    line(Recording.PIECE, call) {
                        // Models send the whole text so far each time. Only what is new is written.
                        if (text.startsWith(shown)) put("add", text.substring(shown.length)) else put("text", text)
                        shown = text
                        waited(watch)
                    }
                }.also { r -> line(Recording.REPLY, call) { MessageJson.reply(r).forEach { (k, v) -> put(k, v) }; waited(watch) } }
            }
        }
    }

    private inner class RecordedStreamingModel(label: String, private val inner: StreamingChatModel) : RecordedModel(label, inner), StreamingChatModel {
        override suspend fun completeStreaming(
            system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
        ): ModelReply = recorded(system, messages, tools, stream = true) { piece ->
            inner.completeStreaming(system, messages, tools) { piece(it); onText(it) }
        }
    }

    private inner class Watch {
        private var last = elapsed()
        fun lap(): Long = elapsed().let { now -> (now - last).also { last = now } }
    }

    private fun JsonObjectBuilder.waited(watch: Watch) { watch.lap().takeIf { it > 0 }?.let { put("afterMs", it) } }

    private suspend fun <T> outcomeOf(call: Int, watch: Watch, run: suspend () -> T): T = try {
        run()
    } catch (e: CancellationException) {
        line(Recording.STOPPED, call) { waited(watch) }
        throw e
    } catch (e: Throwable) {
        line(Recording.ERROR, call) { put("error", ErrorJson.write(e)); waited(watch) }
        throw e
    }

    override val tools: ToolEdge = object : ToolEdge {
        override suspend fun call(name: String, args: JsonObject, changes: Boolean, run: suspend () -> ToolExecution): ToolExecution {
            val inside = currentCoroutineContext()[insideKey]?.call
            val call = synchronized(lock) {
                nextCall().also { n ->
                    line(Recording.TOOL, n) { inside?.let { put("in", it) }; put("name", name); put("args", args); if (changes) put("changes", true) }
                }
            }
            val watch = Watch()
            return outcomeOf(call, watch) {
                withContext(InsideCall(insideKey, call)) { run() }.also { r ->
                    line(Recording.RESULT, call) { ToolJson.write(r).forEach { (k, v: JsonElement) -> put(k, v) }; waited(watch) }
                }
            }
        }
    }

    override val ports: PortEdge = object : PortEdge {
        override suspend fun <T> call(
            port: String, name: String, args: JsonObject, write: ((T) -> JsonElement)?, read: ((JsonElement) -> T)?, run: suspend () -> T,
        ): T {
            val inside = currentCoroutineContext()[insideKey]?.call
            val call = synchronized(lock) {
                nextCall().also { n -> line(Recording.PORT, n) { inside?.let { put("in", it) }; put("port", port); put("name", name); put("args", args) } }
            }
            val watch = Watch()
            return outcomeOf(call, watch) {
                run().also { r -> line(Recording.RESULT, call) { if (write == null) put("notKept", true) else put("value", write(r)); waited(watch) } }
            }
        }
    }

    override fun clock(inner: () -> Long): () -> Long = {
        inner().also { now ->
            synchronized(lock) {
                val last = reads.lastOrNull()
                if (last != null && last[0] == now) last[1]++ else reads += longArrayOf(now, 1)
            }
        }
    }

    override fun made(of: String, make: () -> String): String =
        make().also { line(Recording.MADE) { put("of", of); put("value", it) } }

    override fun given(kind: String, value: () -> String): String =
        value().also { line(Recording.GIVEN) { put("kind", kind); put("value", it) } }

    override fun end(state: String, text: String) = line(Recording.END) { put("state", state); put("text", text) }

    override fun close(): Unit = synchronized(lock) {
        if (closed) return
        flushClock()
        closed = true
        try { out.close() } catch (e: IOException) { problem = problem ?: e }
    }
}
