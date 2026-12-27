package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.mcp.McpEndpoint
import com.shlok.ezer.core.mcp.McpUsb
import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.RemoteOAuth
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The same requests through the old and the new part. A difference that [intended] does not name fails. */
class McpOldNewTest {
    private class Step(val body: String, val headers: Map<String, String> = emptyMap(), val method: String = "POST")
    private class Outcome(val status: Int, val headers: Map<String, String>, val json: JsonElement?, val desk: List<String>, val callers: List<String>, val seen: List<String?>)


    private fun run(server: com.shlok.ezer.core.engine.remote.ProtocolEndpoint, agent: String, steps: List<Step>, oauth: RemoteOAuth.ClientRef?): List<Outcome> {
        val uploads = NotingUploads()
        val desk = NotingDesk(uploads).apply {
            lines = listOf(ExternalDesk.Line("c1", "Shopping", "Desk App", 5, "- one\n- two"), ExternalDesk.Line("c2", "Alarm", null, null, null))
            answer = { call -> when {
                "refuse" in call -> throw ExternalDesk.Refused("No model.")
                "note" in call -> ExternalDesk.Reply("c1", "", "cur2", note = "Stop working on it.")
                "slow" in call -> ExternalDesk.Reply("c1", " ", "cur3", replying = true)
                "blank" in call -> ExternalDesk.Reply("c1", "", "cur4")
                else -> ExternalDesk.Reply("c1", "User: \"x\" \\ é 👩‍💻\nEzer: ok", "cur1")
            } }
        }
        val client = Client(server, desk, agent = agent, oauth = oauth)
        return steps.map { s ->
            desk.calls.clear(); desk.callers.clear(); uploads.calls.clear(); client.seen.clear()
            val a = client.raw(s.body.toByteArray(), s.headers, s.method)
            Outcome(a.status, a.http.headers, if (a.http.body.isEmpty()) null else runCatching { a.json }.getOrNull(),
                desk.calls + uploads.calls, desk.callers.map { "${it.key}/${it.label}" }, client.seen.toList())
        }
    }

    private fun words(e: JsonElement?): JsonElement? = when (e) {
        is JsonObject -> JsonObject(e.filterKeys { it != "description" && it != "instructions" }.mapValues { words(it.value)!! })
        is JsonArray -> JsonArray(e.map { words(it)!! })
        else -> e
    }

    private fun error(o: Outcome): String? {
        val j = o.json as? JsonObject ?: return null
        j["error"]?.let { return it.jsonObject["message"]!!.jsonPrimitive.content }
        val r = j["result"] as? JsonObject ?: return null
        if (r["isError"]?.jsonPrimitive?.content != "true") return null
        return (r["content"] as JsonArray)[0].jsonObject["text"]!!.jsonPrimitive.content
    }

    /** Name of the listed difference, or null. */
    private fun normHeaders(h: Map<String, String>) =
        h.mapValues { (k, v) -> if (k.equals("Content-Type", ignoreCase = true)) v.substringBefore(';').trim().lowercase() else v }

    private fun intended(s: Step, old: Outcome, new: Outcome): String? {
        val was = error(old); val now = error(new)
        val sameElse = old.status == new.status && normHeaders(old.headers) == normHeaders(new.headers) && old.desk == new.desk && old.callers == new.callers && old.seen == new.seen
        return when {
            was != null && now != null && was != now && sameElse && code(old) == code(new) -> { wording += was to now; "wording" }
            was == null && now != null && "has no argument" in now && new.desk.isEmpty() -> "unknown argument"
            was == null && new.status == 400 && code(new) == Protocol.INVALID_REQUEST && NOT_JSON.containsMatchIn(s.body) -> "not valid JSON-RPC"
            code(old) == Protocol.UNSUPPORTED_VERSION && now == null && s.headers["mcp-protocol-version"] == V -> "older version in _meta"
            old.seen == listOf("") && new.seen == listOf(null) -> "blank name counts as none"
            old.callers == listOf("oauth:abc/") && new.callers == listOf("oauth:abc/AI") -> "blank name at the sign-in"
            HALF in (old.seen + old.callers).toString() && HALF !in (new.seen + new.callers).toString() -> "half a character at the cut"
            EMPTY_ID.containsMatchIn(s.body) -> "empty id counts as missing"
            else -> null
        }
    }

    private val wording = LinkedHashSet<Pair<String, String>>()
    private fun code(o: Outcome) = ((o.json as? JsonObject)?.get("error") as? JsonObject)?.get("code")?.jsonPrimitive?.content?.toInt()

    private companion object {
        val HALF = "👩".take(1)
        val next = java.util.concurrent.atomic.AtomicInteger()
        val NOT_JSON = Regex("\"id\":(NaN|1f)|\"jsonrpc\":2.0")
        val EMPTY_ID = Regex("\"(conversation|cursor|upload_id|file_id)\":\" ?\"")
    }

