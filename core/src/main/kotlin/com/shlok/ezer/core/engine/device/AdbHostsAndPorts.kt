package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbEndpoint
import com.shlok.ezer.core.device.adb.AdbServiceFinder
import com.shlok.ezer.core.device.adb.AdbServiceTypes
import com.shlok.ezer.core.device.adb.ConnectCandidates
import com.shlok.ezer.core.device.adb.LocalPortScanner
import com.shlok.ezer.core.device.adb.PortCache
import com.shlok.ezer.core.device.adb.ScanResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SocketChannel
import java.util.Collections

/**
 * Literal-only verification that a target host belongs to this phone (no DNS lookup ever).
 */
object AdbHostCheck {
    private val IPV4_DECIMAL = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    fun parseLiteral(host: String): InetAddress? {
        val trimmed = host.trim().let { h ->
            if (h.startsWith("[") && h.endsWith("]") && h.length > 2) h.substring(1, h.length - 1) else h
        }
        if (trimmed.equals("localhost", ignoreCase = true) || trimmed.equals("localhost.", ignoreCase = true)) {
            return InetAddress.getLoopbackAddress()
        }
        val m = IPV4_DECIMAL.matchEntire(trimmed)
        if (m != null) {
            val octets = ByteArray(4)
            for (i in 1..4) {
                val part = m.groupValues[i]
                if (part.length > 1 && part[0] == '0') return null // reject octal
                val v = part.toIntOrNull() ?: return null
                if (v !in 0..255) return null
                octets[i - 1] = v.toByte()
            }
            return InetAddress.getByAddress(octets)
        }
        // Only accept literal IPv6 (contains ':'), never hostnames or short IPv4.
        if (':' !in trimmed) return null
        return runCatching {
            val addr = InetAddress.getByName(trimmed)
            if (addr is Inet6Address || addr is Inet4Address) addr else null
        }.getOrNull()
    }

    fun isOwnAddress(
        host: String,
        localAddresses: () -> Set<InetAddress> = ::phoneInterfaceAddresses,
    ): Boolean {
        val addr = parseLiteral(host) ?: return false
        if (addr.isLoopbackAddress) return true
        val normalized = normalizeMapped(addr)
        if (normalized.isLoopbackAddress) return true
        val own = localAddresses().map(::normalizeMapped)
        return own.any { sameIp(it, normalized) }
    }

    fun phoneInterfaceAddresses(): Set<InetAddress> {
        val result = LinkedHashSet<InetAddress>()
        val ifaces = runCatching { Collections.list(NetworkInterface.getNetworkInterfaces()) }.getOrDefault(emptyList())
        for (iface in ifaces) {
            if (!runCatching { iface.isUp }.getOrDefault(false)) continue
            for (addr in Collections.list(iface.inetAddresses)) {
                result += normalizeMapped(addr)
            }
        }
        return result
    }

    private fun normalizeMapped(addr: InetAddress): InetAddress {
        val bytes = addr.address
        if (bytes.size == 16 && bytes.sliceArray(0..9).all { it == 0.toByte() } && bytes[10] == 0xff.toByte() && bytes[11] == 0xff.toByte()) {
            return InetAddress.getByAddress(bytes.sliceArray(12..15))
        }
        return addr
    }

    private fun sameIp(a: InetAddress, b: InetAddress): Boolean {
        if (!a.address.contentEquals(b.address)) return false
        if (a is Inet6Address && b is Inet6Address) {
            val za = a.scopeId
            val zb = b.scopeId
            if (za != 0 && zb != 0 && za != zb) return false
        }
        return true
    }
}

/** Tracks Ezer's own listening ports so port scans skip them. */
object OwnListeningPortsRegistry {
    private val ports = Collections.synchronizedSet(HashSet<Int>())

    fun add(port: Int) {
        if (port in 1..65_535) ports += port
    }

    fun remove(port: Int) {
        ports -= port
    }

    fun snapshot(): Set<Int> = synchronized(ports) { ports.toSet() }
}

