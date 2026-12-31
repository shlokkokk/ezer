package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectPort
import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbConnectionException.Reason
import com.shlok.ezer.core.device.adb.AdbKeyUnreadableException
import com.shlok.ezer.core.device.adb.AdbServiceFinder
import com.shlok.ezer.core.device.adb.ConnectCandidates
import com.shlok.ezer.core.device.adb.LocalPortScan
import com.shlok.ezer.core.device.adb.LocalPortScanner
import com.shlok.ezer.core.device.adb.PortCache
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import kotlin.random.Random

/** Finding the port of wireless debugging, and never calling anybody but this phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class AdbPortsTest {
    private class Memory(var port: Int? = null) : PortCache {
        override fun load() = port
        override fun save(port: Int) { this.port = port }
    }

    private class Doors(val open: Set<Int>, val adb: Set<Int>) : LocalPortScanner {
        val asked = ArrayList<Pair<IntRange, Set<Int>>>()
        override suspend fun openPorts(host: String, ports: IntRange, skip: Set<Int>, budgetMs: Long): List<Int> {
            asked += ports to skip
            return open.filter { it in ports && it !in skip }.sorted()
        }
        override fun speaksAdbTls(host: String, port: Int, timeoutMs: Int) = port in adb
    }

    private fun refused(reason: Reason) = AdbConnectionException(reason, "$reason")

    @Test
    fun `a foreign program on the saved port never ends the search`() {
        val foreign = mapOf<String, (Socket) -> Unit>(
            "http" to { s -> s.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()); Thread.sleep(200) },
            "silent" to { Thread.sleep(1_500) }, "closes" to { }, "half" to { s -> s.getOutputStream().write(ByteArray(9)) },
            "huge" to { s -> s.getOutputStream().write(Packet("CNXN", 0, 0).bytes(length = Int.MAX_VALUE)); Thread.sleep(200) },
            "noise" to { s -> s.getOutputStream().write(Random(2).nextBytes(900)); Thread.sleep(200) },
        )
        for ((name, talk) in foreign) FakeServer(talk).use { bad ->
            FakeServer { s -> s.greet(); Thread.sleep(300) }.use { good ->
                val sources = listOf<(Memory) -> AdbPortFinder>(
                    { AdbPortFinder({ null }, { _, _ -> listOf(good.port) }, it) },
                    { AdbPortFinder({ null }, { _, _ -> emptyList() }, it, manual = { good.port }) },
                    { m -> AdbPortFinder({ null }, { _, _ -> emptyList() }, m, scan = AdbPortScanner(Doors(setOf(good.port), setOf(good.port)), { listOf("127.0.0.1") }, { good.port..good.port }, { emptySet() })) },
                )
                for (source in sources) runTest {
                    val memory = Memory(bad.port)
                    val calls = bad.calls.get()
                    source(memory).connect { host, port -> AdbClientConnection.open(host, port, TestTls.client, timeoutMs = 400) }.close()
                    assertEquals("$name: the good port is saved", good.port, memory.port)
                    assertEquals("$name: the bad one is called once", calls + 1, bad.calls.get())
                }
            }
        }
    }

    @Test
    fun `sources come in their order, each address once, and a typed port replaces the scan`() = runTest {
        val tried = ArrayList<Int>()
        var seen: ConnectCandidates? = null
        val doors = Doors(setOf(6), setOf(6))
        suspend fun search(typed: Int?): String = try {
            AdbPortFinder({ 1 }, { _, _ -> listOf(2, 3, 1) }, Memory(2), report = { seen = it }, manual = { typed }, scan = AdbPortScanner(doors, { listOf("127.0.0.1") }, { 5..7 }, { emptySet() }))
                .connect<Unit> { _, port -> tried += port; throw refused(Reason.CONNECT_FAILED) }
            "found"
        } catch (e: AdbConnectionException) { e.reason.name }
        assertEquals("CONNECT_FAILED", search(typed = null))
        assertEquals(listOf(1, 2, 3, 6), tried)
        assertEquals(ConnectCandidates(1, 3, 1, false, scanned = true, scanOpen = 1, scanAdb = 1), seen)
        assertEquals("tried ports are skipped", setOf(1, 2, 3), doors.asked.single().second)
        tried.clear()
        search(typed = 9)
        assertEquals(listOf(1, 2, 3, 9), tried)
        assertEquals(ConnectCandidates(1, 3, 1, false, manual = true), seen)
    }

    @Test
    fun `not authorized is tried twice and wins over later errors, not local stops at once`() = runTest {
        val tried = ArrayList<Pair<Int, Long>>()
        suspend fun search(answers: Map<Int, Throwable>): Throwable = runCatching {
            AdbPortFinder({ 1 }, { _, _ -> listOf(3) }, Memory(2)).connect<Unit> { _, port -> tried += port to currentTime; throw answers.getValue(port) }
        }.exceptionOrNull()!!
        val e = search(mapOf(1 to refused(Reason.UNAUTHORIZED), 2 to refused(Reason.TLS_FAILED), 3 to refused(Reason.CONNECT_FAILED)))
        assertEquals(Reason.UNAUTHORIZED, (e as AdbConnectionException).reason)
        assertEquals(listOf(1 to 0L, 1 to 300L, 2 to 300L, 2 to 600L, 3 to 600L), tried)
        tried.clear()
        assertEquals(Reason.NOT_LOCAL, (search(mapOf(1 to refused(Reason.NOT_LOCAL))) as AdbConnectionException).reason)
        assertEquals(1, tried.size)
        tried.clear()
        assertTrue("a broken key is no matter of ports", search(mapOf(1 to AdbKeyUnreadableException("x"))) is AdbKeyUnreadableException)
        assertEquals(1, tried.size)
        tried.clear()
        assertTrue(search(mapOf(1 to IOException("plain"), 2 to IOException("plain"), 3 to IOException("last"))).message == "last")
        assertEquals(3, tried.size)
    }

    @Test
    fun `broken sources are skipped, and with nothing at all the search says so`() = runTest {
        val finder = AdbPortFinder({ throw IllegalStateException() }, AdbServiceFinder { _, _ -> throw IOException() }, object : PortCache {
            override fun load(): Int? = throw IllegalStateException()
            override fun save(port: Int) = throw IllegalStateException()
        }, manual = { 7 })
        assertEquals("a port that cannot be saved is still good", 7, finder.connect { _, port -> port })
        try {
            AdbPortFinder({ null }, { _, _ -> emptyList() }, Memory()).connect { _, port -> port }
            fail()
        } catch (e: AdbConnectionException) {
            assertEquals(Reason.CONNECT_FAILED, e.reason)
        }
    }

    @Test
    fun `old and new find the same ports with the same calls`() {
        val d = Differences("ports", "the system's port comes before the saved one")
        val outcomes = listOf(null, refused(Reason.CONNECT_FAILED), refused(Reason.UNAUTHORIZED), refused(Reason.TLS_FAILED), refused(Reason.PROTOCOL), refused(Reason.NOT_LOCAL))
        for (seed in 0 until 1_500) {
            fun run(old: Boolean): List<Any?> {
                val r = Random(seed)
                fun port(oneIn: Int) = if (r.nextInt(oneIn) == 0) r.nextInt(1, 9) else null
                val (property, saved, typed) = Triple(port(2), port(2), port(4))
                val announced = List(r.nextInt(3)) { r.nextInt(1, 9) }
                val answers = (0..3_000).associateWith { outcomes[if (r.nextInt(5) == 0) 0 else r.nextInt(1, 6).let { n -> if (n == 5 && r.nextInt(6) != 0) 1 else n }] }
                val doors = Doors(List(4) { r.nextInt(1, 3_000) }.toSet(), List(6) { r.nextInt(1, 3_000) }.toSet())
                val skipping = setOf(r.nextInt(1, 9))
                val scans = r.nextInt(3) != 0
                val tried = ArrayList<Pair<Int, Long>>()
                val memory = Memory(saved)
                val reports = ArrayList<ConnectCandidates>()
                val searching = ArrayList<Boolean>()
                var end: Any? = null
                runTest {
                    val finder = AdbServiceFinder { _, _ -> announced }
                    fun open(port: Int): Int {
                        tried += port to currentTime
                        answers.getValue(port)?.let { throw it }
                        return port
                    }
                    end = try {
                        if (old) AdbConnectPort({ property }, finder, memory, report = reports::add, manual = { typed }, scanning = searching::add,
                            scan = LocalPortScan(doors, { listOf("127.0.0.1") }, { 1..3_000 }, { skipping }).takeIf { scans }).connect { _, port -> open(port) }
                        else AdbPortFinder({ property }, finder, memory, report = reports::add, manual = { typed }, scanning = searching::add,
                            scan = AdbPortScanner(doors, { listOf("127.0.0.1") }, { 1..3_000 }, { skipping }).takeIf { scans }).connect { _, port -> open(port) }
                    } catch (e: AdbConnectionException) { e.reason }
                }
                val both = property != null && saved != null
                return listOf(both, end, tried, memory.port, reports, searching, doors.asked)
            }
            val (a, b) = run(old = true) to run(old = false)
            val names = listOf("input", "end", "tried", "saved", "reports", "searching", "scanned")
            for (i in names.indices) d.same(names[i], a[i], b[i], "seed $seed\n old $a\n new $b") { "the system's port comes before the saved one".takeIf { a[0] == true } }
        }
        d.check()
    }

    @Test
    fun `the scan goes group by group, keeps to its budget and skips our own ports`() = runTest {
        val doors = Doors(setOf(40, 1_500, 2_600), setOf(1_500, 2_600))
        val found = AdbPortScanner(doors, { listOf("127.0.0.1", "8.8.8.8", "127.0.0.1") }, { 1..5_000 }, { setOf(77) }).scan(setOf(88))
        assertEquals(listOf(1_500), found.endpoints.map { it.port })
        assertEquals(listOf(2, 1), listOf(found.open, found.adb))
        assertEquals(listOf(1..1_024, 1_025..2_048), doors.asked.map { it.first })
        assertEquals(setOf(77, 88), doors.asked[0].second)
        var clock = 0L
        val slow = Doors(emptySet(), emptySet())
        AdbPortScanner(slow, { listOf("127.0.0.1") }, { 1..60_000 }, { emptySet() }, now = { clock.also { clock += 1_500 } }).scan(emptySet())
        assertTrue("${slow.asked.size}", slow.asked.size in 2..7)
    }

    @Test
    fun `the real scanner finds open doors, and adb only where TLS is asked for`() = runTest {
        val real = NioAdbPortScanner()
        val adb = FakeServer { s -> s.hear("CNXN"); s.say(Packet("STLS", 0x01000000, 0)); Thread.sleep(300) }
        val others = listOf<(Socket) -> Unit>(
            { it.greet(); Thread.sleep(300) }, { s -> s.hear("CNXN"); s.say(Packet("AUTH", 1, 0, ByteArray(20))); Thread.sleep(300) }, { Thread.sleep(2_000) }, { }, { s -> repeat(30) { s.getOutputStream().write(1); Thread.sleep(100) } },
        ).map { FakeServer(it) }
        try {
            val ports = (others + adb).map { it.port }
            val range = (ports.min() - 50).coerceAtLeast(1)..(ports.max() + 50).coerceAtMost(65_535)
            val open = real.openPorts("127.0.0.1", range, setOf(others[0].port), 10_000)
            assertTrue("$ports in $open", open.containsAll(ports - others[0].port))
            assertFalse("skipped", others[0].port in open)
            assertEquals(open.sorted().distinct(), open)
            assertTrue(real.speaksAdbTls("127.0.0.1", adb.port, 1_000))
            for (o in others) {
                val since = System.nanoTime()
                assertFalse(real.speaksAdbTls("127.0.0.1", o.port, 500))
                assertTrue("in time", System.nanoTime() - since < 1_500_000_000L)
            }
            assertEquals(emptyList<Int>(), real.openPorts("8.8.8.8", 53..53, emptySet(), 1_000))
        } finally {
            (others + adb).forEach { it.close() }
        }
    }

    /** The ports on which some program of this computer listens. */
    private fun listening(): Set<Int> = listOf("tcp", "tcp6").map { java.io.File("/proc/net/$it") }.filter { it.exists() }.flatMap { it.readLines().drop(1) }
        .map { it.trim().split(Regex("\\s+")) }.filter { it[3] == "0A" }.map { it[1].substringAfterLast(':').toInt(16) }.toSet()

    @Test
    fun `a call that reaches itself is no open port`() = runTest {
        // Every port of the kernel's own range may be given to the caller itself. None of them is open here, so none may be reported twice.
        val real = NioAdbPortScanner()
        val low = AdbPortScanner.parseRange(java.io.File("/proc/sys/net/ipv4/ip_local_port_range").takeIf { it.exists() }?.readText()).first
        repeat(3) {
            val before = listening()
            val found = real.openPorts("127.0.0.1", low..low + 3_000, emptySet(), 8_000)
            val listeners = before + listening()
            // A program that opens a port just between the two looks is possible, a second time for the same port is not.
            for (port in found - listeners) assertEquals("nobody listens on $port", emptyList<Int>(), real.openPorts("127.0.0.1", port..port, listening(), 500))
        }
    }

    @Test
    fun `only written out addresses of this phone are taken`() {
        fun own(text: String, zone: String = "lo", index: Int = 1) = AdbHostCheck.OwnAddress(InetAddress.getByName(text).address, zone, index)
        val phone = { listOf(own("192.168.1.7", "wlan0", 3), own("fe80::1", "wlan0", 3), own("2001:db8::5", "wlan0", 3)) }
        for (host in listOf("localhost", "localhost.", "127.0.0.1", "[::1]", "::ffff:127.0.0.1", "192.168.1.7", "::ffff:192.168.1.7", "::ffff:c0a8:107", "fe80::1%wlan0", "[fe80::1%3]", "fe80::1", "2001:DB8:0:0:0:0:0:5"))
            assertTrue(host, AdbHostCheck.isOwnAddress(host, phone))
        for (host in listOf("127.1", "0x7f.0.0.1", "0177.0.0.1", "2130706433", "example.com", "phone.local", "192.168.1.8", "fe80::1%rmnet0", "fe80::1%4", "fe80::2", "", "[]", "192.168.1.7%wlan0", "fe80::1%", "192.168.1.07"))
            assertFalse(host, AdbHostCheck.isOwnAddress(host, phone))
        assertEquals(3, (AdbHostCheck.resolve("fe80::1%wlan0", phone) as java.net.Inet6Address).scopeId)
    }

    @Test
    fun `a name is never looked up`() {
        // A lookup of a name under .invalid would take a name server. The check must answer without one, at once.
        val since = System.nanoTime()
        repeat(2_000) { assertFalse(AdbHostCheck.isOwnAddress("host$it.example.invalid")) }
        assertTrue(System.nanoTime() - since < 2_000_000_000L)
    }

    @Test
    fun `our own ports come and go`() {
        OwnListeningPortsRegistry.add(4_321)
        assertTrue(4_321 in OwnListeningPortsRegistry.snapshot())
        OwnListeningPortsRegistry.remove(4_321)
        assertFalse(4_321 in OwnListeningPortsRegistry.snapshot())
    }
}
