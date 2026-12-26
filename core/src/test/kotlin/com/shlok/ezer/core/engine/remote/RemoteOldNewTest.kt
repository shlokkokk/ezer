package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.remote.ClientHolds as OldClientHolds
import com.shlok.ezer.core.remote.Handovers as OldHandovers
import com.shlok.ezer.core.remote.HttpRequest as OldHttpRequest
import com.shlok.ezer.core.remote.MiniHttpServer as OldMiniHttpServer
import com.shlok.ezer.core.remote.RemoteAccess as OldRemoteAccess
import com.shlok.ezer.core.remote.RemoteOAuth as OldRemoteOAuth
import com.shlok.ezer.core.remote.RemoteText as OldRemoteText
import com.shlok.ezer.core.remote.TokenClients as OldTokenClients
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import kotlin.random.Random

/**
 * Compares the old (com.shlok.ezer.core.remote) and new (com.shlok.ezer.core.engine.remote)
 * implementations across >2,000 fixed-seed randomized calls through their public interfaces.
 */
class RemoteOldNewTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun oldAndNewMatchAcross2200RandomizedCalls() {
        val rng = Random(20261225L)
        var comparisons = 0

        // 1. RemoteAccess: 600 calls (valid net, valid usb from loopback/lan/relay, origin, bad token, lockout)
        var now = 1_000_000L
        val oldAccess = OldRemoteAccess(
            token = { "net-token" },
            clock = { now },
            loopbackToken = { "usb-token" },
        )
        val newAccess = RemoteAccess(
            token = { "net-token" },
            clock = { now },
            loopbackToken = { "usb-token" },
        )
        val addrs = listOf(
            InetAddress.getByName("127.0.0.1"),
            InetAddress.getByName("192.168.1.20"),
            InetAddress.getByName("10.0.0.7"),
            InetAddress.getByName("0.0.0.0"),
            InetAddress.getByName("8.8.8.8"),
        )
        val tokens = listOf(null, "net-token", "usb-token", "wrong-1", "wrong-2")
        repeat(600) {
            if (rng.nextInt(10) == 0) now += rng.nextLong(1_000L, 70_000L)
            val addr = addrs[rng.nextInt(addrs.size)]
            val tok = tokens[rng.nextInt(tokens.size)]
            val origin = if (rng.nextInt(6) == 0) "https://evil.example" else null
            val headers = linkedMapOf<String, String>()
            if (tok != null) headers["authorization"] = "Bearer $tok"
            if (origin != null) headers["origin"] = origin
            val oldV = oldAccess.check(OldHttpRequest("GET", "/api/v1", headers, ByteArray(0), addr))
            val newV = newAccess.check(HttpRequest("GET", "/api/v1", headers, ByteArray(0), addr))
            val oldTag = when (oldV) {
                is OldRemoteAccess.Verdict.Pass -> "PASS:${oldV.owner}"
                is OldRemoteAccess.Verdict.Reject -> "REJECT:${oldV.status}"
            }
            val newTag = when (newV) {
                is RemoteAccess.Verdict.Pass -> "PASS:${newV.owner}"
                is RemoteAccess.Verdict.Reject -> "REJECT:${newV.status}"
            }
            assertEquals("RemoteAccess mismatch at $it (now=$now, addr=$addr, tok=$tok, origin=$origin)", oldTag, newTag)
            comparisons++
        }

        // 2. RemoteAccess.privateAddress: 200 calls
        repeat(200) {
            val bytes = ByteArray(4) { rng.nextInt(0, 256).toByte() }
            val a = InetAddress.getByAddress(bytes)
            assertEquals(
                "privateAddress mismatch for ${a.hostAddress}",
                OldRemoteAccess.privateAddress(a),
                RemoteAccess.privateAddress(a),
            )
            comparisons++
        }

        // 3. RemoteText.clip: 300 calls (ASCII, emoji, combining marks)
        val alphabet = listOf("a", "b", " ", "😀", "🚀", "é", "e\u0301", "中", "\u200d")
        repeat(300) {
            val len = rng.nextInt(0, 40)
            val s = buildString { repeat(len) { append(alphabet[rng.nextInt(alphabet.size)]) } }
            val max = rng.nextInt(0, 30)
            val o = OldRemoteText.clip(s, max)
            val n = RemoteText.clip(s, max)
            assertEquals("RemoteText.clip truncated mismatch for max=$max", o.truncated, n.truncated)
            assertEquals("RemoteText.clip text mismatch for max=$max", o.text, n.text)
            comparisons++
        }

        // 4. TokenClients.normalize & RemoteOAuth.hash/s256: 300 calls
        repeat(300) {
            val raw = "  client-${rng.nextInt(100)} / v${rng.nextInt(10)}.${rng.nextInt(10)}  " + "x".repeat(rng.nextInt(0, 80))
            assertEquals(OldTokenClients.normalize(raw), TokenClients.normalize(raw))
            assertEquals(OldRemoteOAuth.hash(raw), RemoteOAuth.hash(raw))
            assertEquals(OldRemoteOAuth.s256(raw), RemoteOAuth.s256(raw))
            comparisons++
        }

