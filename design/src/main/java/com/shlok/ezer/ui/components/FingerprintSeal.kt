package com.shlok.ezer.ui.components

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import com.shlok.ezer.diag.EzerLog
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** A key that Android breaks when a finger or face is added. It protects nothing, it only tells that this happened. */
internal class FingerprintSeal {
    private val store by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    fun changed(): Boolean = try {
        val key = store.getKey(ALIAS, null) as? SecretKey
        if (key != null) Cipher.getInstance("AES/GCM/NoPadding").init(Cipher.ENCRYPT_MODE, key)
        false
    } catch (e: KeyPermanentlyInvalidatedException) {
        EzerLog.i(TAG, "fingerprints changed")
        true
    } catch (e: Exception) {
        EzerLog.w(TAG, "cannot tell whether fingerprints changed", e)
        false
    }

    /** After a check. Without any finger or face there is nothing to watch, and Android makes no key. */
    fun renew() {
        runCatching {
            if (store.containsAlias(ALIAS) && !changed()) return
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true)
                        .apply { if (Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG) }
                        .build(),
                )
            }.generateKey()
        }.onFailure { EzerLog.i(TAG, "no key to watch the fingerprints: ${it.javaClass.simpleName}") }
    }

    private companion object {
        const val TAG = "FingerprintSeal"
        const val ALIAS = "ezer-owner-check"
    }
}
