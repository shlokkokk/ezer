package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.ModelReply
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Response
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Builds the reply of one service, either from a whole answer or from the events of a stream. */
internal abstract class ReplyReader {
    /** True once a stream has said everything that a reply needs. */
    abstract val complete: Boolean

    abstract fun whole(root: JsonObject): ModelReply

    /** Gives true after the last event. */
    abstract fun event(root: JsonObject): Boolean

    /** The mark that ends the streams of some services. */
    open fun done() = Unit

    /** The reply of a [complete] stream. */
    abstract fun end(): ModelReply

    open fun errorIn(root: JsonObject): JsonElement? = root["error"]
}

/** An HTTP answer. [check] throws the error that stands inside it, [lost] names a failed read. */
internal class Answer(
    private val response: Response, private val silence: Silence, private val watch: RequestWatch?,
    private val canceled: () -> Boolean, private val lost: (IOException) -> ModelError,
) {
    private enum class Form { Whole, Events, Page, Empty }

    val status get() = response.code
    val ok get() = response.isSuccessful
    val retryAfter get() = response.header("Retry-After")
    private val source = response.body!!.source()

    fun errorText(): String {
        // The status says enough when the text breaks off.
        try { source.request(MAX_ERROR) } catch (e: IOException) { }
        return source.buffer.let { it.readUtf8(minOf(it.size, MAX_ERROR)) }
    }

    /** [begun] is called after the first event that is no error. */
    fun read(reader: ReplyReader, check: (JsonElement?, Boolean) -> Unit, begun: () -> Unit): ModelReply {
        val form = try { form() } catch (e: IOException) { throw lost(e) }
        when (form) {
            Form.Whole -> return reader.whole(whole().also { check(reader.errorIn(it), false) })
            Form.Page -> throw ModelError.BadResponse("This is not a model reply (Content-Type: ${response.header("Content-Type")})")
            Form.Empty -> throw ModelError.StreamCut()
            Form.Events -> Unit
        }
        try {
            events(reader, check, begun)
        } catch (e: ModelError) {
            // The reply is there, only the goodbye is missing.
            if (!reader.complete || (e !is ModelError.Network && e !is ModelError.Proxy)) throw e
        }
        return if (reader.complete) reader.end() else throw ModelError.StreamCut()
    }

    private fun events(reader: ReplyReader, check: (JsonElement?, Boolean) -> Unit, begun: () -> Unit) {
        var any = false
        StreamEvents(source, silence, { watch?.moved() }, lost).forEach { data ->
            if (canceled()) throw lost(IOException("Canceled"))
            watch?.received(data)
            if (data.trim() == DONE) {
                if (!any) throw ModelError.BadResponse("The stream has no reply", inStream = true)
                reader.done()
                return@forEach true
            }
            val root = Json.jsonObjectOrNull(data) ?: throw ModelError.BadResponse("An event of the stream is not valid JSON", inStream = true)
            check(reader.errorIn(root), true)
            any = true
            val waiting = reader.complete
            reader.event(root).also {
                begun()
                // Numbers or an end mark may follow. Some services say nothing more and keep the line open.
                if (!waiting && reader.complete) source.timeout().deadline(MAX_GOODBYE_MS, TimeUnit.MILLISECONDS)
            }
        }
    }

    private fun whole(): JsonObject {
        val text = try { text() } catch (e: IOException) { throw lost(e) }
        watch?.received(text)
        return Json.jsonObjectOrNull(text) ?: throw ModelError.BadResponse("The reply is not valid JSON")
    }

    /** The first letters decide, because the declared type is often wrong. */
    private fun form(): Form {
        val type = response.header("Content-Type").orEmpty().lowercase()
        val stream = "event-stream" in type
        for (at in 0 until MAX_BLANK) {
            if (!source.request(at + 1)) return Form.Empty
            watch?.moved()
            silence.check()
            val c = source.buffer[at].toInt() and 0xFF
            return when {
                c <= ' '.code || c in BYTE_ORDER_MARK -> continue
                c == '{'.code -> Form.Whole
                stream || EVENT_STARTS.any { source.rangeEquals(at, it) } -> Form.Events
                "json" in type -> Form.Whole
                else -> Form.Page
            }
        }
        // Blank lines keep a slow answer alive.
        return if (stream) Form.Events else Form.Whole
    }

    private fun text(): String {
        val all = Buffer()
        var blank = true
        while (source.read(all, CHUNK) >= 0) {
            watch?.moved()
            if (all.size > MAX_WHOLE) throw ModelError.BadResponse("The reply is too large")
            if (blank && (0 until all.size).any { all[it].toInt() and 0xFF > ' '.code }) blank = false
            if (!blank) continue
            all.clear()
            silence.check()
        }
        return all.readUtf8().removePrefix("\uFEFF")
    }

    private companion object {
        const val DONE = "[DONE]"
        const val MAX_ERROR = 64 * 1024L
        const val MAX_BLANK = 4096L
        const val CHUNK = 8192L
        const val MAX_WHOLE = 64L shl 20
        const val MAX_GOODBYE_MS = 2_000L
        val BYTE_ORDER_MARK = setOf(0xEF, 0xBB, 0xBF)
        val EVENT_STARTS = listOf("data:", "event:", "id:", "retry:", ":").map { it.encodeUtf8() }
    }
}