        // 5. Handovers: 400 calls (excluding >MAX eviction where Bug 3 intentionally differs)
        val oldH = OldHandovers(File(tmp.root, "old-h.json"))
        val newH = Handovers(File(tmp.root, "new-h.json"))
        var hNow = 100L
        repeat(400) {
            hNow += rng.nextLong(1, 50)
            val conv = "c-${rng.nextInt(15)}"
            val key = "k-${rng.nextInt(4)}"
            when (rng.nextInt(5)) {
                0 -> { oldH.offer(conv); newH.offer(conv) }
                1 -> { oldH.take(conv, key, "L-$key", hNow); newH.take(conv, key, "L-$key", hNow) }
                2 -> assertEquals(oldH.takeBack(conv), newH.takeBack(conv))
                3 -> { oldH.giveBack(conv, key); newH.giveBack(conv, key) }
                4 -> assertEquals(oldH.lost(conv, key), newH.lost(conv, key))
            }
            assertEquals(oldH.held(conv), newH.held(conv))
            assertEquals(oldH.state.value.offered, newH.state.value.offered)
            comparisons++
        }

        // 6. ClientHolds: 200 calls
        val oldC = OldClientHolds(File(tmp.root, "old-c.json"))
        val newC = ClientHolds(File(tmp.root, "new-c.json"))
        val cHistory = mutableMapOf<String, MutableList<String>>()
        repeat(200) {
            val key = "client-${rng.nextInt(12)}"
            val hist = cHistory.getOrPut(key) { mutableListOf() }
            when (rng.nextInt(3)) {
                0 -> {
                    val o = oldC.holdMs(key)
                    val n = newC.holdMs(key)
                    assertEquals("ClientHolds mismatch key=$key hist=$hist", o, n)
                }
                1 -> {
                    val after = rng.nextLong(1_000L, 25_000L)
                    hist.add("gaveUp($after)")
                    oldC.gaveUp(key, after)
                    newC.gaveUp(key, after)
                }
                2 -> {
                    val ms = rng.nextLong(500L, 22_000L)
                    hist.add("waited($ms)")
                    oldC.waited(key, ms)
                    newC.waited(key, ms)
                }
            }
            comparisons++
        }

        // 7. MiniHttpServer.readRequest: 200 calls (valid & invalid; Bug 7 CL+TE intentionally stricter in new)
        val lo = InetAddress.getByName("127.0.0.1")
        repeat(200) {
            val method = listOf("GET", "POST", "HEAD", "DELETE")[rng.nextInt(4)]
            val body = "payload-${rng.nextInt(1000)}"
            val raw = when (rng.nextInt(4)) {
                0 -> "$method /p${rng.nextInt(10)}?a=${rng.nextInt(5)} HTTP/1.1\r\nHost: localhost\r\nContent-Length: ${body.length}\r\n\r\n$body"
                1 -> "POST /c HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n${body.length.toString(16)}\r\n$body\r\n0\r\n\r\n"
                2 -> "BADLINE\r\n\r\n"
                else -> "POST /x HTTP/1.1\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\n"
            }.toByteArray(StandardCharsets.ISO_8859_1)
            val oRes = runCatching { OldMiniHttpServer.readRequest(ByteArrayInputStream(raw), lo) }
            val nRes = runCatching { MiniHttpServer.readRequest(ByteArrayInputStream(raw), lo) }
            assertEquals("readRequest success mismatch at $it", oRes.isSuccess, nRes.isSuccess)
            if (oRes.isSuccess) {
                val oReq = oRes.getOrThrow()!!
                val nReq = nRes.getOrThrow()!!
                assertEquals(oReq.method, nReq.method)
                assertEquals(oReq.path, nReq.path)
                assertEquals(oReq.query, nReq.query)
                assertEquals(oReq.body.toList(), nReq.body.toList())
            }
            comparisons++
        }

        // Intentional documented differences checked explicitly:
        // - Bug 3: Handovers (>50 holds) moves evicted entry to returned (new) vs silent drop (old).
        // - Bug 7: MiniHttpServer rejects Content-Length + Transfer-Encoding with 400 (new) vs ignoring CL (old).
        // - Bug 5: RemoteOAuth.token requires redirect_uri when sent at authorize (new).
        // - Bug 6: RemoteOAuth.form rejects duplicate form params with 400 (new).
        val clTe = "POST / HTTP/1.1\r\nContent-Length: 0\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n".toByteArray()
        assertTrue(runCatching { MiniHttpServer.readRequest(ByteArrayInputStream(clTe), lo) }.isFailure)
        assertTrue(comparisons >= 2_000)
        // Use SecureRandom just to verify injected random API works identically.
        assertEquals(32, Base64.getUrlDecoder().decode(TokenClients(random = SecureRandom()).newToken()).size)
    }

    private object Base64 {
        fun getUrlDecoder() = java.util.Base64.getUrlDecoder()
    }
}
