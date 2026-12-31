package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnection
import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbConnectionException.Reason
import com.shlok.ezer.core.device.adb.AdbIdentity
import com.shlok.ezer.core.device.adb.AdbTls
import com.shlok.ezer.core.engine.device.TestTls.secure
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.math.BigInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random

/** The adb client against small pretended adb programs on this machine. */
class AdbConnectionTest {
    private fun open(server: FakeServer, timeoutMs: Int = 2_000, offerKey: Boolean = false, authWaitMs: Int = 2_000, limitMs: Long = 2_000) =
        AdbClientConnection.open("127.0.0.1", server.port, TestTls.client, timeoutMs, offerKey, authWaitMs, limitMs)

    private fun reason(action: () -> Unit): Reason = try {
        action()
        throw AssertionError("no error")
    } catch (e: AdbConnectionException) {
        e.reason
    }

    private fun <T> withAdb(version: Int = 0x01000001, maxPayload: Int = 1 shl 20, limitMs: Long = 2_000, adb: (java.net.Socket) -> Unit, test: (AdbClientConnection) -> T): T =
        FakeServer { it.greet(version, maxPayload); adb(it) }.use { server ->
            open(server, limitMs = limitMs).use(test).also { assertEquals(emptyList<Throwable>(), server.errors.filter { it is IllegalStateException }) }
        }

    // Greeting

