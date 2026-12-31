package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.calls.PhoneCallTask
import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.core.device.CredentialProbe
import com.shlok.ezer.core.device.DeviceAccess
import com.shlok.ezer.core.device.DeviceAccessPort
import com.shlok.ezer.core.device.DeviceAccessStore
import com.shlok.ezer.core.device.DeviceCredential
import com.shlok.ezer.core.device.DeviceState
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.remote.CallTools as OldCallTools
import com.shlok.ezer.core.remote.DeviceTools as OldDeviceTools
import com.shlok.ezer.core.remote.HttpRequest as OldHttpRequest
import com.shlok.ezer.core.remote.HttpResponse as OldHttpResponse
import com.shlok.ezer.core.remote.MiniHttpServer as OldMiniHttpServer
import com.shlok.ezer.core.remote.RelayClient as OldRelayClient
import com.shlok.ezer.core.remote.RelayPairing as OldRelayPairing
import com.shlok.ezer.core.remote.RemoteOAuth as OldRemoteOAuth
import com.shlok.ezer.core.remote.RemoteTransport as OldRemoteTransport
import com.shlok.ezer.core.remote.TokenClients as OldTokenClients

/** The ways in from outside, old next to new: web login, keys, tools, plain HTTP and the relay. */
class RemoteDoorsOldNewTest {
    private fun <T> Random.of(list: List<T>) = list[nextInt(list.size)]

    @Test fun callToolsReadAndActTheSame() = runBlocking {
        val oldLog = ArrayList<String>()
        val newLog = ArrayList<String>()
        val old = OldCallTools(Calls(oldLog))
        val new = CallTools(Calls(newLog))
        assertEquals(old.tools.map { "${it.name} ${it.description} ${it.schema} ${it.readOnly}" }, new.tools.map { "${it.name} ${it.description} ${it.schema} ${it.readOnly}" })
        val r = Random(3)
        val values = listOf("\"123456\"", "\" +1 555 \"", "\"12\"", "\"\"", "\" \"", "\"${"9".repeat(40)}\"", "\"${"c".repeat(300)}\"", "5", "null", "[]", "{\"goal\":\"book\"}", "{\"goal\":\"\"}", "{\"goal\":\"x\",\"no\":1}")
        repeat(5_000) {
            val name = r.of(old.tools.map { it.name } + "other")
            val args = Json.parseToJsonElement(listOf("number", "sim_id", "task", "call_id", "more").filter { r.nextInt(3) == 0 }
                .joinToString(",", "{", "}") { "\"$it\":${r.of(values)}" }).jsonObject
            val a = runCatching { old.call(name, args).toString() }.getOrElse { it.message }
            val b = runCatching { new.call(name, args).toString() }.getOrElse { it.message }
            assertEquals("$name $args", a, b)
        }
        assertEquals(oldLog, newLog)
        assertTrue(oldLog.size > 50)
    }

    private class Calls(val log: MutableList<String>) : PhoneCallPort {
        private fun did(what: String): JsonObject = buildJsonObject { put("did", what) }.also { log += what }
        override suspend fun state() = did("state")
        override suspend fun dial(number: String, simId: String?, task: PhoneCallTask?, ownerConversationId: String?) = did("dial '$number' $simId ${task?.goal} $ownerConversationId")
        override suspend fun answer(callId: String) = did("answer $callId")
        override suspend fun hangup(callId: String) = did("hangup $callId")
        override suspend fun takeover() = did("takeover")
    }

