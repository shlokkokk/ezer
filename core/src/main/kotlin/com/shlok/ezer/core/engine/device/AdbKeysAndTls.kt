package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbKeyState
import com.shlok.ezer.core.device.adb.AdbKeyStore
import com.shlok.ezer.core.device.adb.AdbKeyUnreadableException
import com.shlok.ezer.core.device.adb.KeyingMaterialExporter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Provider
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/** RSA-2048 identity, self-signed X.509 certificate (`CN=Ezer`, 1970-2099), and Android ADB public key format. */
class AdbKeyIdentity(val keyPair: KeyPair, val name: String) {
    val publicKey: RSAPublicKey get() = keyPair.public as RSAPublicKey
    val certificate: X509Certificate by lazy { buildSelfSignedCert(keyPair) }
    val adbPublicKey: String by lazy { encodeAndroidPubKey(publicKey, name) }

    companion object {
        private const val ANDROID_PUBKEY_MODULUS_SIZE = 2048 / 8
        private const val ANDROID_PUBKEY_MODULUS_WORDS = ANDROID_PUBKEY_MODULUS_SIZE / 4
        private val F4 = BigInteger.valueOf(65_537L)

        fun generate(name: String): AdbKeyIdentity {
            val gen = KeyPairGenerator.getInstance("RSA")
            gen.initialize(RSAKeyGenParameterSpec(2048, F4))
            return AdbKeyIdentity(gen.generateKeyPair(), name)
        }

        fun fromPkcs8(pkcs8: ByteArray, name: String): AdbKeyIdentity {
            val priv = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
            val crt = priv as? RSAPrivateCrtKey
                ?: throw AdbKeyUnreadableException("RSA private key is not CRT")
            val pub = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(crt.modulus, crt.publicExponent))
            return AdbKeyIdentity(KeyPair(pub, priv), name)
        }

        fun encodeAndroidPubKey(pub: RSAPublicKey, name: String): String {
            val n = pub.modulus
            val r32 = BigInteger.ONE.shiftLeft(32)
            val r = BigInteger.ONE.shiftLeft(ANDROID_PUBKEY_MODULUS_SIZE * 8)
            val rr = r.multiply(r).mod(n)
            val n0inv = r32.subtract(n.modInverse(r32)).toInt()

            val buf = ByteBuffer.allocate(4 + 4 + ANDROID_PUBKEY_MODULUS_SIZE * 2 + 4)
                .order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(ANDROID_PUBKEY_MODULUS_WORDS)
            buf.putInt(n0inv)
            putLeWords(buf, n)
            putLeWords(buf, rr)
            buf.putInt(pub.publicExponent.toInt())
            val b64 = Base64.getEncoder().encodeToString(buf.array())
            return "$b64 $name"
        }

        private fun putLeWords(buf: ByteBuffer, value: BigInteger) {
            var v = value
            val mask = BigInteger.valueOf(0xFFFF_FFFFL)
            repeat(ANDROID_PUBKEY_MODULUS_WORDS) {
                buf.putInt(v.and(mask).toInt())
                v = v.shiftRight(32)
            }
        }

        private fun buildSelfSignedCert(kp: KeyPair): X509Certificate {
            val spki = kp.public.encoded
            val serial = Der.integer(BigInteger.ONE)
            val sigAlg = Der.seq(Der.oid(1, 2, 840, 113549, 1, 1, 11), Der.nullVal())
            val issuer = Der.seq(Der.set(Der.seq(Der.oid(2, 5, 4, 3), Der.utf8("Ezer"))))
            val validity = Der.seq(Der.utcTime("700101000000Z"), Der.genTime("20991231235959Z"))
            val tbs = Der.seq(
                Der.explicit(0, Der.integer(BigInteger.valueOf(2))),
                serial, sigAlg, issuer, validity, issuer, spki,
            )
            val signer = Signature.getInstance("SHA256withRSA")
            signer.initSign(kp.private)
            signer.update(tbs)
            val certDer = Der.seq(tbs, sigAlg, Der.bitString(signer.sign()))
            val cf = CertificateFactory.getInstance("X.509")
            return cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        }
    }
}

private object Der {
    fun seq(vararg items: ByteArray): ByteArray = tlv(0x30, concat(*items))
    fun set(vararg items: ByteArray): ByteArray = tlv(0x31, concat(*items))
    fun explicit(tag: Int, item: ByteArray): ByteArray = tlv(0xA0 or tag, item)
    fun nullVal(): ByteArray = byteArrayOf(0x05, 0x00)
    fun integer(v: BigInteger): ByteArray = tlv(0x02, v.toByteArray())
    fun utf8(s: String): ByteArray = tlv(0x0C, s.toByteArray(StandardCharsets.UTF_8))
    fun utcTime(s: String): ByteArray = tlv(0x17, s.toByteArray(StandardCharsets.US_ASCII))
    fun genTime(s: String): ByteArray = tlv(0x18, s.toByteArray(StandardCharsets.US_ASCII))
    fun bitString(bytes: ByteArray): ByteArray = tlv(0x03, byteArrayOf(0) + bytes)