    @Test
    fun `a program that is not adb is a wrong port, whatever it says`() {
        val talks = mapOf<String, (java.net.Socket) -> Unit>(
            "http" to { s -> s.getOutputStream().write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n".toByteArray()); Thread.sleep(500) },
            "closes" to { },
            "half a header" to { s -> s.getOutputStream().write(ByteArray(7)) },
            "silent" to { Thread.sleep(3_000) },
            "huge length" to { s -> s.getOutputStream().write(Packet("CNXN", 1, 1).bytes(length = Int.MAX_VALUE)); Thread.sleep(500) },
            "negative length" to { s -> s.getOutputStream().write(Packet("CNXN", 1, 1).bytes(length = -1)); Thread.sleep(500) },
            "wrong magic" to { s -> s.getOutputStream().write(Packet("CNXN", 1, 1).bytes(magic = 5)); Thread.sleep(500) },
            "noise" to { s -> s.getOutputStream().write(Random(5).nextBytes(5_000)); Thread.sleep(500) },
            "another packet" to { s -> s.say(Packet("OKAY", 1, 1)); Thread.sleep(500) },
            "one byte at a time" to { s -> repeat(40) { s.getOutputStream().write(0x43); Thread.sleep(100) } },
        )
        for ((name, talk) in talks) FakeServer(talk).use { server ->
            val since = System.nanoTime()
            assertEquals(name, Reason.PROTOCOL, reason { open(server, timeoutMs = 700) })
            assertTrue("$name ends in time", System.nanoTime() - since < 2_500_000_000L)
        }
    }

    @Test
    fun `only this phone is called, and nobody there is a failed connection`() {
        assertEquals(Reason.NOT_LOCAL, reason { AdbClientConnection.open("8.8.8.8", 5555, TestTls.client) })
        assertEquals(Reason.NOT_LOCAL, reason { AdbClientConnection.open("example.com", 5555, TestTls.client) })
        assertEquals(Reason.NOT_LOCAL, reason { AdbClientConnection.open("127.0.0.1", 0, TestTls.client) })
        // The port is taken but nobody listens. A freed one could go to another test in the meantime.
        java.net.Socket().use { silent ->
            silent.bind(java.net.InetSocketAddress("127.0.0.1", 0))
            assertEquals(Reason.CONNECT_FAILED, reason { AdbClientConnection.open("127.0.0.1", silent.localPort, TestTls.client) })
        }
    }

    @Test
    fun `the secure greeting works and shows our key to adb`() = FakeServer { s ->
        s.hear("CNXN")
        s.say(Packet("STLS", 0x01000000, 0))
        s.hear("STLS")
        s.secure().use { t ->
            check(t.session.peerCertificates[0].publicKey == TestTls.mine.publicKey) { "another key" }
            t.say(Packet("CNXN", 0x01000001, 4_096, "device::secure\u0000".toByteArray()))
            t.hear("OPEN").let { t.say(Packet("OKAY", 9, it.arg0), Packet("WRTE", 9, it.arg0, "hi".toByteArray())) }
            t.hear("OKAY").let { t.say(Packet("CLSE", 9, it.arg1 * 0 + 1)) }
            Thread.sleep(200)
        }
    }.use { server ->
        open(server).use { adb ->
            assertEquals("device::secure", adb.banner)
            assertEquals("hi", adb.exec("echo hi").readText())
        }
        assertEquals(emptyList<Throwable>(), server.errors)
    }

    @Test
    fun `a refused key only shows after the secure connection stands`() {
        for (end in listOf<(java.net.Socket) -> Unit>({ it.close() }, { it.getOutputStream().write(5); it.close() })) FakeServer { s ->
            s.hear("CNXN")
            s.say(Packet("STLS", 0x01000000, 0))
            s.hear("STLS")
            end(s.secure())
        }.use { server -> assertEquals(Reason.UNAUTHORIZED, reason { open(server) }) }
    }

    @Test
    fun `silence after the secure connection is no refusal, and no TLS at all is a TLS failure`() {
        FakeServer { s -> s.hear("CNXN"); s.say(Packet("STLS", 0x01000000, 0)); s.hear("STLS"); s.secure(); Thread.sleep(2_000) }
            .use { assertEquals(Reason.PROTOCOL, reason { open(it, timeoutMs = 600) }) }
        FakeServer { s -> s.hear("CNXN"); s.say(Packet("STLS", 0x01000000, 0)); s.hear("STLS"); s.getOutputStream().write("no TLS here".toByteArray()); Thread.sleep(500) }
            .use { assertEquals(Reason.TLS_FAILED, reason { open(it) }) }
    }

    @Test
    fun `a token is signed the way adb checks it`() {
        val token = Random(1).nextBytes(20)
        FakeServer { s ->
            s.hear("CNXN")
            s.say(Packet("AUTH", 1, 0, token))
            val answer = s.hear("AUTH")
            check(answer.arg0 == 2) { "no signature" }
            // Undo the signature with the public key alone: 00 01 FF.. 00, the name of SHA-1, the token.
            val key = TestTls.mine.publicKey
            val plain = BigInteger(1, answer.payload).modPow(key.publicExponent, key.modulus).toByteArray()
            check(plain.takeLast(20) == token.toList() && plain[0].toInt() == 1 && plain.size == 255) { "wrong signature" }
            check(plain.dropLast(20).takeLast(15).joinToString("") { "%02x".format(it) } == "3021300906052b0e03021a05000414") { "wrong digest name" }
            s.say(Packet("CNXN", 0x01000001, 4_096, "device::signed\u0000".toByteArray()))
            Thread.sleep(200)
        }.use { server ->
            open(server).use { assertEquals("device::signed", it.banner) }
            assertEquals(emptyList<Throwable>(), server.errors)
        }
    }

    @Test
    fun `an unknown key is offered only when asked, then a person has time to decide`() {
        fun adb(decide: (java.net.Socket) -> Unit) = FakeServer { s ->
            s.hear("CNXN"); s.say(Packet("AUTH", 1, 0, ByteArray(20))); s.hear("AUTH"); s.say(Packet("AUTH", 1, 0, ByteArray(20)))
            val key = s.hear("AUTH")
            check(key.arg0 == 3 && key.text == TestTls.mine.adbPublicKey + "\u0000") { "wrong key" }
            decide(s)
        }
        val yes: (java.net.Socket) -> Unit = { Thread.sleep(900); it.say(Packet("CNXN", 0x01000001, 4_096, "device::\u0000".toByteArray())); Thread.sleep(200) }
        adb(yes).use { assertEquals(Reason.UNAUTHORIZED, reason { open(it) }) }
        adb(yes).use { server -> open(server, timeoutMs = 500, offerKey = true).use { assertEquals("device::", it.banner) } }
        adb { Thread.sleep(3_000) }.use { assertEquals(Reason.UNAUTHORIZED, reason { open(it, offerKey = true, authWaitMs = 400) }) }
        adb { it.close() }.use { assertEquals(Reason.UNAUTHORIZED, reason { open(it, offerKey = true) }) }
    }

    // Streams

    @Test
    fun `a quiet stream stays open far longer than the limit for commands`() = withAdb(limitMs = 300, adb = { s ->
        val open = s.hear("OPEN")
        s.say(Packet("OKAY", 7, open.arg0))
        Thread.sleep(1_500)
        s.say(Packet("WRTE", 7, open.arg0, "late".toByteArray()))
        s.hear("OKAY")
        Thread.sleep(700)
        s.say(Packet("WRTE", 7, open.arg0, "r".toByteArray()), Packet("CLSE", 7, open.arg0))
        Thread.sleep(300)
    }) { adb ->
        val stream = adb.open("shell:wait")
        assertEquals("late", stream.read()!!.toString(Charsets.UTF_8))
        assertEquals("r", stream.inputStream.readBytes().toString(Charsets.UTF_8))
        assertNull(stream.read())
    }

    @Test
    fun `a command that never ends gives an error, and the connection lives on`() = withAdb(limitMs = 300, adb = { s ->
        val slow = s.hear("OPEN")
        s.say(Packet("OKAY", 7, slow.arg0), Packet("WRTE", 7, slow.arg0, "part".toByteArray()))
        s.hear("OKAY")
        check(s.hear("CLSE").arg1 == 7) { "the phone must learn that we left" }
        val quick = s.hear("OPEN")
        check(quick.text == "exec:quick\u0000") { quick.text }
        s.say(Packet("OKAY", 8, quick.arg0), Packet("WRTE", 8, quick.arg0, "ok".toByteArray()), Packet("CLSE", 8, quick.arg0))
        Thread.sleep(300)
    }) { adb ->
        adb.exec("slow").use { slow ->
            try { slow.readText(); fail() } catch (e: IOException) { assertTrue(e !is AdbConnectionException) }
        }
        assertEquals("ok", adb.exec("quick").readText())
        assertTrue(!adb.isClosed)
    }

    @Test
    fun `half an answer never looks like a whole one`() {
        for (whole in listOf(true, false)) withAdb(adb = { s ->
            val open = s.hear("OPEN")
            s.say(Packet("OKAY", 7, open.arg0), Packet("WRTE", 7, open.arg0, "abc".toByteArray()))
            s.hear("OKAY")
            if (whole) { s.say(Packet("CLSE", 7, open.arg0)); Thread.sleep(200) }
        }) { adb ->
            val stream = adb.exec("cat")
            val text = try { stream.readText() } catch (e: IOException) { "cut" }
            assertEquals(if (whole) "abc" else "cut", text)
        }
    }

    @Test
    fun `the same goes for a reader of the input stream`() = withAdb(adb = { s ->
        val open = s.hear("OPEN")
        s.say(Packet("OKAY", 7, open.arg0), Packet("WRTE", 7, open.arg0, "abc".toByteArray()))
        s.hear("OKAY")
    }) { adb ->
        val input = adb.exec("cat").inputStream
        assertEquals("abc", ByteArray(3).also { input.read(it) }.toString(Charsets.UTF_8))
        try { input.read(); fail() } catch (_: IOException) { }
    }

    @Test
    fun `data for a stream nobody knows is answered with a goodbye`() {
        val answers = LinkedBlockingQueue<Packet>()
        withAdb(adb = { s ->
            s.say(Packet("WRTE", 55, 99, "x".toByteArray()))
            answers += s.hear()
            val open = s.hear("OPEN")
            s.say(Packet("OKAY", 7, open.arg0), Packet("WRTE", 8, open.arg0, "not mine".toByteArray()))
            answers += s.hear()
            s.say(Packet("WRTE", 7, open.arg0, "mine".toByteArray()), Packet("CLSE", 7, open.arg0), Packet("CLSE", 7, open.arg0))
            Thread.sleep(300)
        }) { adb ->
            Thread.sleep(200)
            assertEquals("mine", adb.exec("x").readText())
        }
        val first = answers.poll(1, TimeUnit.SECONDS)!!
        assertEquals(listOf("CLSE", 99, 55), listOf(first.name, first.arg0, first.arg1))
        val second = answers.poll(1, TimeUnit.SECONDS)!!
        assertEquals(listOf("CLSE", 8), listOf(second.name, second.arg1))
    }

    @Test
    fun `many streams at once keep their own data`() = withAdb(adb = { s ->
        while (true) {
            val open = Packet.read(s.getInputStream()) ?: break
            if (open.name != "OPEN") continue
            thread(isDaemon = true) {
                val id = open.arg0 + 100
                s.say(Packet("OKAY", id, open.arg0))
                val pieces = open.text.dropLast(1).chunked(3)
                for (p in pieces) { s.say(Packet("WRTE", id, open.arg0, p.toByteArray())); Thread.sleep(1) }
                s.say(Packet("CLSE", id, open.arg0))
            }
        }
    }) { adb ->
        val results = java.util.concurrent.ConcurrentHashMap<Int, String>()
        (1..40).map { i -> thread { results[i] = adb.exec("number $i ${"x".repeat(i)}").readText() } }.forEach { it.join() }
        for (i in 1..40) assertEquals("exec:number $i ${"x".repeat(i)}", results[i])
    }

    @Test
    fun `writes are cut to what the peer takes and wait for its answer`() {
        for ((max, piece) in listOf(0 to 4_096, -5 to 4_096, 1_000 to 1_000, (1 shl 30) to (1 shl 20))) {
            val sizes = LinkedBlockingQueue<Int>()
            withAdb(maxPayload = max, adb = { s ->
                val open = s.hear("OPEN")
                s.say(Packet("OKAY", 7, open.arg0))
                while (true) {
                    val data = Packet.read(s.getInputStream()) ?: break
                    if (data.name != "WRTE") continue
                    sizes += data.payload.size
                    s.say(Packet("OKAY", 7, open.arg0))
                }
            }) { it.open("sync:").write(ByteArray(piece + 10)) }
            assertEquals(listOf(piece, 10), sizes.toList())
        }
    }

    @Test
    fun `a peer that never takes the data or never opens gives an error`() {
        withAdb(limitMs = 300, adb = { s -> s.hear("OPEN").let { s.say(Packet("OKAY", 7, it.arg0)) }; Thread.sleep(1_500) }) { adb ->
            try { adb.open("sync:").write(ByteArray(10)); fail() } catch (_: IOException) { }
        }
        withAdb(adb = { s -> s.hear("OPEN").let { s.say(Packet("CLSE", 0, it.arg0)) }; Thread.sleep(300) }) { adb ->
            try { adb.open("no:"); fail() } catch (_: IOException) { }
            assertTrue(!adb.isClosed)
        }
    }

    @Test
    fun `an end of the connection wakes everybody who waits`() {
        val gone = CountDownLatch(1)
        withAdb(adb = { s -> s.hear("OPEN").let { s.say(Packet("OKAY", 7, it.arg0)) }; gone.await() }) { adb ->
            val stream = adb.open("shell:")
            var error: Throwable? = null
            val reader = thread { error = runCatching { stream.read() }.exceptionOrNull() }
            Thread.sleep(100)
            gone.countDown()
            reader.join(2_000)
            assertTrue("$error", error is IOException)
            assertTrue(adb.isClosed)
            try { adb.exec("more"); fail() } catch (_: IOException) { }
        }
    }

    @Test
    fun `checksums count only for old peers`() {
        for ((version, fine) in listOf(0x01000000 to false, 0x01000001 to true)) withAdb(version = version, adb = { s ->
            val open = s.hear("OPEN")
            s.say(Packet("OKAY", 7, open.arg0))
            s.getOutputStream().write(Packet("WRTE", 7, open.arg0, "abc".toByteArray()).bytes(sum = 1))
            s.say(Packet("CLSE", 7, open.arg0))
            Thread.sleep(300)
        }) { adb -> assertEquals(fine, runCatching { adb.exec("x").readText() }.getOrNull() == "abc") }
    }

    @Test
    fun `old and new client say the same to the same adb`() {
        val old = AdbTls(AdbIdentity(TestTls.mine.keyPair, TestTls.mine.name), TestTls.exporter, TestTls.provider)
        fun record(use: (Int) -> String): List<Any> {
            val heard = LinkedBlockingQueue<Triple<String, List<Int>, String>>()
            fun java.net.Socket.note() = hear().also { heard += Triple(it.name, listOf(it.arg0, it.arg1), it.payload.joinToString("") { b -> "%02x".format(b) }) }
            FakeServer { s ->
                s.note()
                s.say(Packet("AUTH", 1, 0, ByteArray(20) { it.toByte() }))
                s.note()
                s.say(Packet("AUTH", 1, 0, ByteArray(20)))
                s.note()
                s.say(Packet("CNXN", 0x01000001, 4_096, "device::x\u0000".toByteArray()))
                val open = s.note()
                s.say(Packet("OKAY", 3, open.arg0), Packet("WRTE", 3, open.arg0, "one".toByteArray()))
                s.note()
                s.say(Packet("WRTE", 3, open.arg0, "two".toByteArray()))
                s.note()
                s.say(Packet("CLSE", 3, open.arg0))
                Thread.sleep(200)
            }.use { heard.add(Triple("text", emptyList(), use(it.port))) }
            return heard.toList()
        }
        val before = record { AdbConnection.open("127.0.0.1", it, old, offerKey = true).use { c -> c.exec("ls").readText() } }
        val now = record { AdbClientConnection.open("127.0.0.1", it, TestTls.client, offerKey = true).use { c -> c.exec("ls").readText() } }
        assertEquals(before, now)
        assertArrayEquals(old.identity.certificate.encoded, TestTls.client.identity.certificate.encoded)
    }
}
