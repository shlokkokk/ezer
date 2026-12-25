package com.shlok.ezer.core.engine.device

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The packets of adb: six little endian numbers, then the payload. */
internal object AdbWire {
    const val CNXN = 0x4e584e43
    const val AUTH = 0x48545541
    const val STLS = 0x534c5453
    const val OPEN = 0x4e45504f
    const val OKAY = 0x59414b4f
    const val WRTE = 0x45545257
    const val CLSE = 0x45534c43

    const val VERSION = 0x01000001
    const val TLS_VERSION = 0x01000000
    const val MAX_PAYLOAD = 1 shl 20
    private const val HEADER = 24

    class Packet(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray, private val checksum: Int) {
        /** Newer peers leave the checksum out. */
        fun checkSum() {
            if (sum(payload) != checksum) throw IOException("adb packet with a wrong checksum")
        }
    }

    fun hello(): ByteArray = encode(CNXN, VERSION, MAX_PAYLOAD, "host::\u0000".toByteArray())

    fun encode(command: Int, arg0: Int, arg1: Int, payload: ByteArray = NOTHING): ByteArray {
        val out = ByteBuffer.allocate(HEADER + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        for (n in intArrayOf(command, arg0, arg1, payload.size, sum(payload), command.inv())) out.putInt(n)
        return out.put(payload).array()
    }

    /** Null when the peer closed between two packets. */
    fun read(input: InputStream): Packet? {
        val first = input.read()
        if (first < 0) return null
        val head = ByteBuffer.wrap(byteArrayOf(first.toByte()) + exactly(input, HEADER - 1)).order(ByteOrder.LITTLE_ENDIAN)
        val (command, arg0, arg1, length, checksum) = List(5) { head.getInt() }
        if (head.getInt() != command.inv()) throw IOException("not an adb packet")
        if (length !in 0..MAX_PAYLOAD) throw IOException("adb packet of impossible size")
        return Packet(command, arg0, arg1, exactly(input, length), checksum)
    }

    fun exactly(input: InputStream, count: Int): ByteArray {
        val bytes = ByteArray(count)
        var have = 0
        while (have < count) {
            val n = input.read(bytes, have, count - have)
            if (n < 0) throw EOFException("the connection ended inside a packet")
            have += n
        }
        return bytes
    }

    private fun sum(bytes: ByteArray): Int = bytes.fold(0) { all, b -> all + (b.toInt() and 0xff) }

    private val NOTHING = ByteArray(0)
}

/** Reads from [socket] until [limitMs] are over in total. A limit for each read alone lets a slow drip go on for ever. */
internal class DeadlineInput(private val socket: Socket, limitMs: Int) : InputStream() {
    private val source = socket.getInputStream()
    private val end = System.nanoTime() + limitMs * 1_000_000L

    override fun read(): Int = source.also { arm() }.read()
    override fun read(b: ByteArray, off: Int, len: Int): Int = source.also { arm() }.read(b, off, len)

    private fun arm() {
        val left = (end - System.nanoTime()) / 1_000_000L
        if (left <= 0) throw SocketTimeoutException("no complete answer in time")
        socket.soTimeout = left.toInt().coerceAtLeast(1)
    }
}
