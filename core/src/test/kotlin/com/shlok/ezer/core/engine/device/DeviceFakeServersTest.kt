package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.adb.KeyingMaterialExporter
import com.shlok.ezer.core.device.shell.BuiltinShellPlatform
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.core.device.shell.RootStart
import com.shlok.ezer.core.device.shell.ShizukuPlatformState
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Fake local ADB server tests covering exec:<cmd>, multiplexed streams, slow answers,
 * quiet healthy connections > 15s, cut connections, wrong pairing code, and ShellEngine random events.
 */
class DeviceFakeServersTest {

    private fun testTls(): AdbTlsSocket {
        val id = AdbKeyIdentity.generate("test")
        return AdbTlsSocket(id, KeyingMaterialExporter { _, _, len -> ByteArray(len) })
    }

    private class FakeAdbServer(
        private val onOpen: (dest: String, remoteId: Int, localId: Int, reply: (Int, Int, Int, ByteArray) -> Unit) -> Unit,
    ) : Closeable {
        val openedDestinations = CopyOnWriteArrayList<String>()
        private val server = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        private val closed = AtomicBoolean(false)
        private val nextRemoteId = AtomicInteger(100)
        val port: Int get() = server.localPort

        init {
            thread(start = true, isDaemon = true, name = "fake-adb-accept") {
                while (!closed.get()) {
                    val client = try {
                        server.accept()
                    } catch (_: SocketException) {
                        break
                    }
                    thread(start = true, isDaemon = true, name = "fake-adb-conn") {
                        handleClient(client)
                    }
                }
            }
        }

        private fun handleClient(client: Socket) {
            client.use { s ->
                val inp = s.getInputStream()
                val out = s.getOutputStream()
                val writeLock = Any()
                fun send(cmd: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)) {
                    synchronized(writeLock) {
                        if (!s.isClosed) {
                            out.write(AdbWire.packet(cmd, arg0, arg1, payload))
                            out.flush()
                        }
                    }
                }
                while (!closed.get() && !s.isClosed) {
                    val pkt = try {
                        AdbWire.readPacket(inp, verifyChecksum = false) ?: break
                    } catch (_: Exception) {
                        break
                    }
                    when (pkt.command) {
                        AdbWire.CMD_CNXN -> {
                            send(AdbWire.CMD_CNXN, AdbWire.VERSION, AdbWire.MAX_PAYLOAD, "device::fake\u0000".toByteArray(StandardCharsets.UTF_8))
                        }
                        AdbWire.CMD_OPEN -> {
                            val dest = String(pkt.payload, StandardCharsets.UTF_8).trimEnd('\u0000')
                            openedDestinations += dest
                            val rId = nextRemoteId.getAndIncrement()
                            val lId = pkt.arg0
                            thread(start = true, isDaemon = true, name = "fake-adb-stream-$rId") {
                                onOpen(dest, rId, lId, ::send)
                            }
                        }
                    }
                }
            }
        }

