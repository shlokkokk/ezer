package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.adb.AdbPairingException.Reason
import com.shlok.ezer.core.device.adb.AdbPeerInfo
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

/** Tells Android our key with the six digits of its pairing window. The code itself never leaves this phone. */
class AdbPairingClient(private val tls: AdbTlsSocket, private val random: SecureRandom = SecureRandom()) {
    fun pair(host: String, port: Int, code: String, timeoutMs: Int = 15_000): AdbPeerInfo {
        val address = AdbHostCheck.resolve(host)?.takeIf { port in 1..65_535 } ?: fail(Reason.NOT_LOCAL, "pairing only works with this phone")
        val socket = try {
            tls.connect(InetSocketAddress(address, port), timeoutMs)
        } catch (e: SSLException) {
            fail(Reason.TLS_FAILED, "the pairing window does not speak TLS", e)
        } catch (e: IOException) {
            fail(Reason.CONNECT_FAILED, "nobody answers on port $port", e)
        }
        return socket.use { exchange(it, code, timeoutMs) }
    }

    private fun exchange(socket: SSLSocket, code: String, timeoutMs: Int): AdbPeerInfo {
        val binding = try {
            tls.exportKeyingMaterial(socket, "adb-label\u0000", EXPORTED_BYTES)
        } catch (e: Exception) {
            fail(Reason.TLS_FAILED, "no key material from the secure connection", e)
        }
        val spake = Spake2(client = true, code.toByteArray() + binding, ByteArray(64).also(random::nextBytes))
        val theirs = try {
            PairingPackets.write(socket, PairingPackets.KEY_EXCHANGE, spake.message)
            PairingPackets.read(DeadlineInput(socket, timeoutMs), PairingPackets.KEY_EXCHANGE)
        } catch (e: AdbPairingException) {
            throw e
        } catch (e: IOException) {
            fail(Reason.CONNECT_FAILED, "the pairing window went away", e)
        }
        val key = spake.key(theirs) ?: fail(Reason.PROTOCOL, "unexpected answer from the pairing window")
        return info(socket, PairingCipher(key), timeoutMs)
    }

    private fun info(socket: Socket, cipher: PairingCipher, timeoutMs: Int): AdbPeerInfo {
        val mine = byteArrayOf(RSA_KEY) + tls.identity.adbPublicKey.toByteArray()
        val answer = try {
            PairingPackets.write(socket, PairingPackets.PEER_INFO, cipher.seal(mine.copyOf(PairingPackets.INFO_BYTES)))
            PairingPackets.read(DeadlineInput(socket, timeoutMs), PairingPackets.PEER_INFO)
        } catch (e: AdbPairingException) {
            throw e
        } catch (e: SocketTimeoutException) {
            fail(Reason.CONNECT_FAILED, "the pairing window does not answer", e)
        } catch (e: IOException) {
            // Android hangs up when it cannot open our packet, and that is what another code leads to.
            fail(Reason.WRONG_CODE, "the pairing window refused the code", e)
        }
        val theirs = try {
            cipher.open(answer)
        } catch (e: GeneralSecurityException) {
            fail(Reason.WRONG_CODE, "the code does not match", e)
        }
        if (theirs.size != PairingPackets.INFO_BYTES) fail(Reason.PROTOCOL, "peer info of a wrong size")
        val text = theirs.drop(1).takeWhile { it.toInt() != 0 }.toByteArray()
        return AdbPeerInfo(theirs[0].toInt() and 0xff, text.toString(Charsets.UTF_8))
    }

    private fun fail(reason: Reason, message: String, cause: Throwable? = null): Nothing =
        throw AdbPairingException(reason, message, cause)

    private companion object {
        const val EXPORTED_BYTES = 64
        const val RSA_KEY: Byte = 0
    }
}

/** Version, type, big endian length, then the content. */
internal object PairingPackets {
    const val KEY_EXCHANGE = 0
    const val PEER_INFO = 1
    const val INFO_BYTES = 8_192
    private const val VERSION = 1
    private const val HEADER = 6
    private const val LONGEST = 2 * INFO_BYTES

    fun write(socket: Socket, type: Int, content: ByteArray) {
        val packet = ByteBuffer.allocate(HEADER + content.size).put(VERSION.toByte()).put(type.toByte()).putInt(content.size).put(content)
        socket.getOutputStream().run {
            write(packet.array())
            flush()
        }
    }

    fun read(input: InputStream, type: Int): ByteArray {
        val head = ByteBuffer.wrap(AdbWire.exactly(input, HEADER))
        val known = head.get().toInt() == VERSION && head.get().toInt() == type
        val length = head.getInt(2)
        if (!known || length !in 1..LONGEST) throw AdbPairingException(Reason.PROTOCOL, "unexpected packet from the pairing window")
        return AdbWire.exactly(input, length)
    }
}

/** AES-128-GCM. Each direction counts its packets, and the count is the nonce. */
internal class PairingCipher(secret: ByteArray) {
    private val key = SecretKeySpec(hkdfSha256(secret, ByteArray(0), "adb pairing_auth aes-128-gcm key".toByteArray(), 16), "AES")
    private var sealed = 0L
    private var opened = 0L

    fun seal(plain: ByteArray): ByteArray = run(Cipher.ENCRYPT_MODE, sealed++, plain)

    fun open(secret: ByteArray): ByteArray = run(Cipher.DECRYPT_MODE, opened++, secret)

    private fun run(mode: Int, count: Long, data: ByteArray): ByteArray {
        val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(count).array()
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, key, GCMParameterSpec(128, nonce))
            doFinal(data)
        }
    }
}