    @Test fun deviceToolsReadTheSame() {
        var on = true
        val port = object : DeviceAccessPort {
            override suspend fun state() = DeviceState(interactive = on, keyguardShowing = !on, deviceLocked = !on, secure = true, helperAvailable = on, userUnlocked = true)
            override suspend fun wake() = false
            override suspend fun dismiss() = false
            override suspend fun probeCredential(kind: CredentialKind): CredentialProbe? = null
            override suspend fun enter(credential: DeviceCredential) = false
        }
        val store = object : DeviceAccessStore {
            override val enabled get() = on
            override val credentialConfigured = false
            override val attemptBlocked = false
            override fun credential(): DeviceCredential? = null
            override fun beginAttempt(credential: DeviceCredential) = false
            override fun completeAttempt(credential: DeviceCredential) = Unit
        }
        val access = DeviceAccess(port, store, pollMs = 1, waitMs = 5)
        val old = OldDeviceTools(access)
        val new = DeviceTools(com.shlok.ezer.core.engine.device.PhoneAccessEngine(port, store, pollMs = 1, waitMs = 5))
        assertEquals(old.tools.map { "${it.name} ${it.description} ${it.schema} ${it.readOnly}" }, new.tools.map { "${it.name} ${it.description} ${it.schema} ${it.readOnly}" })
        for (now in listOf(true, false)) for (name in new.tools.map { it.name }) {
            on = now
            val nothing = buildJsonObject {}
            assertEquals(name, runBlocking { old.call(name, nothing) }, runBlocking { new.call(name, nothing) })
        }
        val args = buildJsonObject { put("pin", "1") }
        assertEquals(runCatching { runBlocking { old.call("ezer_wake_device", args) } }.exceptionOrNull()?.message, runCatching { runBlocking { new.call("ezer_wake_device", args) } }.exceptionOrNull()?.message)
    }

    /** The same login steps on both, each with the ids and keys that its own side gave out. */
    @Test fun webLoginAnswersTheSame() {
        val seen = HashMap<String, Int>()
        for (seed in 1..400) {
            val r = Random(seed)
            var now = 1_000_000L
            var base: String? = "https://phone.example"
            val old = OldRemoteOAuth({ base }, "/mcp", clock = { now })
            val new = RemoteOAuth({ base }, "/mcp", clock = { now })
            val a = Side({ m, p, h, b, q -> old.handle(OldHttpRequest(m, p, h, b, HERE, q))?.let { Answer(it.status, it.headers, String(it.body)) } }, { old.code.value })
            val b = Side({ m, p, h, b, q -> new.handle(HttpRequest(m, p, h, b, HERE, q))?.let { Answer(it.status, it.headers, String(it.body)) } }, { new.code.value })
            repeat(30) {
                val step = r.nextInt()
                val x = a.step(Random(step))
                val y = b.step(Random(step))
                assertEquals("seed $seed ${a.last}", x, y)
                seen.merge(x.substringBefore(" "), 1, Int::plus)
                assertEquals(a.key?.let(old::accepts), b.key?.let(new::accepts))
                assertEquals(old.clients.value.map { "${it.name} ${it.host} ${it.approvedAt} ${it.lastUsedAt}" }, new.clients.value.map { "${it.name} ${it.host} ${it.approvedAt} ${it.lastUsedAt}" })
                assertEquals(old.challenge(), new.challenge())
                when (r.nextInt(25)) {
                    0 -> { old.revokeAll(); new.revokeAll() }
                    1 -> base = if (base == null) "https://phone.example" else null
                    2 -> now += 61_000
                    3 -> now += 3_700_000
                    else -> now += 500
                }
            }
        }
        assertTrue("$seen", listOf("200", "201", "302", "400", "404", "405").all { (seen[it] ?: 0) > 20 })
    }

    private class Answer(val status: Int, val headers: Map<String, String>, val body: String)

    private class Side(val ask: (String, String, Map<String, String>, ByteArray, String) -> Answer?, val digits: () -> String) {
        var id = "none"
        var grant = "none"
        var refresh = "none"
        var key: String? = null
        var last = ""
        private val verifier = "v".repeat(50)

        private fun form(vararg fields: Pair<String, String?>) = fields.filter { it.second != null }.joinToString("&") { "${it.first}=${URLEncoder.encode(it.second, "UTF-8")}" }

