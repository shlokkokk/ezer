package com.shlok.ezer.core.engine.model

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Proof that the one who gets the code is the one who asked for it (RFC 7636). */
object Pkce {
    private val random = SecureRandom()

    fun verifier(bytes: Int = 32): String = random.text(bytes)

    fun challenge(verifier: String): String = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun state(): String = random.text(24)
}

/** So many bytes by chance, as text that fits into an address. */
internal fun SecureRandom.text(bytes: Int): String = base64Url(ByteArray(bytes).also(::nextBytes))

internal fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
