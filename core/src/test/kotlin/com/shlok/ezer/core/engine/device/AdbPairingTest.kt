package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbIdentity
import com.shlok.ezer.core.device.adb.AdbPairing
import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.adb.AdbPairingException.Reason
import com.shlok.ezer.core.device.adb.AdbPeerInfo
import com.shlok.ezer.core.device.adb.AdbTls
import com.shlok.ezer.core.engine.device.TestTls.secure
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.math.BigInteger
import java.net.Socket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Android's wireless pairing: known numbers, and whole pairings with a pretended phone. */
class AdbPairingTest {
    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    // Known numbers

    @Test
    fun `the curve gives the public keys of RFC 8032`() {
        val pairs = listOf(
            "9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60" to "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a",
            "4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb" to "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c",
        )
        for ((secret, public) in pairs) {
            val scalar = MessageDigest.getInstance("SHA-512").digest(hex(secret)).copyOf(32)
            scalar[0] = (scalar[0].toInt() and 0xf8).toByte()
            scalar[31] = (scalar[31].toInt() and 0x7f or 0x40).toByte()
            assertEquals(public, hex((Edwards25519.BASE * Edwards25519.littleEndian(scalar)).encode()))
        }
    }

    @Test
    fun `points survive writing and reading, and other bytes are no points`() {
        val r = Random(3)
        var points = 0
        repeat(60) {
            val bytes = r.nextBytes(32)
            val point = Edwards25519.decode(bytes)
            if (point != null) {
                points++
                assertArrayEquals(bytes, point.encode())
                assertEquals(hex((point + point + point).encode()), hex((point * BigInteger.valueOf(3)).encode()))
                assertEquals("0100" + "00".repeat(30), hex((point + -point).encode()))
            }
        }
        assertTrue("about half of all bytes are points, got $points", points in 15..45)
        assertNull(Edwards25519.decode(ByteArray(31)))
        assertNull(Edwards25519.decode(ByteArray(32) { -1 }))
        assertEquals("0100" + "00".repeat(30), hex((Edwards25519.BASE * Edwards25519.L).encode()))
    }

    @Test
    fun `the two fixed points come from their published seeds`() {
        for ((point, letter) in listOf(Spake2.M to "M", Spake2.N to "N")) {
            var bytes = MessageDigest.getInstance("SHA-256").digest("edwards25519 point generation seed ($letter)".toByteArray())
            while (Edwards25519.decode(bytes) == null) bytes = MessageDigest.getInstance("SHA-256").digest(bytes)
            assertEquals(hex(bytes), hex(point.encode()))
        }
    }

    @Test
    fun `the password number divides by eight and stays the same modulo the order`() {
        val r = Random(4)
        repeat(100) {
            val hash = r.nextBytes(64)
            val n = Spake2.passwordScalar(hash)
            assertEquals(0, n.toInt() and 7)
            assertEquals(Edwards25519.littleEndian(hash).mod(Edwards25519.L), n.mod(Edwards25519.L))
        }
    }