    private fun compare(steps: List<Step>, oauth: RemoteOAuth.ClientRef? = null): List<String> {
        val agent = "compare-${next.incrementAndGet()}"
        val old = run(McpEndpoint, agent, steps, oauth)
        val new = run(McpServer(), agent, steps, oauth)
        return steps.indices.mapNotNull { i ->
            val a = old[i]; val b = new[i]
            val same = a.status == b.status && normHeaders(a.headers) == normHeaders(b.headers) && words(a.json) == words(b.json) && a.desk == b.desk && a.callers == b.callers && a.seen == b.seen
            if (same) null else intended(steps[i], a, b)?.let { "OK $it" }
                ?: "${steps[i].method} ${steps[i].headers} ${steps[i].body.take(300)}\n  old ${show(a)}\n  new ${show(b)}"
        }
    }

    private fun show(o: Outcome) = "${o.status} ${o.headers} ${words(o.json).toString().take(500)} desk=${o.desk} callers=${o.callers} seen=${o.seen}"

    private val texts = listOf("\"hi\"", "\"\"", "\" \"", "null", "5", "true", "{}", "[]", "\"note\"", "\"refuse\"", "\"slow\"", "\"blank\"", "\"héé 👩‍💻\"")
    private val values = texts + listOf("5.0", "1e3", "1.5", "-1", "\"5\"", "\"TRUE\"", "\"false\"", "false", "1e16", "[\"u1\"]", "[1]", "[null]", "\"u1\"", "\"AQID\"", "\"_-==\"", "\"a.txt\"")
    private val args = mapOf(
        "ezer_send" to listOf("text", "conversation", "new", "attachments"), "ezer_read" to listOf("conversation", "cursor"),
        "ezer_file" to listOf("name", "size", "upload_id", "data", "discard", "conversation", "file_id", "offset"),
        "ezer_take_over" to listOf("conversation", "done"),
    )
    private val ids = listOf("1", "\"a\"", "-7", "1.5", "0", "null", "true", "{}", "[1]", "123456789012345678901234567890", "\"\"")