/** Scans local ephemeral ports in 1024-port batches, probing open ports for an ADB TLS hello. */
class AdbPortScanner(
    private val scanner: LocalPortScanner,
    private val hosts: () -> List<String>,
    private val range: () -> IntRange,
    private val ownPorts: () -> Set<Int>,
    private val budgetMs: Long = 10_000L,
    private val probeTimeoutMs: Int = 1_000,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    suspend fun scan(skip: Set<Int>): ScanResult {
        val deadline = now() + budgetMs
        val targetHosts = hosts().filter { AdbHostCheck.isOwnAddress(it) }
        if (targetHosts.isEmpty()) return ScanResult(emptyList(), 0, 0)

        val scanRange = range()
        val excluded = skip + ownPorts()
        val found = ArrayList<AdbEndpoint>()
        var openCount = 0
        var adbCount = 0

        for (batchStart in scanRange.first..scanRange.last step PORT_BATCH_SIZE) {
            val leftMs = deadline - now()
            if (leftMs <= 0L) break
            val batchEnd = minOf(batchStart + PORT_BATCH_SIZE - 1, scanRange.last)
            val batchRange = batchStart..batchEnd

            for (host in targetHosts) {
                val hostLeftMs = deadline - now()
                if (hostLeftMs <= 0L) break
                val open = scanner.openPorts(host, batchRange, excluded, hostLeftMs)
                openCount += open.size
                for (p in open) {
                    if (now() >= deadline) break
                    if (scanner.speaksAdbTls(host, p, probeTimeoutMs)) {
                        adbCount++
                        found += AdbEndpoint(host, p)
                    }
                }
                if (found.isNotEmpty()) return ScanResult(found, openCount, adbCount)
            }
        }
        return ScanResult(found, openCount, adbCount)
    }

    companion object {
        val FALLBACK_RANGE = 30_000..65_535
        const val PORT_BATCH_SIZE = 1_024

        fun parseRange(text: String?): IntRange {
            val parts = text?.trim()?.split(Regex("\\s+")) ?: return FALLBACK_RANGE
            if (parts.size != 2) return FALLBACK_RANGE
            val lo = parts[0].toIntOrNull() ?: return FALLBACK_RANGE
            val hi = parts[1].toIntOrNull() ?: return FALLBACK_RANGE
            if (lo < 1_024 || hi > 65_535 || lo > hi) return FALLBACK_RANGE
            return lo..hi
        }
    }
}

