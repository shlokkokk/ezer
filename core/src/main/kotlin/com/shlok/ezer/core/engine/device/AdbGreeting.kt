package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbConnectionException
import com.shlok.ezer.core.device.adb.AdbConnectionException.Reason
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

/** From a port number to a connection that adb accepted. Every failure becomes an [AdbConnectionException] with its reason. */
internal class AdbGreeting(
    private val tls: AdbTlsSocket,
    private val timeoutMs: Int,
    private val offerKey: Boolean,
    private val authWaitMs: Int,
) {
    class Accepted(val socket: Socket, peer: AdbWire.Packet) {
        val banner: String = peer.payload.toString(Charsets.UTF_8).trimEnd('\u0000')
        val checkSums: Boolean = peer.arg0 < AdbWire.VERSION
        val maxPayload: Int = if (peer.arg1 <= 0) OLD_MAX_PAYLOAD else minOf(peer.arg1, AdbWire.MAX_PAYLOAD)
    }

    fun open(host: String, port: Int): Accepted {
        val address = AdbHostCheck.resolve(host)?.takeIf { port in 1..65_535 } ?: fail(Reason.NOT_LOCAL, "adb only connects to this phone")
        val target = InetSocketAddress(address, port)
        val socket = Socket()
        try {
            step(Reason.CONNECT_FAILED, "no connection to port $port") { socket.connect(target, timeoutMs) }
            return greet(socket, target).also {
                it.socket.soTimeout = 0
            }
        } catch (e: Throwable) {
            runCatching { socket.close() }
            throw e
        }
    }

    private fun greet(socket: Socket, target: InetSocketAddress): Accepted {
        // Ports change with every reboot, so somebody else may answer here. Whatever they say or do not say is a wrong
        // port and no reason to end a search.
        val first = step(Reason.PROTOCOL, "port ${target.port} does not speak adb") {
            socket.tcpNoDelay = true
            send(socket, AdbWire.hello())
            next(socket, timeoutMs)
        }
        return when (first.command) {
            AdbWire.CNXN -> Accepted(socket, first)
            AdbWire.STLS -> overTls(socket, target)
            AdbWire.AUTH -> withKey(socket, first)
            else -> fail(Reason.PROTOCOL, "port ${target.port} does not speak adb")
        }
    }

    private fun overTls(socket: Socket, target: InetSocketAddress): Accepted {
        val secure = step(Reason.TLS_FAILED, "no secure connection to adb") {
            socket.soTimeout = timeoutMs
            send(socket, AdbWire.encode(AdbWire.STLS, AdbWire.TLS_VERSION, 0))
            tls.wrap(socket, target, client = true)
        }
        val answer = try {
            next(secure, timeoutMs)
        } catch (e: SocketTimeoutException) {
            fail(Reason.PROTOCOL, "adb is silent after the secure connection", e)
        } catch (e: IOException) {
            // With TLS 1.3 a refused certificate only shows here, as an alert or a closed connection.
            if (e is SSLException || e is EOFException || e is SocketException) fail(Reason.UNAUTHORIZED, "adb refused our key", e)
            fail(Reason.PROTOCOL, "unexpected answer from adb", e)
        }
        if (answer.command != AdbWire.CNXN) fail(Reason.PROTOCOL, "unexpected answer from adb")
        return Accepted(secure, answer)
    }

    /** The older way without TLS: sign a token, and if the key is not known yet let the user decide about it. */
    private fun withKey(socket: Socket, first: AdbWire.Packet): Accepted {
        val answer = step(Reason.PROTOCOL, "adb broke off the sign-in") {
            if (first.arg0 != TOKEN) throw IOException("no token to sign")
            send(socket, AdbWire.encode(AdbWire.AUTH, SIGNATURE, 0, tls.identity.signToken(first.payload)))
            next(socket, timeoutMs)
        }
        if (answer.command == AdbWire.CNXN) return Accepted(socket, answer)
        if (answer.command != AdbWire.AUTH) fail(Reason.PROTOCOL, "unexpected answer from adb")
        if (!offerKey) fail(Reason.UNAUTHORIZED, "adb does not know our key")
        val decision = step(Reason.UNAUTHORIZED, "the key was not accepted on the phone") {
            send(socket, AdbWire.encode(AdbWire.AUTH, PUBLIC_KEY, 0, "${tls.identity.adbPublicKey}\u0000".toByteArray()))
            next(socket, authWaitMs)
        }
        if (decision.command != AdbWire.CNXN) fail(Reason.UNAUTHORIZED, "the key was not accepted on the phone")
        return Accepted(socket, decision)
    }

    private fun next(socket: Socket, limitMs: Int): AdbWire.Packet =
        AdbWire.read(DeadlineInput(socket, limitMs)) ?: throw EOFException("the connection was closed")

    private fun send(socket: Socket, bytes: ByteArray) = socket.getOutputStream().run {
        write(bytes)
        flush()
    }

    private inline fun <T> step(reason: Reason, message: String, action: () -> T): T = try {
        action()
    } catch (e: IOException) {
        fail(reason, message, e)
    }

    private fun fail(reason: Reason, message: String, cause: Throwable? = null): Nothing =
        throw AdbConnectionException(reason, message, cause)

    private companion object {
        const val TOKEN = 1
        const val SIGNATURE = 2
        const val PUBLIC_KEY = 3
        const val OLD_MAX_PAYLOAD = 4_096
    }
}