        override fun close() {
            if (closed.compareAndSet(false, true)) {
                try { server.close() } catch (_: Exception) {}
            }
        }
    }

    @Test
    fun execOpensExecServiceAndSupportsMultiplexedStreams() = runBlocking {
        FakeAdbServer { dest, rId, lId, send ->
            send(AdbWire.CMD_OKAY, rId, lId, ByteArray(0))
            val delayMs = if (dest.contains("slow")) 120L else 10L
            Thread.sleep(delayMs)
            val reply = "reply:$dest".toByteArray(StandardCharsets.UTF_8)
            send(AdbWire.CMD_WRTE, rId, lId, reply)
            send(AdbWire.CMD_CLSE, rId, lId, ByteArray(0))
        }.use { server ->
            AdbClientConnection.open("127.0.0.1", server.port, testTls(), commandTimeoutMs = 5_000L).use { conn ->
                val results = (1..4).map { i ->
                    async {
                        val cmd = if (i % 2 == 0) "slow-$i" else "fast-$i"
                        conn.exec(cmd).use { it.readText() }
                    }
                }.awaitAll()
                assertEquals(listOf("reply:exec:fast-1", "reply:exec:slow-2", "reply:exec:fast-3", "reply:exec:slow-4"), results)
                assertTrue(server.openedDestinations.all { it.startsWith("exec:") })
            }
        }
    }

    @Test
    fun slowCommandTimesOutWithoutClosingHealthyConnection() = runBlocking {
        FakeAdbServer { dest, rId, lId, send ->
            send(AdbWire.CMD_OKAY, rId, lId, ByteArray(0))
            if (dest == "exec:hang") {
                Thread.sleep(800L)
            } else {
                send(AdbWire.CMD_WRTE, rId, lId, "ok".toByteArray(StandardCharsets.UTF_8))
                send(AdbWire.CMD_CLSE, rId, lId, ByteArray(0))
            }
        }.use { server ->
            AdbClientConnection.open("127.0.0.1", server.port, testTls(), commandTimeoutMs = 200L).use { conn ->
                val err = runCatching { conn.exec("hang").use { it.readText() } }.exceptionOrNull()
                assertTrue("Expected timeout IOException, got $err", err is IOException)
                assertFalse("Connection must remain open after single command timeout", conn.isClosed)
                val ok = conn.exec("quick").use { it.readText(timeoutMs = 2_000L) }
                assertEquals("ok", ok)
            }
        }
    }

    @Test
    fun quietConnectionRemainsAliveAfterIdlePeriod() = runBlocking {
        FakeAdbServer { dest, rId, lId, send ->
            send(AdbWire.CMD_OKAY, rId, lId, ByteArray(0))
            send(AdbWire.CMD_WRTE, rId, lId, "still-here:$dest".toByteArray(StandardCharsets.UTF_8))
            send(AdbWire.CMD_CLSE, rId, lId, ByteArray(0))
        }.use { server ->
            AdbClientConnection.open("127.0.0.1", server.port, testTls(), commandTimeoutMs = 5_000L).use { conn ->
                delay(16_000L)
                assertFalse("Quiet healthy connection must not close after 15s", conn.isClosed)
                val out = conn.exec("ping").use { it.readText() }
                assertEquals("still-here:exec:ping", out)
            }
        }
    }

    @Test
    fun cutConnectionTerminatesOpenStreamCleanly() = runBlocking {
        val server = FakeAdbServer { _, rId, lId, send ->
            send(AdbWire.CMD_OKAY, rId, lId, ByteArray(0))
            send(AdbWire.CMD_WRTE, rId, lId, "partial".toByteArray(StandardCharsets.UTF_8))
        }
        val conn = AdbClientConnection.open("127.0.0.1", server.port, testTls(), commandTimeoutMs = 2_000L)
        val stream = conn.exec("cut")
        server.close()
        val first = stream.read(timeoutMs = 2_000L)
        assertTrue(first != null || conn.isClosed)
        stream.close()
        conn.close()
    }

    @Test
    fun pairingWithWrongCodeOrBrokenServerThrowsPairingException() {
        val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val t = thread(start = true, isDaemon = true) {
            try {
                server.accept().use { s ->
                    s.getOutputStream().write("not-tls".toByteArray())
                    s.getOutputStream().flush()
                }
            } catch (_: Exception) {
            } finally {
                try { server.close() } catch (_: Exception) {}
            }
        }
        val client = AdbPairingClient(testTls())
        val err = runCatching { client.pair("127.0.0.1", server.localPort, "000000", timeoutMs = 2_000) }.exceptionOrNull()
        assertTrue("Expected AdbPairingException, got $err", err is AdbPairingException)
        t.join(2_000L)
    }

    @Test
    fun shellEngineHandlesRandomEventsWithoutCrashing() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        val helper = MutableStateFlow<Any?>(null)
        var pairedFlag = false
        var wifiOn = true
        var shizukuReady = false
        val platform = object : BuiltinShellPlatform {
            override fun paired() = pairedFlag
            override fun setPaired(paired: Boolean) { pairedFlag = paired }
            override fun wirelessDebugging(): Boolean? = wifiOn
            override fun wifiConnected() = wifiOn
            override suspend fun findPairingPorts(timeoutMs: Long): List<Int> = emptyList()
            override fun pair(port: Int, code: String) {}
            override suspend fun launchHelper() {}
            override fun stopHelper() {}
            override fun forget() { pairedFlag = false }
            override fun usbStarted() = false
            override fun setUsbStarted(on: Boolean) {}
            override fun rootStart() = RootStart.Off
            override fun shizukuState() = if (shizukuReady) {
                ShizukuPlatformState(installed = true, running = true, permissionGranted = true)
            } else {
                ShizukuPlatformState.Unavailable
            }
        }
        val engine = ShellEngine(platform, helper, scope, dispatcher, graceMs = 100L)
        engine.start()
        val rng = Random(991122)
        repeat(120) {
            when (rng.nextInt(6)) {
                0 -> helper.value = if (rng.nextBoolean()) Any() else null
                1 -> pairedFlag = rng.nextBoolean()
                2 -> wifiOn = rng.nextBoolean()
                3 -> shizukuReady = rng.nextBoolean()
                4 -> scope.advanceTimeBy(rng.nextLong(50L, 500L))
                5 -> scope.runCurrent()
            }
            val st = engine.status.value
            assertTrue(st is BuiltinShellStatus)
        }
    }
}
