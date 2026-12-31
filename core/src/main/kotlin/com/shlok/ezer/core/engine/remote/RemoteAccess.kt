package com.shlok.ezer.core.engine.remote

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlin.math.ceil

class RemoteAccess(
    private val token: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxFailures: Int = 5,
    private val windowMs: Long = 60_000L,
    private val lockMs: Long = 60_000L,
    private val loopbackToken: () -> String? = { null },
    private val oauth: RemoteOAuth? = null,
    private val protocol: ProtocolEndpoint? = null,
    private val grants: ((String) -> String?)? = null,
) {
    sealed interface Verdict {
        data class Pass(
            val owner: String,
            val client: RemoteOAuth.ClientRef? = null,
            val grant: String? = null,
        ) : Verdict

        data class Reject(
            val status: Int,
            val message: String,
            val headers: Map<String, String> = emptyMap(),
        ) : Verdict
    }

    private class Failures(var count: Int, var since: Long, var lockedUntil: Long)

    private val failures = LinkedHashMap<String, Failures>()

    fun check(req: HttpRequest): Verdict {
        if (req.header("Origin") != null) {
            return Verdict.Reject(403, "Browser requests are not allowed")
        }
        val now = clock()
        synchronized(failures) {
            val f = failures[req.source]
            if (f != null && f.lockedUntil > now) {
                val retryAfter = maxOf(1L, ceil((f.lockedUntil - now) / 1000.0).toLong())
                return Verdict.Reject(
                    429,
                    "Too many failed attempts",
                    mapOf("Retry-After" to retryAfter.toString()),
                )
            }
        }
        val auth = req.header("Authorization")
        val given = if (auth != null && auth.startsWith("Bearer ", ignoreCase = true)) {
            auth.substring(7).trim()
        } else {
            null
        }
        if (!given.isNullOrEmpty()) {
            val net = token()
            if (!net.isNullOrEmpty() && same(given, net)) {
                clearFailure(req.source)
                return Verdict.Pass(RemoteOwnership.NETWORK)
            }
            if (req.remote.isLoopbackAddress) {
                val usb = loopbackToken()
                if (!usb.isNullOrEmpty() && same(given, usb)) {
                    clearFailure(req.source)
                    return Verdict.Pass(RemoteOwnership.USB)
                }
            }
            val grantId = grants?.invoke(given)
            if (grantId != null) {
                clearFailure(req.source)
                return Verdict.Pass(RemoteOwnership.NETWORK, grant = grantId)
            }
            val client = oauth?.clientFor(given)
            if (client != null) {
                clearFailure(req.source)
                return Verdict.Pass(RemoteOwnership.NETWORK, client = client)
            }
        }
        recordFailure(req.source, now)
        val challenge = oauth?.challenge() ?: "Bearer"
        return Verdict.Reject(
            401,
            "Missing or wrong access token",
            mapOf("WWW-Authenticate" to challenge),
        )
    }

    fun handle(req: HttpRequest, next: (HttpRequest) -> HttpResponse): HttpResponse = when (val v = check(req)) {
        is Verdict.Pass -> next(req.ownedBy(v.owner, v.client, v.grant))
        is Verdict.Reject -> {
            if (protocol != null && req.path == protocol.path) {
                protocol.rejected(v.status, v.message, v.headers)
            } else {
                RemoteTaskApi.error(v.status, "access_denied", v.message, v.headers)
            }
        }
    }

    private fun clearFailure(source: String) {
        synchronized(failures) {
            failures.remove(source)
        }
    }

    private fun recordFailure(source: String, now: Long) {
        synchronized(failures) {
            val existing = failures[source]
            if (existing == null || now - existing.since > windowMs) {
                failures[source] = Failures(1, now, if (maxFailures <= 1) now + lockMs else 0L)
            } else {
                existing.count++
                if (existing.count >= maxFailures) {
                    existing.lockedUntil = now + lockMs
                    existing.count = 0
                    existing.since = now
                }
            }
            while (failures.size > MAX_FAILURE_ENTRIES) {
                val oldestKey = failures.entries.minByOrNull { it.value.since }?.key ?: break
                failures.remove(oldestKey)
            }
        }
    }

    companion object {
        private const val MAX_FAILURE_ENTRIES = 256

        fun same(a: String, b: String): Boolean {
            val md = MessageDigest.getInstance("SHA-256")
            val da = md.digest(a.toByteArray(StandardCharsets.UTF_8))
            md.reset()
            val db = md.digest(b.toByteArray(StandardCharsets.UTF_8))
            return MessageDigest.isEqual(da, db)
        }

        fun privateAddress(a: InetAddress): Boolean {
            if (a.isLoopbackAddress || a.isLinkLocalAddress) return true
            val raw = a.address
            if (a is Inet4Address && raw.size == 4) return privateIpv4(raw)
            if (a is Inet6Address && raw.size == 16) {
                val mapped = raw.sliceArray(0..9).all { it == 0.toByte() } &&
                    raw[10] == 0xff.toByte() && raw[11] == 0xff.toByte()
                if (mapped) return privateIpv4(raw.sliceArray(12..15))
                val b0 = raw[0].toInt() and 0xff
                if ((b0 and 0xfe) == 0xfc) return true // ULA fc00::/7
                val b1 = raw[1].toInt() and 0xff
                if (b0 == 0xfe && (b1 and 0xc0) == 0x80) return true // Link-local fe80::/10
            }
            return false
        }

        private fun privateIpv4(raw: ByteArray): Boolean {
            val b0 = raw[0].toInt() and 0xff
            val b1 = raw[1].toInt() and 0xff
            return b0 == 127 ||
                b0 == 10 ||
                (b0 == 172 && b1 in 16..31) ||
                (b0 == 192 && b1 == 168) ||
                (b0 == 100 && b1 in 64..127) ||
                (b0 == 169 && b1 == 254)
        }
    }
}
