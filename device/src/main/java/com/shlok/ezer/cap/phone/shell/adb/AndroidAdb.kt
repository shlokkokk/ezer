package com.shlok.ezer.cap.phone.shell.adb

import com.shlok.ezer.diag.EzerLog
import android.content.Context
import android.net.ssl.SSLSockets
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.shlok.ezer.core.engine.device.AdbKeyIdentity
import com.shlok.ezer.core.engine.device.AdbIdentityManager
import com.shlok.ezer.core.device.adb.AdbKeyStore
import com.shlok.ezer.core.engine.device.AdbTlsSocket
import com.shlok.ezer.core.device.adb.KeyingMaterialExporter
import com.shlok.ezer.core.engine.device.WrappedAdbKeyStore
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.net.ssl.SSLException

object AndroidAdb {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val WRAP_ALIAS = "ezer_adb_key_wrap"
    private const val TAG = "EzerAdbKey"

    val exporter = KeyingMaterialExporter { socket, label, length ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) throw SSLException("keying material export needs Android 12")
        SSLSockets.exportKeyingMaterial(socket, label, ByteArray(0), length) ?: throw SSLException("keying material export failed")
    }

    @Volatile private var source: AdbIdentityManager? = null

    
    fun identities(context: Context): AdbIdentityManager = source ?: synchronized(this) {
        source ?: AdbIdentityManager(keyStore(context), { "ezer@${Build.MODEL}" }, { msg, e -> EzerLog.w(TAG, msg, e) }).also { source = it }
    }

    
    fun identity(context: Context): AdbKeyIdentity = identities(context).forConnect()

    
    fun pairingIdentity(context: Context): AdbKeyIdentity = identities(context).forPairing()

    fun tls(identity: AdbKeyIdentity) = AdbTlsSocket(identity, exporter)

    
    fun forget(context: Context) = identities(context).forget()

    
    private fun keyStore(context: Context): AdbKeyStore {
        val file = WrappedAdbKeyStore(File(context.applicationContext.noBackupFilesDir, "adb/adbkey.bin")) { wrappingKey() }
        return object : AdbKeyStore by file {
            override fun clear() {
                file.clear()
                runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(WRAP_ALIAS) }
            }
        }
    }

    private fun wrappingKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
