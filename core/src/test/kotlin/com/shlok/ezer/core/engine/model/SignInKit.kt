package com.shlok.ezer.core.engine.model

import java.net.Socket
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

/** Makes id tokens as the sign-in service would. */
internal object Issuer {
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
    private fun text(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    val keys: String = (pair.public as RSAPublicKey).let { """{"keys":[{"kty":"RSA","kid":"k1","n":"${text(it.modulus.toByteArray())}","e":"${text(it.publicExponent.toByteArray())}"}]}""" }

    fun token(claims: String, head: String = """{"alg":"RS256","kid":"k1"}"""): String {
        val body = text(head.toByteArray()) + "." + text(claims.toByteArray())
        return body + "." + text(Signature.getInstance("SHA256withRSA").run { initSign(pair.private); update(body.toByteArray()); sign() })
    }
}

/** What a browser gets that asks for [path] here. */
internal fun browse(port: Int, path: String): String = talk(port, "GET $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n")

internal fun talk(port: Int, text: String): String = Socket("127.0.0.1", port).use { socket ->
    socket.soTimeout = 9_000
    socket.getOutputStream().apply { write(text.toByteArray()); flush() }
    runCatching { socket.getInputStream().readBytes().decodeToString() }.getOrDefault("")
}
