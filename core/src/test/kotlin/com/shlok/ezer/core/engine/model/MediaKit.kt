package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.ImageAspect
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.KeyLedger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Base64
import java.util.Collections

/** One request as the service would see it. */
internal class Asked(val method: String, val url: HttpUrl, val headers: Headers, val type: String, val body: String) {
    val json: JsonObject get() = Json.parseToJsonElement(body).jsonObject
    val path: String get() = url.encodedPath

    /** The order of fields and headers does not matter to these services, and the marks between form fields are made by chance. */
    override fun toString() = "$method $url ${headers.sortedBy { it.first.lowercase() }} ${type.substringBefore("; boundary")} " + when {
        "boundary=" in type -> body.split("--" + type.substringAfter("boundary=")).map { it.trim().replace("\r\n", "|").replace(Regex("Content-Length: \\d+\\|"), "") }.sorted()
        body.startsWith("{") -> sorted(Json.parseToJsonElement(body))
        else -> body
    }
    private fun sorted(e: JsonElement): JsonElement = if (e is JsonObject) JsonObject(e.entries.sortedBy { it.key }.associate { it.key to sorted(it.value) }) else if (e is JsonArray) JsonArray(e.map(::sorted)) else e
}

internal class Said(val status: Int = 200, val body: ByteArray, val type: String = "application/json", val headers: Map<String, String> = emptyMap())

internal fun says(text: String, status: Int = 200) = Said(status, text.toByteArray())

/** Says that the line broke. [sent] false means that it never stood. */
internal fun broken(sent: Boolean = true): Nothing = throw if (sent) IOException("reset") else java.net.ConnectException("refused")

/** A network that exists only here. [answer] gets each request and how many there were before. */
internal class Wire(private val answer: (Asked, Int) -> Said) {
    val asked: MutableList<Asked> = Collections.synchronizedList(ArrayList())
    val http: OkHttpClient = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        val request = chain.request()
        val body = request.body?.let { Buffer().also(it::writeTo).readByteString().let { bytes -> if (bytes.size > 4_000) "${bytes.size} bytes ${bytes.sha256().hex()}" else bytes.utf8() } }.orEmpty()
        val one = Asked(request.method, request.url, request.headers, request.body?.contentType()?.toString().orEmpty(), body)
        val said = answer(one, synchronized(asked) { asked.size.also { asked += one } })
        val headers = Headers.Builder().apply { said.headers.forEach { (name, value) -> add(name, value) } }.set("Content-Type", said.type).build()
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(said.status).message("").headers(headers).body(said.body.toResponseBody(said.type.toMediaType())).build()
    }).build()

    fun count(part: String) = asked.count { part in it.url.toString() }
}

/** The start of a PNG, which is all that is looked at. */
internal fun png(width: Int = 4, height: Int = 3): ByteArray =
    byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82) + ByteBuffer.allocate(8).putInt(width).putInt(height).array() + byteArrayOf(8, 2, 0, 0, 0)

internal val png64: String = Base64.getEncoder().encodeToString(png())
internal val drawAll = ImageCapabilities(true, 4, 4, ImageAspect.entries.toSet())

/** Writes down what is said about keys. */
internal class Marks : KeyLedger {
    val all: MutableList<String> = Collections.synchronizedList(ArrayList())
    override fun rejected(key: String, retryAfterMs: Long?, status: Int) { all += "-$key $status" }
    override fun accepted(key: String) { all += "+$key" }
}

/** All keys of a service, one after the other. */
internal fun twoKeys(): () -> String? = ArrayDeque(listOf("first", "second")).let { left -> { left.removeFirstOrNull() } }

internal fun <T> failure(run: () -> T): Throwable = runCatching(run).exceptionOrNull() ?: throw AssertionError("It should fail")