    fun oid(vararg arcs: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val stack = ArrayList<Int>()
            stack += v and 0x7F
            v = v ushr 7
            while (v > 0) {
                stack += (v and 0x7F) or 0x80
                v = v ushr 7
            }
            for (j in stack.lastIndex downTo 0) out.write(stack[j])
        }
        return tlv(0x06, out.toByteArray())
    }

    private fun tlv(tag: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = body.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> { out.write(0x81); out.write(len) }
            len < 65_536 -> { out.write(0x82); out.write(len ushr 8); out.write(len and 0xFF) }
            else -> { out.write(0x83); out.write(len ushr 16); out.write((len ushr 8) and 0xFF); out.write(len and 0xFF) }
        }
        out.write(body)
        return out.toByteArray()
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach(out::write)
        return out.toByteArray()
    }
}

/** Encrypted key file: 1 byte IV length + IV + AES-GCM (128-bit tag) of PKCS#8 private key. */
class WrappedAdbKeyStore(
    private val file: File,
    private val wrappingKey: () -> SecretKey,
) : AdbKeyStore {
    override fun read(): ByteArray? {
        if (!file.exists()) return null
        val bytes = file.readBytes()
        if (bytes.size < 2) throw AdbKeyUnreadableException("Wrapped key file too short")
        val ivLen = bytes[0].toInt() and 0xFF
        if (ivLen <= 0 || bytes.size <= 1 + ivLen) throw AdbKeyUnreadableException("Invalid IV length")
        val iv = bytes.copyOfRange(1, 1 + ivLen)
        val cipherText = bytes.copyOfRange(1 + ivLen, bytes.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, iv))
            cipher.doFinal(cipherText)
        } catch (t: Throwable) {
            throw AdbKeyUnreadableException("Cannot unwrap ADB key", t)
        }
    }

    override fun write(pkcs8: ByteArray) {
        file.parentFile?.mkdirs()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val iv = cipher.iv
        val enc = cipher.doFinal(pkcs8)
        val out = ByteArray(1 + iv.size + enc.size)
        out[0] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(enc, 0, out, 1 + iv.size, enc.size)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(out)
        if (!tmp.renameTo(file)) {
            file.writeBytes(out)
            tmp.delete()
        }
    }

    override fun clear() {
        file.delete()
    }
}

/** Thread-safe source for loading, generating, and forgetting the ADB identity. */
class AdbIdentityManager(
    private val store: AdbKeyStore,
    private val name: () -> String,
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
) {
    private val lock = Any()
    private var cached: AdbKeyIdentity? = null
    @Volatile var state: AdbKeyState = AdbKeyState.NotLoaded
        private set
    @Volatile var problem: String? = null
        private set

    fun forConnect(): AdbKeyIdentity = synchronized(lock) {
        cached?.let { return it }
        val raw = try {
            store.read()
        } catch (e: AdbKeyUnreadableException) {
            state = AdbKeyState.Unreadable; problem = e.message; log("ADB key unreadable", e); throw e
        } catch (t: Throwable) {
            state = AdbKeyState.Unreadable; problem = t.message; log("ADB key store failed", t)
            throw AdbKeyUnreadableException("Cannot read ADB key", t)
        } ?: throw AdbKeyUnreadableException("No ADB key stored")
        val id = try {
            AdbKeyIdentity.fromPkcs8(raw, name())
        } catch (t: Throwable) {
            state = AdbKeyState.Unreadable; problem = t.message
            throw AdbKeyUnreadableException("Corrupt ADB key", t)
        }
        cached = id; state = AdbKeyState.Loaded; problem = null
        id
    }

    fun forPairing(): AdbKeyIdentity = synchronized(lock) {
        cached?.let { return it }
        runCatching { forConnect() }.getOrNull()?.let { return it }
        val generated = AdbKeyIdentity.generate(name())
        store.write(generated.keyPair.private.encoded)
        cached = generated; state = AdbKeyState.Created; problem = null
        generated
    }

    fun forget() = synchronized(lock) {
        cached = null; state = AdbKeyState.NotLoaded; problem = null
        runCatching { store.clear() }.onFailure { log("Cannot clear ADB key", it) }
    }
}

/** TLS 1.3 wrapper with client certificate and keying material export (`adb-label\u0000`). */
class AdbTlsSocket(
    val identity: AdbKeyIdentity,
    private val exporter: KeyingMaterialExporter,
    private val provider: Provider? = null,
) {
    val context: SSLContext by lazy {
        val ctx = if (provider != null) SSLContext.getInstance("TLSv1.3", provider) else SSLContext.getInstance("TLSv1.3")
        val km = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = arrayOf("ezer")
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: Socket?) = "ezer"
            override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = null
            override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: Socket?) = null
            override fun getCertificateChain(alias: String?) = if (alias == "ezer") arrayOf(identity.certificate) else null
            override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == "ezer") identity.keyPair.private else null
        }
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        ctx.init(arrayOf<KeyManager>(km), arrayOf<TrustManager>(tm), SecureRandom())
        ctx
    }

    fun connect(target: InetSocketAddress, timeoutMs: Int): SSLSocket {
        val plain = Socket()
        plain.connect(target, timeoutMs)
        plain.soTimeout = timeoutMs
        return wrap(plain, target, client = true)
    }

    fun wrap(plain: Socket, target: InetSocketAddress, client: Boolean): SSLSocket {
        val ssl = context.socketFactory.createSocket(plain, target.hostString, target.port, true) as SSLSocket
        ssl.useClientMode = client
        ssl.enabledProtocols = arrayOf("TLSv1.3")
        ssl.startHandshake()
        return ssl
    }

    fun exportKeyingMaterial(socket: SSLSocket, label: String, length: Int): ByteArray =
        exporter.export(socket, label, length)
}
