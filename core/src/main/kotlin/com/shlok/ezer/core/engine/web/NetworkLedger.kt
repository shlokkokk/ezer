package com.shlok.ezer.core.engine.web

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Base64

/** An answer a page got from its server. */
data class CapturedResponse(
    val id: String, val url: String, val method: String, val type: String, val status: Int?, val mime: String?, val size: Long?, val fromCache: Boolean,
    val state: State, val error: String?, val startedMs: Long, val body: String?, val bodyTruncated: Boolean,
    /** Why there is no body to read. */
    val bodyNote: String?,
) {
    enum class State(val wire: String) { PENDING("pending"), DONE("done"), FAILED("failed") }
}

/**
 * What a page is still loading, and the data it got. The first says when a step is over, the second is what `web_capture` shows. Fed with
 * the events of the browser, on one thread.
 */
class NetworkLedger(
    private val quietMs: Long = 500,
    /** After this long a request is taken for one that stays open on purpose. */
    private val staleMs: Long = 10_000,
    private val maxCaptured: Int = 200, private val maxBodyBytes: Int = 256 * 1024, private val maxTotalBodyBytes: Int = 2 * 1024 * 1024,
) {
    data class BodyFetch(val requestId: String, val sessionId: String?)

    private class Flight(val startedMs: Long, val action: Int, var staysOpen: Boolean)

    private class Entry(val key: String, val requestId: String, val sessionId: String?, var url: String, var method: String, val type: String, val startedMs: Long, val action: Int) {
        var status: Int? = null
        var mime: String? = null
        var received = 0L
        var sent: Long? = null
        var cached = false
        var state = CapturedResponse.State.PENDING
        var error: String? = null
        var body: String? = null
        var bodyBytes = 0
        var cut = false
    }

    private val flights = LinkedHashMap<String, Flight>()
    private val entries = LinkedHashMap<String, Entry>()

    /** The entries with a body, oldest first. */
    private val bodies = ArrayDeque<Entry>()
    private var action = 0
    private var busyAt: Long? = null
    private var actionBusyAt: Long? = null

    fun onEvent(method: String, params: JsonObject, nowMs: Long, sessionId: String? = null) {
        val id = params.text("requestId") ?: return
        val key = if (sessionId == null) id else "$sessionId:$id"
        when (method) {
            "Network.requestWillBeSent" -> sent(key, id, sessionId, params, nowMs)
            "Network.requestServedFromCache" -> entries[key]?.cached = true
            "Network.responseReceived" -> answered(key, params)
            "Network.dataReceived" -> entries[key]?.let { it.received += params.long("dataLength") ?: 0 }
            "Network.loadingFinished" -> {
                end(key, nowMs)
                entries[key]?.let { it.state = CapturedResponse.State.DONE; it.sent = params.long("encodedDataLength") }
            }
            "Network.loadingFailed" -> {
                end(key, nowMs)
                entries[key]?.let {
                    it.state = CapturedResponse.State.FAILED
                    it.error = params.text("errorText")?.ifBlank { null } ?: params.text("blockedReason") ?: if (params.flag("canceled")) "canceled" else "failed"
                }
            }
        }
    }

    private fun sent(key: String, id: String, sessionId: String?, params: JsonObject, now: Long) {
        val request = params["request"] as? JsonObject ?: return
        val type = params.text("type") ?: "Other"
        val url = request.text("url").orEmpty(); val method = request.text("method") ?: "GET"
        // The same id again is a redirect: still one request, and still of its first kind.
        entries[key]?.let { it.url = url; it.method = method }
        val flight = flights.getOrPut(key) { Flight(now, action, type in STAY_OPEN) }
        while (flights.size > MAX_FLIGHTS) flights.remove(flights.keys.first())
        if (!flight.staysOpen) busy(flight, now)
        if (type !in CAPTURED || key in entries) return
        entries[key] = Entry(key, id, sessionId, url, method, type, now, action)
        while (entries.size > maxCaptured) entries.remove(entries.keys.first())?.let(::forgetBody)
    }

    private fun answered(key: String, params: JsonObject) {
        val response = params["response"] as? JsonObject ?: return
        val mime = response.text("mimeType")
        if (mime?.lowercase()?.startsWith("text/event-stream") == true) flights[key]?.staysOpen = true
        entries[key]?.let { e ->
            e.status = (response["status"] as? JsonPrimitive)?.intOrNull
            e.mime = mime
            if (FROM_CACHE.any { response.flag(it) }) e.cached = true
        }
    }

    private fun end(key: String, now: Long) { flights.remove(key)?.takeIf { waitsFor(it, now) }?.let { busy(it, now) } }

    private fun busy(flight: Flight, now: Long) {
        busyAt = now
        if (flight.action == action) actionBusyAt = now
    }

    private fun waitsFor(f: Flight, now: Long) = !f.staysOpen && now - f.startedMs < staleMs

    fun inFlight(nowMs: Long): Int = flights.values.count { waitsFor(it, nowMs) }

    fun isIdle(nowMs: Long): Boolean = inFlight(nowMs) == 0 && rested(busyAt, nowMs)

    /** Whether something the last step set off is still loading. */
    fun actionBusy(nowMs: Long): Boolean = flights.values.any { it.action == action && waitsFor(it, nowMs) } || !rested(actionBusyAt, nowMs)

    private fun rested(since: Long?, now: Long) = since == null || now - since >= quietMs

    /** A new step begins. */
    fun markAction() { action++; actionBusyAt = null }

    fun list(urlContains: String? = null, method: String? = null, sinceLastAction: Boolean = false): List<CapturedResponse> = entries.values.filter {
        (urlContains == null || it.url.contains(urlContains, ignoreCase = true)) && (method == null || it.method.equals(method, ignoreCase = true)) && (!sinceLastAction || it.action == action)
    }.map(::view)

    fun get(id: String): CapturedResponse? = entries[id]?.let(::view)

    /** What to ask the browser for before showing the body, or null when there is none to have or it is here already. */
    fun bodyToFetch(id: String): BodyFetch? = entries[id]?.takeIf { it.body == null && whyNoBody(it) == null }?.let { BodyFetch(it.requestId, it.sessionId) }

    fun putBody(id: String, body: String, base64Encoded: Boolean) {
        val entry = entries[id] ?: return
        forgetBody(entry)
        // Measured as the text it becomes: torn characters grow when they are replaced.
        val text = if (base64Encoded) runCatching { String(Base64.getDecoder().decode(body)) }.getOrNull() ?: return else body
        val bytes = text.toByteArray()
        val end = wholeEnd(bytes)
        entry.body = String(bytes, 0, end)
        entry.bodyBytes = end
        entry.cut = end < bytes.size
        bodies += entry
        while (totalBodyBytes() > maxTotalBodyBytes && bodies.size > 1) forgetBody(bodies.first())
    }

    /** Where to cut so that no character is torn. */
    private fun wholeEnd(bytes: ByteArray): Int {
        if (bytes.size <= maxBodyBytes) return bytes.size
        var end = maxBodyBytes
        while (end > 0 && bytes[end].toInt() and 0xC0 == 0x80) end--
        return end
    }

    fun totalBodyBytes(): Int = bodies.sumOf { it.bodyBytes }

    private fun forgetBody(entry: Entry) {
        if (bodies.remove(entry)) { entry.body = null; entry.bodyBytes = 0; entry.cut = false }
    }

    private fun size(e: Entry): Long? = e.received.takeIf { it > 0 } ?: e.sent

    private fun whyNoBody(e: Entry): String? = when {
        e.state == CapturedResponse.State.FAILED -> "failed"
        e.state != CapturedResponse.State.DONE -> "not_finished"
        !isText(e.mime) -> "not_text"
        (size(e) ?: 0) > maxBodyBytes -> "too_large"
        else -> null
    }

    private fun view(e: Entry) = CapturedResponse(
        e.key, e.url, e.method, e.type, e.status, e.mime, size(e), e.cached, e.state, e.error, e.startedMs, e.body, e.cut, if (e.body == null) whyNoBody(e) else null,
    )

    companion object {
        private const val MAX_FLIGHTS = 512
        private val CAPTURED = setOf("XHR", "Fetch")

        /** These never end, or nobody waits for them. */
        private val STAY_OPEN = setOf("EventSource", "WebSocket", "Media", "Ping", "Prefetch", "CSPViolationReport")
        private val FROM_CACHE = listOf("fromDiskCache", "fromPrefetchCache", "fromServiceWorker")

        fun isText(mime: String?): Boolean {
            val type = mime?.substringBefore(';')?.trim()?.lowercase() ?: return false
            return type.startsWith("text/") || "json" in type || "xml" in type || "javascript" in type
        }

        private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }
        private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull == true
    }
}