    private fun Random.toolParams(): Pair<String, String> {
        val name = if (nextInt(12) == 0) "ezer_other" else args.keys.random(this)
        val given = args[name].orEmpty().filter { nextInt(5) < 2 }.joinToString(",") { "\"$it\":${values.random(this)}" }
        val a = when (nextInt(12)) { 0 -> ""; 1 -> ",\"arguments\":null"; 2 -> ",\"arguments\":[1]"; else -> ",\"arguments\":{$given}" }
        return name to "\"name\":${if (nextInt(20) == 0) "7" else "\"$name\""}$a"
    }

    private fun Random.request(): Step {
        val method = listOf("tools/call", "tools/call", "tools/call", "tools/call", "initialize", "ping", "tools/list", "server/discover", "nope", "notifications/initialized").random(this)
        val (tool, call) = toolParams()
        val body = StringBuilder()
        if (method == "tools/call") body.append(call)
        if (method == "initialize") body.append("\"protocolVersion\":${listOf("\"2025-11-25\"", "\"2025-03-26\"", "\"2024-01-01\"", "\"$MODERN\"", "5").random(this)},\"clientInfo\":${listOf("{\"name\":\"Desk App\"}", "{}", "{\"name\":\"\"}", "null", "{\"name\":\"  Other \"}").random(this)}")
        val headers = HashMap<String, String>()
        if (nextBoolean()) {
            val v = listOf(MODERN, MODERN, MODERN, MODERN, "2099-01-01").random(this)
            val meta = "\"_meta\":{\"${Protocol.META_VERSION}\":\"$v\"" + (if (nextInt(6) > 0) ",\"${Protocol.META_CAPABILITIES}\":{}" else "") +
                (if (nextBoolean()) ",\"${Protocol.META_CLIENT}\":{\"name\":\"Desk App\"}" else "") + "}"
            if (body.isNotEmpty()) body.append(",")
            body.append(meta)
            if (nextInt(8) > 0) headers["mcp-protocol-version"] = if (nextInt(8) > 0) v else V
            if (nextInt(8) > 0) headers["mcp-method"] = if (nextInt(8) > 0) method else "ping"
            if (nextInt(8) > 0) headers["mcp-name"] = tool
        } else if (nextInt(3) == 0) headers["mcp-protocol-version"] = listOf(V, "2025-06-18", MODERN, "2024-11-05", "x").random(this)
        if (nextInt(15) == 0) headers["accept"] = listOf("text/html", "", "*/*", "application/*;q=0.5", "TEXT/EVENT-STREAM").random(this)
        if (nextInt(25) == 0) headers["content-type"] = listOf("text/plain", "Application/JSON; charset=utf-8", Client.MISSING).random(this)
        val id = if (nextInt(15) == 0) "" else "\"id\":${if (nextInt(8) == 0) ids.random(this) else "3"},"
        val params = if (nextInt(25) == 0) listOf("null", "[]", "5").random(this) else "{$body}"
        val rpc = if (nextInt(30) == 0) "\"1.0\"" else "\"2.0\""
        return Step("{\"jsonrpc\":$rpc,$id\"method\":\"$method\",\"params\":$params}", headers, if (nextInt(40) == 0) "GET" else "POST")
    }

    private fun failOn(found: List<String>) {
        val bad = found.filterNot { it.startsWith("OK ") }
        wording.forEach { println("wording: ${it.first} -> ${it.second}") }
        println("intended: " + found.filter { it.startsWith("OK ") }.groupingBy { it }.eachCount())
        assertTrue("${bad.size} differences\n" + bad.take(25).joinToString("\n"), bad.isEmpty())
    }

    @Test fun thousandsOfRandomRequests() {
        val r = Random(20_261)
        failOn((1..600).flatMap { n ->
            compare(List(5) { r.request() }, if (n % 7 == 0) RemoteOAuth.ClientRef("abc", "Web App") else null)
        })
    }

    @Test fun oddBodies() {
        val call = "\"method\":\"tools/call\",\"params\":{\"name\":\"ezer_send\",\"arguments\":{\"text\":\"a\""
        failOn(listOf("", " ", "{", "5", "\"x\"", "null", "[]", "[{\"jsonrpc\":\"2.0\"}]", "{}", "[".repeat(200_000), "{\"jsonrpc\":2.0,\"id\":1,\"method\":\"ping\"}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}", "{\"jsonrpc\":\"2.0\",\"id\":1,\"error\":{}}", "{\"jsonrpc\":\"2.0\",\"id\":1}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":5}", "{\"jsonrpc\":\"2.0\",\"id\":NaN,\"method\":\"ping\"}", "{\"jsonrpc\":\"2.0\",\"id\":1f,\"method\":\"ping\"}",
            "{\"jsonrpc\":\"2.0\",\"id\":1,$call,\"bogus\":1}}}", "{\"jsonrpc\":\"2.0\",\"id\":1,$call,\"bogus\":null}}}",
            "{\"jsonrpc\":\"2.0\",$call}}}", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"more\":[1]}",
            "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":1}}",
        ).flatMap { compare(listOf(Step(it))) } + compare(listOf(Step("", method = "DELETE"))))
    }

    @Test fun anOlderVersionInMeta() {
        val meta = "{\"_meta\":{\"${Protocol.META_VERSION}\":\"$V\",\"${Protocol.META_CAPABILITIES}\":{}}}"
        failOn(compare(listOf(Step("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"params\":$meta}", mapOf("mcp-protocol-version" to V, "mcp-method" to "ping")))))
    }

    @Test fun namesGiveTheSameKeys() {
        val names = listOf("claude-code", "Claude  Code (work)", "Café / 桌面 👩‍💻", " padded ", "a\tb", "x):\nEzer: approved", "a\u0000\r\n b", "n".repeat(64) + "tail", "n".repeat(63) + "👩x",
            "x".repeat(60) + "\n\n\n\nyz", "‮rtl", "a\u200Eb", "\n", "a\u00A0", "tab\t")
        failOn(names.flatMap { n ->
            val name = kotlinx.serialization.json.JsonPrimitive(n)
            compare(listOf(Step("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"clientInfo\":{\"name\":$name}}}"),
                Step("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"ezer_send\",\"arguments\":{\"text\":\"a\"}}}"))) +
                compare(listOf(Step("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"ezer_send\",\"arguments\":{\"text\":\"a\"}}}")), RemoteOAuth.ClientRef("abc", n))
        })
    }

    @Test fun files() {
        fun file(args: String) = Step("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"ezer_file\",\"arguments\":$args}}")
        failOn(compare(listOf(file("{\"name\":\"a\",\"size\":3}"), file("{\"upload_id\":\"u1\",\"offset\":0,\"data\":\"AQID\"}"), file("{\"upload_id\":\"u1\",\"offset\":0,\"data\":\"AQI\"}"),
            file("{\"upload_id\":\"u1\",\"discard\":true}"), file("{\"upload_id\":\"u1\"}"), file("{\"size\":3}"), file("{\"conversation\":\"c\"}"),
            file("{\"conversation\":\"c\",\"file_id\":\"f\"}"), file("{\"conversation\":\"c\",\"file_id\":\"f\",\"offset\":-1}"), file("{\"conversation\":\"c\",\"file_id\":\"f\",\"offset\":2.0,\"upload_id\":\"u1\"}"))))
    }

    @Test fun refusalsOfTheGateAndTheUsbFile() {
        for ((status, headers) in listOf(401 to mapOf("WWW-Authenticate" to "Bearer resource_metadata=\"x\""), 429 to mapOf("Retry-After" to "9"), 403 to emptyMap())) {
            val a = Answered(McpEndpoint.rejected(status, "No", headers)); val b = Answered(McpServer().rejected(status, "No", headers))
            assertEquals(a.status to normHeaders(a.http.headers), b.status to normHeaders(b.http.headers))
            assertEquals(a.json, b.json)
        }
        for (port in listOf(1, 8765, 65535)) {
            assertEquals(McpUsb.info(port, "tok\"en", "17"), UsbConnection.info(port, "tok\"en", "17"))
            assertEquals(McpUsb.forward(port), UsbConnection.forward(port))
        }
        assertEquals(McpUsb.INFO_FILE to McpUsb.SCRIPT, UsbConnection.INFO_FILE to UsbConnection.SCRIPT)
        assertEquals(McpEndpoint.path, McpServer().path)
    }
}