        fun step(r: Random): String {
            fun <T> maybe(good: T, bad: List<T>) = if (r.nextInt(7) == 0) bad[r.nextInt(bad.size)] else good
            val url = "https://ai.example/cb"
            val kind = r.nextInt(8)
            val plain = mapOf("content-type" to "application/x-www-form-urlencoded")
            val asked = {
                form("client_id" to maybe(id, listOf("other", null)), "redirect_uri" to maybe(url, listOf("https://evil.example/", null)),
                    "response_type" to maybe("code", listOf("token", null)), "code_challenge" to maybe(OldRemoteOAuth.s256(verifier), listOf("short", null)),
                    "code_challenge_method" to maybe("S256", listOf("plain", null)), "state" to maybe("a b&c", listOf(null, "", "s".repeat(900))))
            }
            val answer = when (kind) {
                0 -> ask("POST", "/oauth/register", mapOf("content-type" to "application/json"), maybe("""{"client_name":" Test <AI> ","redirect_uris":["$url"]}""",
                    listOf("{", "[]", """{"redirect_uris":[]}""", """{"redirect_uris":["http://far.example/"]}""", """{"redirect_uris":["$url#x"]}""", """{"client_name":"","redirect_uris":["$url"]}""")).toByteArray(), "")
                1 -> ask("GET", maybe("/.well-known/oauth-authorization-server", listOf("/.well-known/oauth-protected-resource", "/.well-known/oauth-protected-resource/mcp", "/oauth/none", "/other")), emptyMap(), ByteArray(0), "")
                2 -> ask(maybe("GET", listOf("PUT", "DELETE")), "/oauth/authorize", emptyMap(), ByteArray(0), asked())
                3, 4, 5 -> ask("POST", "/oauth/authorize", plain, (asked() + "&" + form("action" to maybe("allow", listOf("deny", null, "x")), "code" to maybe(digits(), listOf("000 000", "", null)))).toByteArray(), "")
                6 -> ask(maybe("POST", listOf("GET")), "/oauth/token", plain, form("grant_type" to maybe("authorization_code", listOf("password", null)), "code" to maybe(grant, listOf("bad", null)),
                    "client_id" to maybe(id, listOf("other", null)), "redirect_uri" to maybe(url, listOf("https://evil.example/")), "code_verifier" to maybe(verifier, listOf("w".repeat(50), null))).toByteArray(), "")
                else -> ask("POST", "/oauth/token", plain, form("grant_type" to "refresh_token", "refresh_token" to maybe(refresh, listOf("bad", null)), "client_id" to maybe(id, listOf("other", null))).toByteArray(), "")
            } ?: return "null"
            val json = runCatching { Json.parseToJsonElement(answer.body).jsonObject }.getOrNull()
            var said = json?.toString() ?: visible(answer.body)
            var to = answer.headers["Location"].orEmpty()
            fun keep(value: String?, take: (String) -> Unit) = value?.let { said = said.replace(it, "#"); to = to.replace(it, "#"); take(it) }
            keep(json?.get("client_id")?.jsonPrimitive?.content) { id = it }
            keep(json?.get("access_token")?.jsonPrimitive?.content) { key = it }
            keep(json?.get("refresh_token")?.jsonPrimitive?.content) { refresh = it }
            keep(Regex("[?&]code=([^&]+)").find(to)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }) { grant = it }
            last = "step $kind"
            return "${answer.status} $said $to ${(answer.headers - "Location" - "Content-Security-Policy").filterKeys { !it.equals("Referrer-Policy", true) }}"
        }

