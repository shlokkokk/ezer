package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbEndpoint
import com.shlok.ezer.core.device.adb.LocalPortScanner
import com.shlok.ezer.core.device.adb.ScanResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/** Ports Ezer itself listens on. A scan must not call them. */
object OwnListeningPortsRegistry {
    private val open: MutableSet<Int> = Collections.newSetFromMap(ConcurrentHashMap())

    fun add(port: Int) {
        open.add(port)
    }

    fun remove(port: Int) {
        open.remove(port)
    }

    fun snapshot(): Set<Int> = open.toSet()
}

/** The last way to find adb: knock on every port of this phone, group by group, until one answers like adb. */
class AdbPortScanner(
    private val scanner: LocalPortScanner,
    private val hosts: () -> List<String>,
    private val range: () -> IntRange,
    private val ownPorts: () -> Set<Int> = OwnListeningPortsRegistry::snapshot,
    private val budgetMs: Long = 10_000L,
    private val probeTimeoutMs: Int = 1_000,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    suspend fun scan(skip: Set<Int>): ScanResult {
        val end = now() + budgetMs
        val here = hosts().distinct().filter { AdbHostCheck.isOwnAddress(it) }
        val without = skip + ownPorts()
        var open = 0
        for (group in groups(range())) {
            val found = ArrayList<AdbEndpoint>()
            for (host in here) {
                if (now() >= end) return ScanResult(found, open, found.size)
                val answering = scanner.openPorts(host, group, without, end - now())
                open += answering.size
                for (port in answering) {
                    val left = end - now()
                    if (left <= 0) break
                    val limit = minOf(probeTimeoutMs.toLong(), left).toInt()
                    if (withContext(Dispatchers.IO) { scanner.speaksAdbTls(host, port, limit) }) found += AdbEndpoint(host, port)
                }
            }
            if (found.isNotEmpty()) return ScanResult(found, open, found.size)
        }
        return ScanResult(emptyList(), open, 0)
    }

    private fun groups(all: IntRange): List<IntRange> =
        (all step PORT_BATCH_SIZE).map { it..minOf(it + PORT_BATCH_SIZE - 1, all.last) }

    companion object {
        val FALLBACK_RANGE = 30_000..65_535
        const val PORT_BATCH_SIZE = 1_024
        private const val FIRST_FREE_PORT = 1_024

        /** Reads the kernel's range for changing ports. Anything odd gives [FALLBACK_RANGE]. */
        fun parseRange(text: String?): IntRange {
            val numbers = text.orEmpty().trim().split(Regex("\\s+")).map { it.toIntOrNull() }
            val (low, high) = numbers.takeIf { it.size == 2 } ?: return FALLBACK_RANGE
            return if (low != null && high != null && low >= FIRST_FREE_PORT && low <= high && high <= 65_535) low..high else FALLBACK_RANGE
        }
    }
}

/** Knocks on many ports at once from one thread. */
class NioAdbPortScanner(private val concurrency: Int = 200, private val connectTimeoutMs: Long = 150L) : LocalPortScanner {
    override suspend fun openPorts(host: String, ports: IntRange, skip: Set<Int>, budgetMs: Long): List<Int> {
        val address = AdbHostCheck.resolve(host) ?: return emptyList()
        val end = System.nanoTime() + budgetMs * 1_000_000L
        val waiting = ports.filterNot(skip::contains).iterator()
        val open = ArrayList<Int>()
        withContext(Dispatchers.IO) {
            Selector.open().use { selector ->
                try {
                    while (true) {
                        ensureActive()
                        val nowNs = System.nanoTime()
                        if (nowNs >= end) break
                        selector.keys().filter { it.isValid && nowNs >= (it.attachment() as Knock).endNs }.forEach(::drop)
                        while (selector.keys().count { it.isValid } < concurrency && waiting.hasNext()) {
                            val port = waiting.next()
                            if (knock(selector, InetSocketAddress(address, port), nowNs)) open += port
                        }
                        if (selector.keys().none { it.isValid } && !waiting.hasNext()) break
                        selector.select(POLL_MS)
                        for (key in selector.selectedKeys()) if (answered(key)) open += (key.attachment() as Knock).port
                        selector.selectedKeys().clear()
                    }
                } finally {
                    selector.keys().forEach(::drop)
                }
            }
        }
        return open.sorted()
    }

    private class Knock(val port: Int, val endNs: Long)

    /** True when the port answered at once. */
    private fun knock(selector: Selector, target: InetSocketAddress, nowNs: Long): Boolean {
        val channel = SocketChannel.open()
        try {
            channel.configureBlocking(false)
            if (channel.connect(target)) return isOther(channel).also { channel.close() }
            channel.register(selector, SelectionKey.OP_CONNECT, Knock(target.port, nowNs + connectTimeoutMs * 1_000_000L))
        } catch (_: IOException) {
            channel.close()
        }
        return false
    }

    private fun answered(key: SelectionKey): Boolean {
        val channel = key.channel() as SocketChannel
        return try {
            key.isValid && channel.finishConnect() && isOther(channel)
        } catch (_: IOException) {
            false
        } finally {
            drop(key)
        }
    }

    /** A call to a free port may get that very port as its own and then talks to itself. */
    private fun isOther(channel: SocketChannel): Boolean = channel.localAddress != channel.remoteAddress

    private fun drop(key: SelectionKey) {
        key.cancel()
        runCatching { key.channel().close() }
    }

    override fun speaksAdbTls(host: String, port: Int, timeoutMs: Int): Boolean {
        val address = AdbHostCheck.resolve(host) ?: return false
        return try {
            Socket().use { socket ->
                val end = System.nanoTime() + timeoutMs * 1_000_000L
                socket.connect(InetSocketAddress(address, port), timeoutMs)
                if (socket.localSocketAddress == socket.remoteSocketAddress) return false
                socket.getOutputStream().write(AdbWire.hello())
                val left = ((end - System.nanoTime()) / 1_000_000L).toInt()
                AdbWire.read(DeadlineInput(socket, left))?.command == AdbWire.STLS
            }
        } catch (_: IOException) {
            false
        }
    }

    private companion object {
        const val POLL_MS = 20L
    }
}
