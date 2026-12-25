package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbPairingException
import com.shlok.ezer.core.device.adb.AdbPeerInfo
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLException

/** Pure JVM edwards25519 arithmetic + SPAKE2 + HKDF-SHA256 for Android wireless pairing. */
object Spake2Protocol {
    val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val SQRT_M1: BigInteger = BigInteger.valueOf(2)
        .modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

    data class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger) {
        companion object {
            val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        }
    }

    private val B_Y = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
    val B: Point = fromAffine(recoverX(B_Y, false), B_Y)
    val M: Point = decodePoint(hexToBytes("d048032c6ea0b6d697ddc2e86bda85a33adac920f1bf18e1b0c6d166a5cecdaf"))
    val N: Point = decodePoint(hexToBytes("d3bfb518f44f3430f29d0c92af503865a1ed3281dc69b35dd868ba85f886c4ab"))

    fun fromAffine(x: BigInteger, y: BigInteger): Point =
        Point(x.mod(P), y.mod(P), BigInteger.ONE, x.multiply(y).mod(P))

    fun add(p1: Point, p2: Point): Point {
        val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
        val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
        val c = p1.t.multiply(BigInteger.valueOf(2)).multiply(D).multiply(p2.t).mod(P)
        val d = p1.z.multiply(BigInteger.valueOf(2)).multiply(p2.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return Point(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P))
    }

    fun negate(pt: Point): Point = Point(P.subtract(pt.x).mod(P), pt.y, pt.z, P.subtract(pt.t).mod(P))

    fun scalarMult(pt: Point, scalar: BigInteger): Point {
        var k = scalar.mod(L)
        var res = Point.IDENTITY
        var cur = pt
        while (k > BigInteger.ZERO) {
            if (k.testBit(0)) res = add(res, cur)
            cur = add(cur, cur)
            k = k.shiftRight(1)
        }
        return res
    }

    fun encodePoint(pt: Point): ByteArray {
        val zInv = pt.z.modInverse(P)
        val x = pt.x.multiply(zInv).mod(P)
        val y = pt.y.multiply(zInv).mod(P)
        val out = ByteArray(32)
        val yb = y.toByteArray()
        for (i in 0 until minOf(32, yb.size)) out[i] = yb[yb.size - 1 - i]
        if (x.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }

    fun decodePoint(bytes: ByteArray): Point {
        require(bytes.size == 32) { "Point must be 32 bytes" }
        val copy = bytes.copyOf()
        val xSign = (copy[31].toInt() and 0x80) != 0
        copy[31] = (copy[31].toInt() and 0x7F).toByte()
        val y = BigInteger(1, copy.reversedArray())
        if (y >= P) throw IllegalArgumentException("y out of range")
        return fromAffine(recoverX(y, xSign), y)
    }

    private fun recoverX(y: BigInteger, xSign: Boolean): BigInteger {
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        var x = u.multiply(v.pow(3).mod(P)).multiply(
            u.multiply(v.pow(7).mod(P)).modPow(P.subtract(BigInteger.valueOf(5)).shiftRight(3), P)
        ).mod(P)
        val check = v.multiply(x).multiply(x).mod(P)
        if (check != u) {
            if (check == P.subtract(u).mod(P)) x = x.multiply(SQRT_M1).mod(P)
            else throw IllegalArgumentException("Invalid edwards25519 point")
        }
        if (x.testBit(0) != xSign) x = P.subtract(x).mod(P)
        if (x == BigInteger.ZERO && xSign) throw IllegalArgumentException("Invalid zero sign")
        return x
    }

    fun passwordScalar(password: ByteArray): BigInteger =
        BigInteger(1, MessageDigest.getInstance("SHA-512").digest(password)).mod(L)

    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        val out = ByteArrayOutputStream()
        var prev = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(prev)
            mac.update(info)
            mac.update(counter.toByte())
            prev = mac.doFinal()
            out.write(prev)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
        hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}

