package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.KeyingMaterialExporter
import org.conscrypt.Conscrypt
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** A server on this machine that does with each caller what the test says. Errors in it are kept in [errors]. */
class FakeServer(private val talk: (Socket) -> Unit) : Closeable {
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val callers = CopyOnWriteArrayList<Socket>()
    val errors = CopyOnWriteArrayList<Throwable>()
    val calls = AtomicInteger()
    val port: Int get() = server.localPort

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val caller = try { server.accept() } catch (_: IOException) { break }
                callers += caller
                calls.incrementAndGet()
                thread(isDaemon = true) {
                    try { caller.use(talk) } catch (e: Throwable) { errors += e }
                }
            }
        }
    }

    fun hangUp() = callers.forEach { it.close() }

    override fun close() {
        server.close()
        hangUp()
    }
}

/** One adb packet as the other side sees it. Written apart from the code under test, so both cannot be wrong together. */
class Packet(val name: String, val arg0: Int, val arg1: Int, val payload: ByteArray = ByteArray(0)) {
    val text get() = payload.toString(Charsets.UTF_8)

    fun bytes(sum: Int = payload.sumOf { it.toInt() and 0xff }, length: Int = payload.size, magic: Int? = null): ByteArray {
        val command = ByteBuffer.wrap(name.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).getInt()
        return ByteBuffer.allocate(24 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command).putInt(arg0).putInt(arg1).putInt(length).putInt(sum).putInt(magic ?: (command xor -1)).put(payload).array()
    }

    companion object {
        fun read(input: InputStream): Packet? {
            val head = input.readNBytes(24)
            if (head.size < 24) return null
            val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
            return Packet(String(head, 0, 4), b.getInt(4), b.getInt(8), input.readNBytes(b.getInt(12)))
        }
    }
}

fun Socket.say(vararg packets: Packet) = synchronized(this) {
    packets.forEach { getOutputStream().write(it.bytes()) }
    getOutputStream().flush()
}

fun Socket.hear(): Packet = Packet.read(getInputStream()) ?: throw IOException("the client hung up")

fun Socket.hear(name: String): Packet = hear().also { check(it.name == name) { "wanted $name, got ${it.name}" } }

/** Greets like an old adb without TLS. */
fun Socket.greet(version: Int = 0x01000001, maxPayload: Int = 1 shl 20) {
    hear("CNXN")
    say(Packet("CNXN", version, maxPayload, "device::fake\u0000".toByteArray()))
}

object TestTls {
    val provider = Conscrypt.newProvider()
    val exporter = KeyingMaterialExporter { socket, label, length -> Conscrypt.exportKeyingMaterial(socket, label, null, length) }
    val mine = AdbKeyIdentity.generate("ezer@phone")
    private val theirs = AdbKeyIdentity.generate("adbd")
    val client = AdbTlsSocket(mine, exporter, provider)
    val server = AdbTlsSocket(theirs, exporter, provider)

    /** The server's side of a secure connection. */
    fun Socket.secure() = server.wrap(this, InetSocketAddress(inetAddress, port), client = false)
}
