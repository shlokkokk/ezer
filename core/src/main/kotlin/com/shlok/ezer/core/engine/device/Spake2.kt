package com.shlok.ezer.core.engine.device

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** The curve edwards25519 as far as pairing needs it. Points are kept as X, Y, Z, T with x = X/Z, y = Y/Z, xy = T/Z. */
internal object Edwards25519 {
    private val ONE = BigInteger.ONE
    private val TWO = BigInteger.valueOf(2)
    val P: BigInteger = ONE.shiftLeft(255) - BigInteger.valueOf(19)
    /** The order of the base point. */
    val L: BigInteger = ONE.shiftLeft(252) + BigInteger("27742317777372353535851937790883648493")
    private val D = (BigInteger.valueOf(-121_665) * BigInteger.valueOf(121_666).modInverse(P)).mod(P)
    private val ROOT_OF_MINUS_ONE = TWO.modPow((P - ONE).shiftRight(2), P)
    private val ZERO_POINT = Point(BigInteger.ZERO, ONE, ONE, BigInteger.ZERO)
    val BASE: Point = checkNotNull(decode(ByteArray(32) { if (it == 0) 0x58 else 0x66 }))

    class Point(private val x: BigInteger, private val y: BigInteger, private val z: BigInteger, private val t: BigInteger) {
        operator fun plus(o: Point): Point {
            val a = (y - x) * (o.y - o.x) % P
            val b = (y + x) * (o.y + o.x) % P
            val c = TWO * D * t % P * o.t % P
            val d = TWO * z * o.z % P
            val (e, f, g, h) = listOf(b - a, d - c, d + c, b + a)
            return Point((e * f).mod(P), (g * h).mod(P), (f * g).mod(P), (e * h).mod(P))
        }

        operator fun unaryMinus(): Point = Point((-x).mod(P), y, z, (-t).mod(P))

        /**
         * [n] is used as it is. Reducing it by the order of the base point is wrong for a point with a part of small
         * order, and the two fixed points of the protocol may have one.
         */
        operator fun times(n: BigInteger): Point {
            var sum = ZERO_POINT
            for (bit in n.bitLength() - 1 downTo 0) {
                sum += sum
                if (n.testBit(bit)) sum += this
            }
            return sum
        }

        /** The y coordinate, little endian, with the lowest bit of x on top. */
        fun encode(): ByteArray {
            val toAffine = z.modInverse(P)
            val sign = if ((x * toAffine).mod(P).testBit(0)) ONE.shiftLeft(255) else BigInteger.ZERO
            val all = (y * toAffine).mod(P) + sign
            return ByteArray(32) { all.shiftRight(8 * it).toByte() }
        }
    }

    /** Null when these bytes are no point of the curve. */
    fun decode(bytes: ByteArray): Point? {
        if (bytes.size != 32) return null
        val all = littleEndian(bytes)
        val odd = all.testBit(255)
        val y = all.clearBit(255)
        if (y >= P) return null
        val yy = y * y % P
        val square = ((yy - ONE) * (D * yy + ONE).modInverse(P)).mod(P)
        var x = square.modPow((P + BigInteger.valueOf(3)).shiftRight(3), P)
        if (x * x % P != square) x = x * ROOT_OF_MINUS_ONE % P
        if (x * x % P != square || x.signum() == 0 && odd) return null
        if (x.testBit(0) != odd) x = P - x
        return Point(x, y, ONE, x * y % P)
    }

    fun littleEndian(bytes: ByteArray): BigInteger = BigInteger(1, bytes.reversedArray())
}

/**
 * SPAKE2 the way BoringSSL does it, which is not the way of RFC 9382: other fixed points, scalars that are multiples of
 * eight, and the whole password hash in the transcript. Android's adb speaks this one only.
 */
internal class Spake2(private val client: Boolean, password: ByteArray, secret: ByteArray) {
    private val passwordHash = sha512(password)
    private val scalar = passwordScalar(passwordHash)
    private val exponent = Edwards25519.littleEndian(secret).mod(Edwards25519.L).shiftLeft(3)

    /** What the other side gets. */
    val message: ByteArray = (Edwards25519.BASE * exponent + (if (client) M else N) * scalar).encode()

    /** The 64 byte key, or null when [theirs] is no point of the curve. Both sides get the same one if the passwords match. */
    fun key(theirs: ByteArray): ByteArray? {
        val point = Edwards25519.decode(theirs) ?: return null
        val shared = (point + -((if (client) N else M) * scalar)) * exponent
        val transcript = MessageDigest.getInstance("SHA-512")
        val messages = if (client) listOf(message, theirs) else listOf(theirs, message)
        for (part in listOf(CLIENT_NAME, SERVER_NAME) + messages + shared.encode() + passwordHash) {
            transcript.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(part.size.toLong()).array())
            transcript.update(part)
        }
        return transcript.digest()
    }

    companion object {
        val M: Edwards25519.Point = fixedPoint("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e")
        val N: Edwards25519.Point = fixedPoint("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778")
        private val CLIENT_NAME = "adb pair client\u0000".toByteArray()
        private val SERVER_NAME = "adb pair server\u0000".toByteArray()

        /** Multiples of the order are added until the number divides by eight. */
        fun passwordScalar(hash: ByteArray): BigInteger {
            var n = Edwards25519.littleEndian(hash).mod(Edwards25519.L)
            for (bit in 0..2) if (n.testBit(bit)) n += Edwards25519.L.shiftLeft(bit)
            return n
        }

        private fun fixedPoint(hex: String) =
            checkNotNull(Edwards25519.decode(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()))

        private fun sha512(bytes: ByteArray) = MessageDigest.getInstance("SHA-512").digest(bytes)
    }
}

/** RFC 5869 with SHA-256. */
internal fun hkdfSha256(secret: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
    fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, algorithm))
        doFinal(data)
    }
    val inner = hmac(if (salt.isEmpty()) ByteArray(32) else salt, secret)
    var block = ByteArray(0)
    var all = ByteArray(0)
    for (i in 1..(length + 31) / 32) {
        block = hmac(inner, block + info + i.toByte())
        all += block
    }
    return all.copyOf(length)
}
