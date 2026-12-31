package com.shlok.ezer.walk

import android.app.Application
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGenerator
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowApplication
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The key store of Android, kept in memory: a computer has none. */
internal object FakeKeys {
    val all = ConcurrentHashMap<String, Key>()

    fun install() {
        if (Security.getProvider("AndroidKeyStore") == null) Security.addProvider(KeyProvider())
    }
}

internal class KeyProvider : Provider("AndroidKeyStore", 1.0, "in memory, for tests") {
    init {
        put("KeyStore.AndroidKeyStore", Store::class.java.name)
        put("KeyGenerator.AES", Maker::class.java.name)
    }

    class Maker : KeyGeneratorSpi() {
        private lateinit var alias: String
        private val real = KeyGenerator.getInstance("AES", "SunJCE")
        override fun engineInit(random: SecureRandom?) = Unit
        override fun engineInit(size: Int, random: SecureRandom?) = real.init(size)
        override fun engineInit(params: AlgorithmParameterSpec, random: SecureRandom?) {
            params as KeyGenParameterSpec
            alias = params.keystoreAlias
            real.init(params.keySize.takeIf { it > 0 } ?: 256)
        }
        override fun engineGenerateKey(): SecretKey = real.generateKey().also { FakeKeys.all[alias] = it }
    }

    class Store : KeyStoreSpi() {
        override fun engineGetKey(alias: String, password: CharArray?): Key? = FakeKeys.all[alias]
        override fun engineGetCertificateChain(alias: String): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String): Certificate? = null
        override fun engineGetCreationDate(alias: String): Date? = null
        override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<out Certificate>?) { FakeKeys.all[alias] = key }
        override fun engineSetKeyEntry(alias: String, key: ByteArray, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String, cert: Certificate?) = Unit
        override fun engineDeleteEntry(alias: String) { FakeKeys.all.remove(alias) }
        override fun engineAliases() = Collections.enumeration(FakeKeys.all.keys)
        override fun engineContainsAlias(alias: String) = FakeKeys.all.containsKey(alias)
        override fun engineSize() = FakeKeys.all.size
        override fun engineIsKeyEntry(alias: String) = FakeKeys.all.containsKey(alias)
        override fun engineIsCertificateEntry(alias: String) = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    }
}

/** The app as a phone starts it: with a key store and a folder for its native programs. Nothing in that folder can run here. */
@Implements(Application::class)
internal class PhoneLikeApplication : ShadowApplication() {
    @RealObject private lateinit var real: Application

    @Implementation
    fun attach(base: Context) {
        FakeKeys.install()
        base.applicationInfo.let { if (it.nativeLibraryDir == null) it.nativeLibraryDir = it.dataDir + "/lib" }
        Shadow.directlyOn<Any, Application>(real, Application::class.java, "attach", ClassParameter.from(Context::class.java, base))
    }
}
