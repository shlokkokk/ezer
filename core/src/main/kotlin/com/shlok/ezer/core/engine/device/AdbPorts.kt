package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbConnectionException.Reason
import com.shlok.ezer.core.device.adb.AdbServiceFinder
import com.shlok.ezer.core.device.adb.AdbServiceTypes
import com.shlok.ezer.core.device.adb.ConnectCandidates
import com.shlok.ezer.core.device.adb.PortCache
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * Finds the port of wireless debugging, which changes with every reboot. All sources are tried one after another; an
 * address that belongs to another program costs one try and never ends the search.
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
        val tries = Tries(open)
        var seen = ConnectCandidates(property = 0, mdns = 0, cache = 0, connected = false)
        try {
            val typed = usable(manual)
            seen = seen.copy(manual = typed != null)
            // What the system says now is newer than what worked before the last reboot.
            usable(property)?.let { port ->
                seen = seen.copy(property = 1)
                tries.at(localHost, port)?.let { return it.value }
            }
            usable(cache::load)?.let { port ->
                seen = seen.copy(cache = 1)
                tries.at(localHost, port)?.let { return it.value }
            }

            val announced = announced()
            seen = seen.copy(mdns = announced.size)
            for (port in announced) tries.at(localHost, port)?.let { return it.value }

            if (typed != null) {
                tries.at(localHost, typed)?.let { return it.value }
            } else if (scan != null) {
                val found = searching { scan.scan(tries.ports(localHost)) }
                seen = seen.copy(scanned = true, scanOpen = found.open, scanAdb = found.adb)
                for (end in found.endpoints) tries.at(end.host, end.port)?.let { return it.value }
            }
            throw tries.error()
        } finally {
            report(seen.copy(connected = tries.connected))
        }
    }

    private inner class Tries<T>(private val open: suspend (String, Int) -> T) {
        private val tried = LinkedHashSet<Pair<String, Int>>()
        private var refused: IOException? = null
        private var last: IOException? = null
        var connected = false
            private set

        fun ports(host: String): Set<Int> = tried.filter { it.first == host }.map { it.second }.toSet()

        /** "Not authorized" is worth more than anything after it: only this tells the user to pair again. */
        fun error(): IOException = refused ?: last ?: AdbConnectionException(Reason.CONNECT_FAILED, "no adb port found")

        suspend fun at(host: String, port: Int): Success<T>? {
            if (!tried.add(host to port)) return null
            val first = once(host, port)
            if (first != null || !secondLook()) return first
            delay(tlsRetryDelayMs)
            return once(host, port)
        }

        /** Right after a pairing Android needs a moment to know the new key. */
        private fun secondLook() = (last as? AdbConnectionException)?.reason in setOf(Reason.TLS_FAILED, Reason.UNAUTHORIZED)

        private suspend fun once(host: String, port: Int): Success<T>? = try {
            Success(open(host, port)).also {
                connected = true
                remember(port)
            }
        } catch (e: IOException) {
            val reason = (e as? AdbConnectionException)?.reason
            if (reason == Reason.NOT_LOCAL) throw e
            if (reason == Reason.UNAUTHORIZED) refused = e
            last = e
            null
        }
    }

    /** A port that cannot be saved is only searched for again next time. */
    private fun remember(port: Int) = try {
        cache.save(port)
    } catch (_: Exception) {
    }

    private class Success<T>(val value: T)

    private fun usable(source: () -> Int?): Int? = runCatching(source).getOrNull()?.takeIf { it in 1..65_535 }

    private suspend fun announced(): List<Int> = try {
        finder.findPorts(AdbServiceTypes.CONNECT, mdnsTimeoutMs).filter { it in 1..65_535 }
    } catch (e: Exception) {
        passOnCancel(e)
        emptyList()
    }

    private suspend fun <R> searching(action: suspend () -> R): R {
        scanning(true)
        return try {
            action()
        } finally {
            scanning(false)
        }
    }

    companion object {
        const val LOCALHOST = "127.0.0.1"
        const val TCPIP_PORT = 5_555
    }
}