/** NIO-based local port scanner that rejects self-connecting ephemeral sockets and probes ADB TLS hello. */
class NioAdbPortScanner(
    private val concurrency: Int = 200,
    private val connectTimeoutMs: Long = 150L,
) : LocalPortScanner {
    override suspend fun openPorts(host: String, ports: IntRange, skip: Set<Int>, budgetMs: Long): List<Int> = coroutineScope {
        val sem = Semaphore(concurrency)
        val open = Collections.synchronizedList(ArrayList<Int>())
        val deadline = System.nanoTime() / 1_000_000L + budgetMs
        ports.filter { it !in skip }.map { port ->
            async(Dispatchers.IO) {
                sem.withPermit {
                    if (System.nanoTime() / 1_000_000L < deadline && tryConnect(host, port)) {
                        open += port
                    }
                }
            }
        }.awaitAll()
        open.sorted()
    }

    private fun tryConnect(host: String, port: Int): Boolean {
        return try {
            SocketChannel.open().use { ch ->
                ch.configureBlocking(false)
                val target = InetSocketAddress(AdbHostCheck.parseLiteral(host) ?: return false, port)
                ch.connect(target)
                val start = System.nanoTime()
                while (!ch.finishConnect()) {
                    if ((System.nanoTime() - start) / 1_000_000L >= connectTimeoutMs) return false
                    Thread.sleep(5)
                }
                val localPort = (ch.localAddress as? InetSocketAddress)?.port
                // Reject TCP simultaneous-open self-connect on ephemeral port.
                if (localPort == port) return false
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    override fun speaksAdbTls(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            java.net.Socket().use { sock ->
                sock.soTimeout = timeoutMs
                val addr = AdbHostCheck.parseLiteral(host) ?: return false
                sock.connect(InetSocketAddress(addr, port), timeoutMs)
                val out = sock.getOutputStream()
                val inp = sock.getInputStream()
                out.write(AdbWire.packet(AdbWire.CMD_CNXN, AdbWire.VERSION, AdbWire.MAX_PAYLOAD, "host::".toByteArray()))
                out.flush()
                val header = AdbWire.readHeader(inp) ?: return false
                header.command == AdbWire.CMD_STLS || header.command == AdbWire.CMD_AUTH || header.command == AdbWire.CMD_CNXN
            }
        } catch (_: Throwable) {
            false
        }
    }
}

/**
 * Resolves the wireless debugging connect port across saved cache, property, mDNS, local scan, and manual entry.
 * Fixes Bug A: continues to the next candidate when a foreign program responds with [AdbConnectionException.Reason.PROTOCOL].
 */
class AdbPortFinder(
    private val property: () -> Int?,
    private val finder: AdbServiceFinder,
    private val cache: PortCache,
    private val mdnsTimeoutMs: Long = 3_000L,
    private val report: (ConnectCandidates) -> Unit = {},
    private val scan: AdbPortScanner? = null,
    private val manual: () -> Int? = { null },
    private val scanning: (Boolean) -> Unit = {},
    private val localHost: String = LOCALHOST,
    private val tlsRetryDelayMs: Long = 300L,
) {
    suspend fun <T> connect(open: suspend (host: String, port: Int) -> T): T {
        val tried = LinkedHashSet<Pair<String, Int>>()
        val cachedPort = cache.load() ?: 0
        val propPort = property() ?: 0
        var mdnsPort = 0
        var scanOpen = 0
        var scanAdb = 0
        var scanned = false
        var manualUsed = false
        var unauthorizedError: AdbConnectionException? = null
        var lastError: Throwable? = null

        suspend fun tryEndpoint(host: String, port: Int): T? {
            if (port !in 1..65_535) return null
            val key = host to port
            if (!tried.add(key)) return null

            var attempts = 0
            while (attempts < 2) {
                attempts++
                try {
                    val conn = open(host, port)
                    cache.save(port)
                    report(ConnectCandidates(propPort, mdnsPort, cachedPort, true, scanned, scanOpen, scanAdb, manualUsed))
                    return conn
                } catch (c: CancellationException) {
                    throw c
                } catch (e: AdbConnectionException) {
                    if (e.reason == AdbConnectionException.Reason.NOT_LOCAL) throw e
                    if (e.reason == AdbConnectionException.Reason.UNAUTHORIZED) {
                        unauthorizedError = e
                    }
                    lastError = e
                    if (attempts == 1 && (e.reason == AdbConnectionException.Reason.TLS_FAILED || e.reason == AdbConnectionException.Reason.UNAUTHORIZED)) {
                        delay(tlsRetryDelayMs)
                        continue
                    }
                    return null
                } catch (t: Throwable) {
                    lastError = t
                    return null
                }
            }
            return null
        }

        if (cachedPort > 0) tryEndpoint(localHost, cachedPort)?.let { return it }
        if (propPort > 0) tryEndpoint(localHost, propPort)?.let { return it }

        val mdnsPorts = runCatching { finder.findPorts(AdbServiceTypes.CONNECT, mdnsTimeoutMs) }.getOrDefault(emptyList())
        if (mdnsPorts.isNotEmpty()) mdnsPort = mdnsPorts.first()
        for (p in mdnsPorts) {
            tryEndpoint(localHost, p)?.let { return it }
        }

        val manualPort = manual()
        if (manualPort != null && manualPort in 1..65_535) {
            manualUsed = true
            tryEndpoint(localHost, manualPort)?.let { return it }
        } else if (scan != null) {
            scanned = true
            scanning(true)
            try {
                val res = scan.scan(tried.map { it.second }.toSet())
                scanOpen = res.open
                scanAdb = res.adb
                for (ep in res.endpoints) {
                    tryEndpoint(ep.host, ep.port)?.let { return it }
                }
            } finally {
                scanning(false)
            }
        }

        report(ConnectCandidates(propPort, mdnsPort, cachedPort, false, scanned, scanOpen, scanAdb, manualUsed))
        throw unauthorizedError ?: lastError ?: AdbConnectionException(AdbConnectionException.Reason.CONNECT_FAILED, "No ADB port responded")
    }

    companion object {
        const val LOCALHOST = "127.0.0.1"
        const val TCPIP_PORT = 5555
    }
}