        /** The page may look different. Who asks and what went wrong may not. */
        private fun visible(html: String): String = listOf("Test &lt;AI&gt;", "ai.example", "name=\"code\"", "name=\"client_id\"", "name=\"state\"", "Too many wrong codes", "That code is wrong", "Can’t authorize", "Payments and steps", "value=\"deny\"")
            .joinToString { if (it in html) "1" else "0" }
    }

    @Test fun keysAreCountedTheSame() {
        val r = Random(9)
        var now = 5_000L
        val old = OldTokenClients(clock = { now })
        val new = TokenClients(clock = { now })
        val tokens = (1..4).map { "token$it" }
        repeat(6_000) { round ->
            now += r.nextLong(0, 90_000)
            val token = r.of(tokens)
            val name = r.of(listOf("", " ", "tool/1.0", "Tool", "x".repeat(90), "a", "b"))
            val i = r.nextInt(RemoteTransport.entries.size)
            when (r.nextInt(12)) {
                0 -> { old.issue(token, name); new.issue(token, name) }
                1 -> { old.clearShared(); new.clearShared() }
                2 -> {
                    val at = r.nextInt(8)
                    old.clients.value.getOrNull(at)?.let { old.remove(it.id) }
                    new.clients.value.getOrNull(at)?.let { new.remove(it.id) }
                }
                else -> {
                    val usb = r.nextInt(4) == 0
                    old.seen(name, OldRemoteTransport.entries[i], old.grantFor(token), usb)
                    new.seen(name, RemoteTransport.entries[i], new.grantFor(token), usb)
                }
            }
            fun plain(s: String) = s.replace(Regex("id=[^,)]+"), "id")
            assertEquals("$round", old.clients.value.map { plain(it.toString()) }, new.clients.value.map { plain(it.toString()) })
        }
    }

    @Test fun plainRequestsAreAnsweredTheSame() {
        val old = OldMiniHttpServer(InetSocketAddress(HERE, 0), { OldHttpResponse(200, "${it.method} ${it.path} ${it.query} ${String(it.body)} ${it.header("x-a")}".toByteArray()) }, readTimeoutMs = 400)
        val new = MiniHttpServer(InetSocketAddress(HERE, 0), { HttpResponse(200, "${it.method} ${it.path} ${it.query} ${String(it.body)} ${it.header("x-a")}".toByteArray()) }, readTimeoutMs = 400)
        old.start()
        new.start()
        try {
            val get = "GET /a?b=c%20d HTTP/1.1\r\nHost: x\r\n"
            val post = "POST /p HTTP/1.1\r\nHost: x\r\n"
            val end = "Connection: close\r\n\r\n"
            for (raw in listOf(
                "$get$end", "${get}X-A:  spaced \r\n$end", "$get\r\n$get$end", "HEAD /h HTTP/1.1\r\n$end", "GET / HTTP/1.0\r\n\r\n", "GET /\r\n\r\n", "nonsense\r\n\r\n", "\r\n\r\n",
                "GET / HTTP/2.0\r\n\r\n", "${get}NoColon\r\n$end", "${post}Content-Length: 5\r\n${end}hello", "${post}Content-Length: 2\r\n\r\nhi$get$end",
                "${post}Content-Length: -1\r\n$end", "${post}Content-Length: x\r\n$end", "${post}Content-Length: 99999999999\r\n$end", "${post}Content-Length: 9\r\n${end}short", "$post$end",
                "${post}Transfer-Encoding: chunked\r\n${end}3\r\nabc\r\n2;x=y\r\nde\r\n0\r\n\r\n", "${post}Transfer-Encoding: chunked\r\n${end}zz\r\n", "${post}Transfer-Encoding: chunked\r\n${end}7fffffff\r\n", "${post}Transfer-Encoding: chunked\r\n${end}0\r\nT: 1\r\n\r\n",
                "${post}Expect: 100-continue\r\nContent-Length: 2\r\n${end}ok", "${get}X-A: ${"y".repeat(70_000)}\r\n$end", "GET /${"z".repeat(9_000)} HTTP/1.1\r\n$end",
                "GET /a%2Fb HTTP/1.1\r\n$end", "get / HTTP/1.1\r\n$end", "",
            )) assertEquals(raw.take(120), exchange(old.port, raw), exchange(new.port, raw))
        } finally {
            old.stop()
            new.stop()
        }
    }

    private fun exchange(port: Int, raw: String): String = Socket(HERE, port).use { s ->
        s.soTimeout = 3_000
        val text = StringBuilder()
        try {
            s.getOutputStream().write(raw.toByteArray())
            val buf = ByteArray(8_192)
            while (true) {
                val n = s.getInputStream().read(buf)
                if (n < 0) break
                text.append(String(buf, 0, n))
            }
        } catch (_: SocketTimeoutException) {
            text.append("[still open]")
        } catch (_: java.io.IOException) {
            // A refusal may cut the line before all of a too long request was read.
        }
        text.toString()
    }

    @Test fun relayFramesAreTreatedTheSame() {
        val good = """"type":"request","id":"0123456789abcdef","method":"GET","path":"/api/v1","client":"10.0.0.2""""
        val frames = listOf(
            "{$good}", "{$good,\"query\":\"a=1\"}", "{$good,\"query\":\"a#b\"}", "{$good,\"body\":\"aGk=\"}", "{$good,\"status\":200}", "{$good,\"headers\":{\"accept\":\"x\"}}", "{$good,\"headers\":{\"Accept\":\"x\"}}",
            "{$good,\"headers\":{\"a\":\"x\\ny\"}}", "{$good,\"query\":\"${"q".repeat(9_000)}\"}", "{${good.replace("GET", "PUT")}}", "{${good.replace("/api/v1", "/admin")}}", "{${good.replace("0123456789abcdef", "x")}}", "{${good.replace("10.0.0.2", "a b")}}",
            "{${good.replace("request", "strange")}}", "{\"type\":\"cancel\",\"id\":\"0123456789abcdef\"}", "nonsense", "[]", "", "BINARY", "CLOSE4001", "CLOSE1008", "CLOSE1000", "CLOSE4003",
        )
        for (frame in frames) {
            val before = relay(frame, old = true)
            val now = relay(frame, old = false)
            // Whether an answer to the gateway's own goodbye still gets out is a matter of luck on both sides.
            if (frame.startsWith("CLOSE")) assertEquals(frame, shown(before), shown(now))
            // The old one often cut the line before its goodbye got out. The new one always says it.
            else assertEquals(frame.take(200), if (before.startsWith("null Unauthorized")) before.replaceFirst("null", "closed 1008") else before, now)
        }
        // The old one could show a gateway that speaks another version as a refused pairing, and broke at a body that is no base64.
        assertEquals("closed 1002 Incompatible -> Off", relay("PROTO", old = false))
        assertEquals("closed 1008 Unauthorized -> Off", relay("{$good,\"body\":\"??\"}", old = false))
    }

    private fun shown(line: String) = line.substringBefore(" ->").substringAfterLast(" ")

    /** What came back, how the connection ended and what the phone then shows. */
    private fun relay(frame: String, old: Boolean): String {
        val got = LinkedBlockingQueue<String>()
        val ended = CountDownLatch(1)
        val server = MockWebServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                when {
                    frame == "BINARY" -> webSocket.send("x".encodeUtf8())
                    frame.startsWith("CLOSE") -> webSocket.close(frame.removePrefix("CLOSE").toInt(), "bye")
                    frame != "PROTO" -> webSocket.send(frame)
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) { got += Json.parseToJsonElement(text).toString() }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                got += "closed $code"
                webSocket.close(code, null)
                ended.countDown()
            }
        }).setHeader("Sec-WebSocket-Protocol", if (frame == "PROTO") "other" else RelayClient.PROTOCOL))
        server.start(HERE, 0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val url = "http://127.0.0.1:${server.port}"
        try {
            val state: () -> String
            val stop: () -> Unit
            if (old) {
                val c = OldRelayClient(scope, { OldHttpResponse.json(200, "{\"q\":\"${it.query}\"}") }, allowLoopbackHttp = true, reconnectDelay = { awaitCancellation() })
                c.start(OldRelayPairing(url, "a".repeat(43)))
                state = { c.state.value.toString() }
                stop = c::stop
            } else {
                val c = RelayClient(scope, { HttpResponse.json(200, "{\"q\":\"${it.query}\"}") }, allowLoopbackHttp = true, reconnectDelay = { awaitCancellation() })
                c.start(RelayPairing(url, "a".repeat(43)))
                state = { c.state.value.toString() }
                stop = c::stop
            }
            val first = got.poll(700, TimeUnit.MILLISECONDS)
            Thread.sleep(150)
            val shown = state()
            stop()
            return "$first $shown -> ${state()}"
        } finally {
            scope.cancel()
            server.shutdown()
        }
    }

    private companion object {
        val HERE: InetAddress = InetAddress.getByName("127.0.0.1")
    }
}
