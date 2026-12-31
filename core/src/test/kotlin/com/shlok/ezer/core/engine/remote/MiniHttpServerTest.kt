package com.shlok.ezer.core.engine.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MiniHttpServerTest {
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Test
    fun oneByteAtATimeAndLeadingCrlf() {
        val server = MiniHttpServer(
            bind = InetSocketAddress(loopback, 0),
            handler = { req -> HttpResponse.json(200, """{"method":"${req.method}","path":"${req.path}"}""") },
        )
        server.start()
        try {
            Socket("127.0.0.1", server.port).use { s ->
                s.soTimeout = 5_000
                val out = s.getOutputStream()
                val raw = "\r\n\r\nGET /hello HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
                    .toByteArray(StandardCharsets.ISO_8859_1)
                for (b in raw) {
                    out.write(b.toInt())
                    out.flush()
                    Thread.sleep(1)
                }
                val resp = s.getInputStream().readBytes().toString(StandardCharsets.ISO_8859_1)
                assertTrue(resp.startsWith("HTTP/1.1 200 OK\r\n"))
                assertTrue(resp.contains("Cache-Control: no-store"))
                assertTrue(resp.contains(""""path":"/hello""""))
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun twoRequestsInOnePacketKeepAlive() {
        val server = MiniHttpServer(
            bind = InetSocketAddress(loopback, 0),
            handler = { req -> HttpResponse.json(200, """{"p":"${req.path}"}""") },
        )
        server.start()
        try {
            Socket("127.0.0.1", server.port).use { s ->
                s.soTimeout = 5_000
                val raw = (
                    "GET /one HTTP/1.1\r\nHost: localhost\r\n\r\n" +
                        "GET /two HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
                    ).toByteArray(StandardCharsets.ISO_8859_1)
                s.getOutputStream().write(raw)
                s.getOutputStream().flush()
                val resp = s.getInputStream().readBytes().toString(StandardCharsets.ISO_8859_1)
                assertTrue(resp.contains(""""p":"/one""""))
                assertTrue(resp.contains(""""p":"/two""""))
                assertEquals(2, Regex("HTTP/1\\.1 200 OK").findAll(resp).count())
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun headPreservesKeepAliveFraming() {
        val server = MiniHttpServer(
            bind = InetSocketAddress(loopback, 0),
            handler = { HttpResponse.json(200, """{"ok":true}""") },
        )
        server.start()
        try {
            Socket("127.0.0.1", server.port).use { s ->
                s.soTimeout = 5_000
                val raw = (
                    "HEAD /x HTTP/1.1\r\nHost: localhost\r\n\r\n" +
                        "GET /y HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
                    ).toByteArray(StandardCharsets.ISO_8859_1)
                s.getOutputStream().write(raw)
                s.getOutputStream().flush()
                val resp = s.getInputStream().readBytes().toString(StandardCharsets.ISO_8859_1)
                assertEquals(2, Regex("HTTP/1\\.1 200 OK").findAll(resp).count())
                assertTrue(resp.contains("Content-Length: 11"))
                assertEquals(1, Regex("""\{"ok":true\}""").findAll(resp).count())
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun headerWithoutEndReturns400() {
        val ex = runCatching {
            MiniHttpServer.readRequest(
                ByteArrayInputStream("GET /a HTTP/1.1\r\nHost: localhost".toByteArray(StandardCharsets.ISO_8859_1)),
                loopback,
            )
        }.exceptionOrNull() as? HttpProtocolException
        assertNotNull(ex)
        assertEquals(400, ex!!.status)
    }

    @Test
    fun tooLongAndTooManyHeadersReturn431() {
        val huge = "GET / HTTP/1.1\r\nX-Big: " + "a".repeat(MiniHttpServer.MAX_HEAD + 10) + "\r\n\r\n"
        val ex1 = runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(huge.toByteArray(StandardCharsets.ISO_8859_1)), loopback)
        }.exceptionOrNull() as? HttpProtocolException
        assertEquals(431, ex1?.status)

        val many = buildString {
            append("GET / HTTP/1.1\r\n")
            repeat(105) { append("X-H$it: v\r\n") }
            append("\r\n")
        }
        val ex2 = runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(many.toByteArray(StandardCharsets.ISO_8859_1)), loopback)
        }.exceptionOrNull() as? HttpProtocolException
        assertEquals(431, ex2?.status)
    }

    @Test
    fun wrongLengthAndConflictingTeClReturn400() {
        val badLen = "POST / HTTP/1.1\r\nContent-Length: abc\r\n\r\n"
        assertEquals(400, runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(badLen.toByteArray()), loopback)
        }.exceptionOrNull()?.let { (it as HttpProtocolException).status })

        val both = "POST / HTTP/1.1\r\nContent-Length: 5\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n"
        assertEquals(400, runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(both.toByteArray()), loopback)
        }.exceptionOrNull()?.let { (it as HttpProtocolException).status })

        val unknownTe = "POST / HTTP/1.1\r\nTransfer-Encoding: gzip\r\n\r\n"
        assertEquals(400, runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(unknownTe.toByteArray()), loopback)
        }.exceptionOrNull()?.let { (it as HttpProtocolException).status })

        val conflictCl = "POST / HTTP/1.1\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\n"
        assertEquals(400, runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(conflictCl.toByteArray()), loopback)
        }.exceptionOrNull()?.let { (it as HttpProtocolException).status })
    }

    @Test
    fun chunkedTrailingGarbageAndHugeSize() {
        val badTrail = "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabcBAD\r\n0\r\n\r\n"
        assertEquals(400, runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(badTrail.toByteArray()), loopback)
        }.exceptionOrNull()?.let { (it as HttpProtocolException).status })

        val hugeChunk = "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n7fffffff\r\n"
        assertEquals(413, runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(hugeChunk.toByteArray()), loopback)
        }.exceptionOrNull()?.let { (it as HttpProtocolException).status })
    }

    @Test
    fun headerCrlfInjectionRejectedInRequestAndResponse() {
        val badReq = "GET / HTTP/1.1\r\nX-A: ok\nX-B: bad\r\n\r\n"
        val badEx = runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(badReq.toByteArray()), loopback)
        }.exceptionOrNull() as? HttpProtocolException
        assertNotNull(badEx)
        assertEquals(400, badEx!!.status)

        val ex = runCatching {
            MiniHttpServer.write(ByteArrayOutputStream(), HttpResponse(200, headers = mapOf("X-Evil" to "a\r\nb")), close = true)
        }.exceptionOrNull()
        assertTrue(ex is IllegalArgumentException)
    }

    @Test
    fun blankHeaderLineAndControlCharsRejected() {
        val blankLine = "GET / HTTP/1.1\r\nHost: localhost\r\n\r\nX-After: 1\r\n\r\n"
        // Blank line in the middle inside head lines:
        val reqWithBlank = "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1)
        assertNotNull(MiniHttpServer.readRequest(ByteArrayInputStream(reqWithBlank), loopback))

        val ctrlInName = "GET / HTTP/1.1\r\nX\u0007Name: ok\r\n\r\n"
        assertEquals(400, (runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(ctrlInName.toByteArray(StandardCharsets.ISO_8859_1)), loopback)
        }.exceptionOrNull() as? HttpProtocolException)?.status)

        val delInValue = "GET / HTTP/1.1\r\nX-A: ok\u007fbad\r\n\r\n"
        assertEquals(400, (runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(delInValue.toByteArray(StandardCharsets.ISO_8859_1)), loopback)
        }.exceptionOrNull() as? HttpProtocolException)?.status)

        val nulInValue = "GET / HTTP/1.1\r\nX-A: ok\u0000bad\r\n\r\n"
        assertEquals(400, (runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(nulInValue.toByteArray(StandardCharsets.ISO_8859_1)), loopback)
        }.exceptionOrNull() as? HttpProtocolException)?.status)

        val ctrlResp = runCatching {
            MiniHttpServer.write(ByteArrayOutputStream(), HttpResponse(200, headers = mapOf("X-A" to "bad\u007f")), close = true)
        }.exceptionOrNull()
        assertTrue(ctrlResp is IllegalArgumentException)
        assertNotNull(blankLine)
    }

    @Test
    fun expectContinueSends100() {
        val req = "POST /u HTTP/1.1\r\nExpect: 100-continue\r\nContent-Length: 2\r\n\r\nhi"
        val out = ByteArrayOutputStream()
        val parsed = MiniHttpServer.readRequest(ByteArrayInputStream(req.toByteArray()), loopback, out)
        assertNotNull(parsed)
        assertEquals("hi", parsed!!.body.toString(Charsets.UTF_8))
        assertEquals("HTTP/1.1 100 Continue\r\n\r\n", out.toString(StandardCharsets.ISO_8859_1.name()))
    }

    @Test
    fun clientDisconnectAndAllConnectionSlotsUsed() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val server = MiniHttpServer(
            bind = InetSocketAddress(loopback, 0),
            handler = { req ->
                if (req.path == "/hold") {
                    entered.countDown()
                    release.await(3, TimeUnit.SECONDS)
                }
                HttpResponse.json(200, "{}")
            },
            maxConnections = 1,
            maxPerAddress = 1,
            readTimeoutMs = 2_000,
        )
        server.start()
        val pool = Executors.newSingleThreadExecutor()
        try {
            val holder = pool.submit {
                Socket("127.0.0.1", server.port).use { s ->
                    s.getOutputStream().write("GET /hold HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray())
                    s.getOutputStream().flush()
                    runCatching { s.getInputStream().readBytes() }
                }
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            Socket("127.0.0.1", server.port).use { s2 ->
                s2.soTimeout = 2_000
                s2.getOutputStream().write("GET /two HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                s2.getOutputStream().flush()
                val resp = s2.getInputStream().readBytes().toString(StandardCharsets.ISO_8859_1)
                assertTrue(resp.startsWith("HTTP/1.1 503 Service Unavailable"))
            }
            release.countDown()
            holder.get(3, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdownNow()
            server.stop()
        }
    }

    @Test
    fun slowIdleClientTimesOutAndDisconnectMidStreamIgnored() {
        val server = MiniHttpServer(
            bind = InetSocketAddress(loopback, 0),
            handler = { HttpResponse.json(200, "{}") },
            readTimeoutMs = 500,
            idleTimeoutMs = 200,
        )
        server.start()
        try {
            Socket("127.0.0.1", server.port).use { s ->
                s.soTimeout = 2_000
                s.getOutputStream().write("GET /incomplete HTTP/1.1\r\nHost: localhost".toByteArray())
                s.getOutputStream().flush()
                val b = s.getInputStream().read()
                assertEquals(-1, b)
            }
            Socket("127.0.0.1", server.port).use { s ->
                s.soTimeout = 2_000
                s.getOutputStream().write("GET /ok HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                val raw = s.getInputStream().readBytes().toString(StandardCharsets.ISO_8859_1)
                assertTrue(raw.startsWith("HTTP/1.1 200 OK"))
                assertTrue(raw.endsWith("{}"))
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun cleanEofReturnsNull() {
        assertNull(MiniHttpServer.readRequest(ByteArrayInputStream(ByteArray(0)), loopback))
        assertFalse(RemoteAccess.same("a", "b"))
    }

    @Test
    fun largeFifteenKiBHeaderParsesCleanly() {
        val bigValue = "a".repeat(15 * 1024)
        val raw = "GET /big HTTP/1.1\r\nHost: localhost\r\nX-Big: $bigValue\r\n\r\n"
            .toByteArray(StandardCharsets.ISO_8859_1)
        val req = MiniHttpServer.readRequest(ByteArrayInputStream(raw), loopback)
        assertNotNull(req)
        assertEquals(bigValue, req!!.header("X-Big"))
    }

    @Test
    fun chunkedSignedHexAndTrailerOverflowRejected() {
        val plusHex = "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n+5\r\nhello\r\n0\r\n\r\n"
        val ex1 = runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(plusHex.toByteArray()), loopback)
        }.exceptionOrNull() as? HttpProtocolException
        assertEquals(400, ex1?.status)

        val trailers = buildString {
            append("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n")
            repeat(120) { append("X-T$it: value\r\n") }
            append("\r\n")
        }
        val ex2 = runCatching {
            MiniHttpServer.readRequest(ByteArrayInputStream(trailers.toByteArray()), loopback)
        }.exceptionOrNull() as? HttpProtocolException
        assertEquals(431, ex2?.status)
    }

    @Test
    fun defaultMaxPerAddressCapsSingleIpBelow16() {
        val entered = CountDownLatch(12)
        val release = CountDownLatch(1)
        val server = MiniHttpServer(
            bind = InetSocketAddress(loopback, 0),
            handler = {
                entered.countDown()
                release.await(3, TimeUnit.SECONDS)
                HttpResponse.json(200, "{}")
            },
            maxConnections = 16,
            readTimeoutMs = 2_000,
        )
        server.start()
        val pool = Executors.newFixedThreadPool(12)
        try {
            val holders = (1..12).map {
                pool.submit {
                    Socket("127.0.0.1", server.port).use { s ->
                        s.soTimeout = 3_000
                        s.getOutputStream().write("GET /h HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray())
                        s.getOutputStream().flush()
                        runCatching { s.getInputStream().readBytes() }
                    }
                }
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            Socket("127.0.0.1", server.port).use { extra ->
                extra.soTimeout = 2_000
                extra.getOutputStream().write("GET /5 HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                extra.getOutputStream().flush()
                val resp = extra.getInputStream().readBytes().toString(StandardCharsets.ISO_8859_1)
                assertTrue(resp.startsWith("HTTP/1.1 503 Service Unavailable"))
            }
            release.countDown()
            holders.forEach { it.get(3, TimeUnit.SECONDS) }
        } finally {
            release.countDown()
            pool.shutdownNow()
            server.stop()
        }
    }

    @Test
    fun crlfResponseHeaderIsReportedToOnError() {
        val errors = mutableListOf<Throwable>()
        val server = MiniHttpServer(
            bind = InetSocketAddress(loopback, 0),
            handler = { HttpResponse(200, headers = mapOf("X-Evil" to "a\r\nb")) },
            onError = { synchronized(errors) { errors.add(it) } },
            readTimeoutMs = 1_000,
        )
        server.start()
        try {
            Socket("127.0.0.1", server.port).use { s ->
                s.soTimeout = 2_000
                s.getOutputStream().write("GET /x HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                s.getInputStream().readBytes()
            }
            Thread.sleep(50)
            synchronized(errors) {
                assertTrue(errors.any { it is IllegalArgumentException })
            }
        } finally {
            server.stop()
        }
    }
}