/** Android wireless debugging SPAKE2 pairing client. */
class AdbPairingClient(private val tls: AdbTlsSocket) {
    fun pair(host: String, port: Int, code: String, timeoutMs: Int = 15_000): AdbPeerInfo {
        if (!AdbHostCheck.isOwnAddress(host)) {
            throw AdbPairingException(AdbPairingException.Reason.NOT_LOCAL, "Refusing non-local pairing host: $host")
        }
        val addr = InetSocketAddress(
            AdbHostCheck.parseLiteral(host) ?: throw AdbPairingException(AdbPairingException.Reason.NOT_LOCAL, "Invalid host"),
            port,
        )
        val socket = try {
            tls.connect(addr, timeoutMs)
        } catch (e: SSLException) {
            throw AdbPairingException(AdbPairingException.Reason.TLS_FAILED, "TLS failed during pairing", e)
        } catch (e: IOException) {
            throw AdbPairingException(AdbPairingException.Reason.CONNECT_FAILED, "Connection failed during pairing", e)
        }

        return socket.use { s ->
            s.soTimeout = timeoutMs
            val ekm = try {
                tls.exportKeyingMaterial(s, "adb-label\u0000", 64)
            } catch (t: Throwable) {
                throw AdbPairingException(AdbPairingException.Reason.TLS_FAILED, "Keying material export failed", t)
            }
            val w = Spake2Protocol.passwordScalar(code.toByteArray(StandardCharsets.UTF_8) + ekm)
            val x = BigInteger(1, ByteArray(32).also { SecureRandom().nextBytes(it) }).mod(Spake2Protocol.L)
            val msgX = Spake2Protocol.encodePoint(
                Spake2Protocol.add(Spake2Protocol.scalarMult(Spake2Protocol.B, x), Spake2Protocol.scalarMult(Spake2Protocol.M, w))
            )

            val inp = s.inputStream
            val out = s.outputStream
            try {
                writePacket(out, TYPE_KEY_EXCHANGE, msgX)
                val (typeY, msgY) = readPacket(inp)
                if (typeY != TYPE_KEY_EXCHANGE || msgY.size != 32) {
                    throw AdbPairingException(AdbPairingException.Reason.PROTOCOL, "Unexpected pairing key exchange packet")
                }
                val peerY = runCatching { Spake2Protocol.decodePoint(msgY) }
                    .getOrElse { throw AdbPairingException(AdbPairingException.Reason.PROTOCOL, "Invalid peer SPAKE2 point", it) }
                val kPt = Spake2Protocol.scalarMult(
                    Spake2Protocol.add(peerY, Spake2Protocol.negate(Spake2Protocol.scalarMult(Spake2Protocol.N, w))),
                    x,
                )
                val key = Spake2Protocol.hkdfSha256(
                    buildTranscript(msgX, msgY, Spake2Protocol.encodePoint(kPt)),
                    ByteArray(0),
                    "adb pairing_auth aes-128-gcm key".toByteArray(),
                    16,
                )

                val peerInfo = ByteArray(PEER_INFO_SIZE)
                peerInfo[0] = 0
                val pubBytes = tls.identity.adbPublicKey.toByteArray(StandardCharsets.UTF_8)
                System.arraycopy(pubBytes, 0, peerInfo, 1, minOf(pubBytes.size, PEER_INFO_SIZE - 1))
                writePacket(out, TYPE_PEER_INFO, gcmEncrypt(key, 0L, peerInfo))

                val (typePeer, encPeer) = readPacket(inp)
                if (typePeer != TYPE_PEER_INFO) {
                    throw AdbPairingException(AdbPairingException.Reason.PROTOCOL, "Unexpected peer info packet")
                }
                val decPeer = try {
                    gcmDecrypt(key, 0L, encPeer)
                } catch (t: Throwable) {
                    throw AdbPairingException(AdbPairingException.Reason.WRONG_CODE, "Pairing code rejected", t)
                }
                if (decPeer.isEmpty()) throw AdbPairingException(AdbPairingException.Reason.PROTOCOL, "Empty peer info")
                val zeroIdx = (1 until decPeer.size).firstOrNull { decPeer[it] == 0.toByte() } ?: decPeer.size
                AdbPeerInfo(decPeer[0].toInt() and 0xFF, String(decPeer, 1, zeroIdx - 1, StandardCharsets.UTF_8))
            } catch (e: AdbPairingException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw AdbPairingException(AdbPairingException.Reason.CONNECT_FAILED, "Pairing timed out", e)
            } catch (e: IOException) {
                throw AdbPairingException(AdbPairingException.Reason.CONNECT_FAILED, "Pairing IO error", e)
            }
        }
    }

    private fun buildTranscript(x: ByteArray, y: ByteArray, k: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        fun putLen(b: ByteArray) {
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(b.size.toLong()).array())
            out.write(b)
        }
        putLen("adb pair client".toByteArray())
        putLen("adb pair server".toByteArray())
        putLen(x); putLen(y); putLen(k)
        return MessageDigest.getInstance("SHA-512").digest(out.toByteArray())
    }

    private fun writePacket(out: OutputStream, type: Int, payload: ByteArray) {
        val hdr = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
        hdr.put(1.toByte()); hdr.put(type.toByte()); hdr.putInt(payload.size)
        out.write(hdr.array()); out.write(payload); out.flush()
    }

    private fun readPacket(inp: InputStream): Pair<Int, ByteArray> {
        val hdr = ByteArray(6)
        var off = 0
        while (off < 6) {
            val n = inp.read(hdr, off, 6 - off)
            if (n < 0) throw EOFException("Pairing stream closed")
            off += n
        }
        val bb = ByteBuffer.wrap(hdr).order(ByteOrder.BIG_ENDIAN)
        val ver = bb.get().toInt() and 0xFF
        val type = bb.get().toInt() and 0xFF
        val len = bb.getInt()
        if (ver != 1 || len !in 1..16_384) throw AdbPairingException(AdbPairingException.Reason.PROTOCOL, "Invalid pairing packet header")
        val body = ByteArray(len)
        var bOff = 0
        while (bOff < len) {
            val n = inp.read(body, bOff, len - bOff)
            if (n < 0) throw EOFException("Pairing payload truncated")
            bOff += n
        }
        return type to body
    }

    private fun gcmEncrypt(key: ByteArray, seq: Long, plain: ByteArray): ByteArray {
        val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(seq).putInt(0).array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return cipher.doFinal(plain)
    }

    private fun gcmDecrypt(key: ByteArray, seq: Long, data: ByteArray): ByteArray {
        val nonce = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(seq).putInt(0).array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        return cipher.doFinal(data)
    }

    companion object {
        private const val TYPE_KEY_EXCHANGE = 0
        private const val TYPE_PEER_INFO = 1
        private const val PEER_INFO_SIZE = 8_192
    }
}