    @Test
    fun `keys are derived as in RFC 5869`() {
        val okm = hkdfSha256(ByteArray(22) { 0x0b }, ByteArray(13) { it.toByte() }, ByteArray(10) { (0xf0 + it).toByte() }, 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", hex(okm))
        assertEquals("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8", hex(hkdfSha256(ByteArray(22) { 0x0b }, ByteArray(0), ByteArray(0), 42)))
    }

    @Test
    fun `both sides get one key with one password and different keys with two`() {
        val a = Spake2(client = true, "123456".toByteArray(), Random(1).nextBytes(64))
        val b = Spake2(client = false, "123456".toByteArray(), Random(2).nextBytes(64))
        val c = Spake2(client = false, "123457".toByteArray(), Random(2).nextBytes(64))
        assertEquals(hex(a.key(b.message)!!), hex(b.key(a.message)!!))
        assertNotEquals(hex(a.key(c.message)!!), hex(c.key(a.message)!!))
    }

    // Whole pairings

    private val info = "phone-guid\u0000garbage".toByteArray()

    /** The phone's side. [stage] ends the talk early: hang up or be silent before the key exchange or the peer info. */
    private fun phone(code: String, got: LinkedBlockingQueue<String> = LinkedBlockingQueue(), stage: (String, Socket) -> Boolean = { _, _ -> true }) = FakeServer { plain ->
        plain.secure().use { s ->
            val input = DataInputStream(s.inputStream)
            fun read(type: Int): ByteArray {
                check(input.readByte().toInt() == 1 && input.readByte().toInt() == type) { "wrong header" }
                return ByteArray(input.readInt()).also(input::readFully)
            }
            fun write(type: Int, body: ByteArray) {
                s.outputStream.write(ByteBuffer.allocate(6 + body.size).put(1).put(type.toByte()).putInt(body.size).put(body).array())
                s.outputStream.flush()
            }
            val password = code.toByteArray() + TestTls.server.exportKeyingMaterial(s, "adb-label\u0000", 64)
            val spake = Spake2(client = false, password, Random.nextBytes(64))
            val theirs = read(0)
            if (!stage("key", s)) return@FakeServer
            write(0, spake.message)
            val cipher = PairingCipher(checkNotNull(spake.key(theirs)))
            val sealed = read(1)
            if (!stage("info", s)) return@FakeServer
            // A real phone cannot open the packet after a wrong code, and hangs up.
            val opened = try { cipher.open(sealed) } catch (_: Exception) { return@FakeServer }
            check(opened.size == 8_192) { "size ${opened.size}" }
            got += "${opened[0]}:" + opened.drop(1).takeWhile { it.toInt() != 0 }.toByteArray().toString(Charsets.UTF_8)
            write(1, cipher.seal((byteArrayOf(1) + info).copyOf(8_192)))
            Thread.sleep(100)
        }
    }

    private fun reason(pair: () -> AdbPeerInfo): Reason = try {
        pair()
        throw AssertionError("no error")
    } catch (e: AdbPairingException) {
        e.reason
    }

    private val new = AdbPairingClient(TestTls.client)
    private val old = AdbPairing(AdbTls(AdbIdentity(TestTls.mine.keyPair, TestTls.mine.name), TestTls.exporter, TestTls.provider))
    private val both = listOf<Pair<String, (Int, String) -> AdbPeerInfo>>(
        "old" to { port, code -> old.pair("127.0.0.1", port, code, 1_500) },
        "new" to { port, code -> new.pair("127.0.0.1", port, code, 1_500) },
    )

    @Test
    fun `the right code gives the phone our key and us its name, with the old client and with the new`() {
        for ((name, pair) in both) {
            val got = LinkedBlockingQueue<String>()
            phone("012345", got).use { server ->
                val peer = pair(server.port, "012345")
                assertEquals(name, 1 to "phone-guid", peer.type to peer.data)
                assertEquals(name, "0:${TestTls.mine.adbPublicKey}", got.poll(1, TimeUnit.SECONDS))
                assertEquals(name, emptyList<Throwable>(), server.errors)
            }
        }
    }

    @Test
    fun `a wrong code is told as a wrong code, with the old client and with the new`() {
        for ((name, pair) in both) phone("012345").use { assertEquals(name, Reason.WRONG_CODE, reason { pair(it.port, "543210") }) }
    }

    @Test
    fun `a wrong code is known here too when the phone does not hang up`() = FakeServer { plain ->
        plain.secure().use { s ->
            PairingPackets.read(s.inputStream, 0)
            PairingPackets.write(s, 0, Spake2(false, "x".toByteArray(), Random.nextBytes(64)).message)
            PairingPackets.read(s.inputStream, 1)
            PairingPackets.write(s, 1, ByteArray(8_208))
            Thread.sleep(200)
        }
    }.use { assertEquals(Reason.WRONG_CODE, reason { new.pair("127.0.0.1", it.port, "123456", 1_500) }) }

    @Test
    fun `a window that closes or falls silent is not a wrong code`() {
        fun ends(at: String, how: (Socket) -> Unit) = phone("012345", stage = { name, s -> (name != at).also { if (!it) how(s) } })
            .use { reason { new.pair("127.0.0.1", it.port, "012345", 700) } }
        assertEquals(Reason.CONNECT_FAILED, ends("key") { it.close() })
        assertEquals(Reason.CONNECT_FAILED, ends("key") { Thread.sleep(1_500) })
        assertEquals(Reason.CONNECT_FAILED, ends("info") { Thread.sleep(1_500) })
        assertEquals(Reason.WRONG_CODE, ends("info") { it.close() })
        val closed = phone("1").apply { close() }.port
        assertEquals(Reason.CONNECT_FAILED, reason { new.pair("127.0.0.1", closed, "012345", 700) })
    }

    @Test
    fun `nonsense is a protocol failure, no TLS is a TLS failure, another host is refused`() {
        val packets = listOf(
            byteArrayOf(2, 0, 0, 0, 0, 1, 0), byteArrayOf(1, 1, 0, 0, 0, 1, 0), byteArrayOf(1, 0, 0, 0, 0, 0), byteArrayOf(1, 0, 0, 0, 0x40, 1),
            byteArrayOf(1, 0, -1, -1, -1, -1), byteArrayOf(1, 0, 0, 0, 0, 3, 1, 2, 3), byteArrayOf(1, 0, 0, 0, 0, 32) + ByteArray(32) { -1 },
        )
        for (bytes in packets) FakeServer { p -> p.secure().use { s -> PairingPackets.read(s.inputStream, 0); s.outputStream.write(bytes); Thread.sleep(300) } }
            .use { assertEquals(hex(bytes), Reason.PROTOCOL, reason { new.pair("127.0.0.1", it.port, "123456", 1_000) }) }
        FakeServer { it.getOutputStream().write("HTTP/1.1 400\r\n\r\n".toByteArray()); Thread.sleep(300) }
            .use { assertEquals(Reason.TLS_FAILED, reason { new.pair("127.0.0.1", it.port, "123456", 1_000) }) }
        for (host in listOf("example.com", "8.8.8.8", "127.1")) assertEquals(Reason.NOT_LOCAL, reason { new.pair(host, 4_000, "123456") })
    }
}
