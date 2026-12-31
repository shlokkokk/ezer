package com.shlok.ezer.core.engine.device

import com.shlok.ezer.core.device.adb.AdbKeyState
import com.shlok.ezer.core.device.adb.AdbKeyStore
import com.shlok.ezer.core.device.adb.AdbKeyUnreadableException
import com.shlok.ezer.core.device.adb.KeyingMaterialExporter
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.Principal
import java.security.PrivateKey
import java.security.Provider
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/** The key file: length of the IV, the IV, then the private key sealed with a key from Android's keystore. */
class WrappedAdbKeyStore(private val file: File, private val wrappingKey: () -> SecretKey) : AdbKeyStore {
    override fun read(): ByteArray? {
        if (!file.exists()) return null
        return try {
            val bytes = file.readBytes()
            val sealedAt = 1 + (bytes[0].toInt() and 0xff)
            cipher(Cipher.DECRYPT_MODE, GCMParameterSpec(TAG_BITS, bytes, 1, sealedAt - 1)).doFinal(bytes, sealedAt, bytes.size - sealedAt)
        } catch (e: Exception) {
            throw AdbKeyUnreadableException("the adb key file cannot be opened", e)
        }
    }

    /** All or nothing: half a key file would cost the user a new pairing. */
    override fun write(pkcs8: ByteArray) {
        val cipher = cipher(Cipher.ENCRYPT_MODE, null)
        val folder = file.absoluteFile.parentFile
        folder?.mkdirs()
        val fresh = File(folder, "${file.name}.tmp")
        try {
            fresh.writeBytes(byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + cipher.doFinal(pkcs8))
            Files.move(fresh.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            fresh.delete()
        }
    }

    override fun clear() {
        Files.deleteIfExists(file.toPath())
    }

    private fun cipher(mode: Int, iv: GCMParameterSpec?): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, wrappingKey(), iv) }

    private companion object {
        const val TAG_BITS = 128
    }
}

/**
 * Hands out the one adb key. A key that is there but cannot be read is replaced by a pairing only, because a new one costs
 * every permission the old one had.
 */
class AdbIdentityManager(
    private val store: AdbKeyStore,
    private val name: () -> String,
    private val log: (String, Throwable?) -> Unit = { _, _ -> },
    private val secondLookMs: Long = 250L,
) {
    private var known: AdbKeyIdentity? = null

    @Volatile var state: AdbKeyState = AdbKeyState.NotLoaded
        private set

    @Volatile var problem: String? = null
        private set

    @Synchronized
    fun forConnect(): AdbKeyIdentity = known ?: load() ?: create()

    @Synchronized
    fun forPairing(): AdbKeyIdentity {
        known?.let { return it }
        try {
            load()?.let { return it }
        } catch (_: AdbKeyUnreadableException) {
            // The keystore sometimes fails for a moment. The key may be fine, so look once more before it is replaced.
            Thread.sleep(secondLookMs)
            try {
                load()?.let { return it }
            } catch (e: AdbKeyUnreadableException) {
                log("The adb key stays unreadable and is replaced", e)
            }
        }
        return create()
    }

    @Synchronized
    fun forget() {
        known = null
        state = AdbKeyState.NotLoaded
        problem = null
        store.clear()
    }

    private fun create(): AdbKeyIdentity {
        val fresh = AdbKeyIdentity.generate(name())
        store.write(fresh.keyPair.private.encoded)
        return keep(fresh, AdbKeyState.Created)
    }

    /** Null when no key was ever made. */
    private fun load(): AdbKeyIdentity? = try {
        store.read()?.let { keep(AdbKeyIdentity.fromPkcs8(it, name()), AdbKeyState.Loaded) }
    } catch (e: Exception) {
        state = AdbKeyState.Unreadable
        problem = (e.cause ?: e).let { "${it.javaClass.simpleName}: ${it.message}" }
        log("The adb key cannot be read", e)
        throw e as? AdbKeyUnreadableException ?: AdbKeyUnreadableException("the adb key cannot be read", e)
    }

    private fun keep(identity: AdbKeyIdentity, now: AdbKeyState): AdbKeyIdentity {
        known = identity
        state = now
        problem = null
        return identity
    }
}

/**
 * TLS 1.3 with our certificate. Both sides accept every certificate on purpose: adb proves itself by the pairing code,
 * later by knowing our key, and only addresses of this phone are ever called.
 */
class AdbTlsSocket(
    val identity: AdbKeyIdentity,
    private val exporter: KeyingMaterialExporter,
    private val provider: Provider? = null,
) {
    val context: SSLContext by lazy {
        val tls = if (provider == null) SSLContext.getInstance(PROTOCOL) else SSLContext.getInstance(PROTOCOL, provider)
        tls.apply { init(arrayOf(OurKey(identity)), arrayOf(AnyPeer), null) }
    }

    fun connect(target: InetSocketAddress, timeoutMs: Int): SSLSocket {
        val plain = Socket()
        try {
            plain.connect(target, timeoutMs)
            plain.soTimeout = timeoutMs
            plain.tcpNoDelay = true
        } catch (e: Exception) {
            runCatching { plain.close() }
            throw e
        }
        return wrap(plain, target, client = true)
    }

    /** Closes [plain] when no secure connection comes of it. */
    fun wrap(plain: Socket, target: InetSocketAddress, client: Boolean): SSLSocket = try {
        (context.socketFactory.createSocket(plain, target.hostString, target.port, true) as SSLSocket).apply {
            useClientMode = client
            enabledProtocols = arrayOf(PROTOCOL)
            if (!client) needClientAuth = true
            startHandshake()
        }
    } catch (e: Exception) {
        runCatching { plain.close() }
        throw e
    }

    fun exportKeyingMaterial(socket: SSLSocket, label: String, length: Int): ByteArray = exporter.export(socket, label, length)

    private companion object {
        const val PROTOCOL = "TLSv1.3"
    }
}

/** One key for every question: the lists of wanted key types and issuers that Android sends do not matter to it. */
private class OurKey(private val identity: AdbKeyIdentity) : X509ExtendedKeyManager() {
    override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(identity.certificate)
    override fun getPrivateKey(alias: String?): PrivateKey = identity.keyPair.private
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(ALIAS)
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(ALIAS)
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = rsaOnly(keyType)
    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?) = rsaOnly(keyType)

    private fun rsaOnly(keyType: String?) = ALIAS.takeIf { keyType == null || keyType.startsWith("RSA") }

    private companion object {
        const val ALIAS = "ezer"
    }
}

private object AnyPeer : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
