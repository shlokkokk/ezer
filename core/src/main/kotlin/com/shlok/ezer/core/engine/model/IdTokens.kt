package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.chatgpt.IdClaims
import com.shlok.ezer.core.model.chatgpt.SignInException
import com.shlok.ezer.core.model.chatgpt.SignInFailure
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** Checks that an id token was really made by [issuer], for this app and for this sign-in. */
internal class IdTokens(private val line: OauthLine, private val keysUrl: HttpUrl, private val issuer: String, private val now: () -> Long) {
    suspend fun verify(token: String, clientId: String, nonce: String): IdClaims {
        val parts = token.split('.')
        if (parts.size != 3) bad("not a JWT")
        val head = jwtPart(parts[0]) ?: bad("bad header")
        if (head.str("alg") != "RS256") bad("alg ${head.str("alg").orEmpty().takeWhole(20)}")
        val signature = bytes(parts[2]) ?: bad("signature")
        val signed = "${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII)
        if (keys(head.str("kid")).none { valid(it, signed, signature) }) bad("signature")
        val claims = jwtPart(parts[1]) ?: bad("bad claims")
        check(claims, clientId, nonce)
        return IdClaims(claims.str("sub")?.ifBlank { null } ?: bad("no sub"), claims.str("email").orEmpty())
    }

    private fun check(claims: JsonObject, clientId: String, nonce: String) {
        val seconds = now() / 1_000
        val audience = when (val given = claims["aud"]) {
            is JsonArray -> given.mapNotNull { (it as? JsonPrimitive)?.content }
            is JsonPrimitive -> listOf(given.content)
            else -> emptyList()
        }
        val expires = claims.time("exp") ?: bad("no exp")
        when {
            claims.str("iss") != issuer -> bad("issuer")
            clientId !in audience -> bad("audience")
            expires < seconds - TOLERANCE_SEC -> bad("expired")
            (claims.time("nbf") ?: claims.time("iat") ?: seconds) > seconds + MAX_AHEAD_SEC -> bad("not valid yet")
            claims.str("nonce") != nonce -> bad("nonce")
        }
    }

    private fun JsonObject.time(name: String) = scalar(name)?.toDoubleOrNull()?.toLong()

    /** The published keys with this name, or all when the token names none. */
    private suspend fun keys(name: String?): List<PublicKey> {
        repeat(KEY_TRIES) {
            val root = try { line.send(keysUrl, null, emptyList()).takeIf { it.good }?.root } catch (e: ModelError) { null }
            root?.objects("keys").orEmpty().filter { it.str("kty") == "RSA" && (name == null || it.str("kid") == name) }.mapNotNull(::key).ifEmpty { null }?.let { return it }
        }
        bad("unknown key")
    }

    private fun key(from: JsonObject): PublicKey? {
        val (n, e) = listOf("n", "e").map { name -> from.str(name)?.let(::bytes)?.takeIf { it.isNotEmpty() }?.let { BigInteger(1, it) } ?: return null }
        return try { KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(n, e)) } catch (e: GeneralSecurityException) { null }
    }

    private fun valid(key: PublicKey, signed: ByteArray, signature: ByteArray): Boolean =
        try { Signature.getInstance("SHA256withRSA").run { initVerify(key); update(signed); verify(signature) } } catch (e: GeneralSecurityException) { false }

    private fun bytes(text: String): ByteArray? = try { Base64.getUrlDecoder().decode(text) } catch (e: IllegalArgumentException) { null }

    private fun bad(why: String): Nothing = throw SignInException(SignInFailure.IdToken, why)

    private companion object {
        const val TOLERANCE_SEC = 120
        const val KEY_TRIES = 2

        /** A clock that is slow by hours must not lock the user out. */
        const val MAX_AHEAD_SEC = 24 * 3_600
    }
}
