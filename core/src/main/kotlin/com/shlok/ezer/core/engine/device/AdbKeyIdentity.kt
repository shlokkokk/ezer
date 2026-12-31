package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbKeyUnreadableException
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** The key the phone knows us by. The user confirmed it once, so its forms must never change. */
class AdbKeyIdentity(val keyPair: KeyPair, val name: String) {
    val publicKey: RSAPublicKey get() = keyPair.public as RSAPublicKey
    val certificate: X509Certificate by lazy { AdbCertificate.selfSigned(keyPair) }

    /** Android's own form of a public key: base64 of its struct, a space, the name. A space in the name would end it early. */
    val adbPublicKey: String by lazy { "${Base64.getEncoder().encodeToString(struct())} ${name.replace(SPACES, "_")}" }

    /** The answer to an adb token. The 20 bytes stand in for a SHA-1 digest and are not hashed again. */
    fun signToken(token: ByteArray): ByteArray = Signature.getInstance("NONEwithRSA").run {
        initSign(keyPair.private)
        update(SHA1_DIGEST_INFO + token)
        sign()
    }

    /** `RSAPublicKey` of Android: words, -1/n mod 2^32, n, R^2 mod n, e. All little endian, R is 2^2048. */
    private fun struct(): ByteArray {
        val n = publicKey.modulus
        val word = BigInteger.ONE.shiftLeft(32)
        val out = ByteBuffer.allocate(3 * Int.SIZE_BYTES + 2 * MODULUS_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(MODULUS_BYTES / Int.SIZE_BYTES)
        out.putInt(n.modInverse(word).negate().toInt())
        out.put(littleEndian(n))
        out.put(littleEndian(BigInteger.ONE.shiftLeft(2 * BITS).mod(n)))
        out.putInt(publicKey.publicExponent.toInt())
        return out.array()
    }

    private fun littleEndian(number: BigInteger): ByteArray =
        ByteArray(MODULUS_BYTES) { number.shiftRight(8 * it).toByte() }

    companion object {
        private val SPACES = Regex("\\s+")
        private const val BITS = 2_048
        private const val MODULUS_BYTES = BITS / 8
        private val SHA1_DIGEST_INFO = intArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)
            .map { it.toByte() }.toByteArray()

        fun generate(name: String): AdbKeyIdentity {
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(RSAKeyGenParameterSpec(BITS, RSAKeyGenParameterSpec.F4))
            return AdbKeyIdentity(generator.generateKeyPair(), name)
        }

        fun fromPkcs8(pkcs8: ByteArray, name: String): AdbKeyIdentity {
            val rsa = KeyFactory.getInstance("RSA")
            val secret = try {
                rsa.generatePrivate(PKCS8EncodedKeySpec(pkcs8)) as RSAPrivateKey
            } catch (e: Exception) {
                throw AdbKeyUnreadableException("the stored bytes are no RSA key", e)
            }
            if (secret.modulus.bitLength() != BITS) throw AdbKeyUnreadableException("the stored key is not made for adb")
            val told = (secret as? RSAPrivateCrtKey)?.publicExponent?.takeIf { it.signum() > 0 }
            val public = rsa.generatePublic(RSAPublicKeySpec(secret.modulus, told ?: RSAKeyGenParameterSpec.F4))
            // Some phones hand back the key without its public half. All our keys use F4, and a signature proves it.
            if (told == null && !fit(secret, public)) throw AdbKeyUnreadableException("the public half of the stored key is lost")
            return AdbKeyIdentity(KeyPair(public, secret), name)
        }

        private fun fit(secret: PrivateKey, public: PublicKey): Boolean = try {
            val proof = Signature.getInstance("SHA256withRSA")
            proof.initSign(secret)
            proof.update(SHA1_DIGEST_INFO)
            val signed = proof.sign()
            proof.initVerify(public)
            proof.update(SHA1_DIGEST_INFO)
            proof.verify(signed)
        } catch (_: GeneralSecurityException) {
            false
        }
    }
}

/** The certificate for TLS, `CN=Ezer`, valid from 1970 to 2099. Android looks only at the key in it. */
private object AdbCertificate {
    private const val INTEGER = 0x02
    private const val BITS = 0x03
    private const val UTF8 = 0x0c
    private const val UTC_TIME = 0x17
    private const val LONG_TIME = 0x18
    private const val SEQUENCE = 0x30
    private const val SET = 0x31
    private const val VERSION = 0xa0

    // Object ids and NULL never change, so they stand here as encoded.
    private val SHA256_WITH_RSA = byteArrayOf(0x06, 0x09, 0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x0b, 0x05, 0x00)
    private val COMMON_NAME = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)

    fun selfSigned(pair: KeyPair): X509Certificate {
        val algorithm = der(SEQUENCE, SHA256_WITH_RSA)
        val ezer = der(SEQUENCE, der(SET, der(SEQUENCE, COMMON_NAME, der(UTF8, "Ezer".toByteArray()))))
        val years = der(SEQUENCE, der(UTC_TIME, "700101000000Z".toByteArray()), der(LONG_TIME, "20991231235959Z".toByteArray()))
        val body = der(
            SEQUENCE,
            der(VERSION, der(INTEGER, byteArrayOf(2))), der(INTEGER, byteArrayOf(1)),
            algorithm, ezer, years, ezer, pair.public.encoded,
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(pair.private)
            update(body)
            sign()
        }
        val whole = der(SEQUENCE, body, algorithm, der(BITS, byteArrayOf(0), signature))
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(whole)) as X509Certificate
    }

    private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
        val content = parts.fold(ByteArray(0), ByteArray::plus)
        val size = BigInteger.valueOf(content.size.toLong()).toByteArray().dropWhile { it.toInt() == 0 }.toByteArray()
        val length = if (content.size < 0x80) byteArrayOf(content.size.toByte()) else byteArrayOf((0x80 or size.size).toByte()) + size
        return byteArrayOf(tag.toByte()) + length + content
    }
}
