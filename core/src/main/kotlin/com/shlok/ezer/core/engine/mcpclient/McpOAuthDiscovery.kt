package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.mcpclient.McpOAuth.Companion.filled
import com.shlok.ezer.core.engine.mcpclient.McpOAuth.Companion.objectOf
import com.shlok.ezer.core.engine.mcpclient.McpOAuth.Companion.safe
import com.shlok.ezer.core.engine.net.awaitBody
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** Finds out where to sign in for a server. */
internal class McpOAuthDiscovery(private val client: OkHttpClient) {
    suspend fun find(server: HttpUrl): McpOAuthServer {
        val about = aboutServer(server)
        val login = (about?.get("authorization_servers") as? JsonArray)?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.content?.toHttpUrlOrNull() }
        val found = aboutLogin(safe(login ?: server.at("")))
        val own = about?.filled("resource")?.toHttpUrlOrNull()
        return McpOAuthServer(
            authorizationEndpoint = found.address("authorization_endpoint") ?: throw McpOAuthException("oauth_authorization_endpoint_missing"),
            tokenEndpoint = found.address("token_endpoint") ?: throw McpOAuthException("oauth_token_endpoint_missing"),
            registrationEndpoint = found.address("registration_endpoint"),
            // A server that names somebody else's address would get a token that opens doors there.
            resource = own?.takeIf { it.scheme == server.scheme && it.host == server.host && it.port == server.port } ?: server,
            scope = (about?.get("scopes_supported") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.joinToString(" ")?.ifBlank { null },
        )
    }

    private suspend fun aboutServer(server: HttpUrl): JsonObject? {
        val path = server.encodedPath.takeIf { it != "/" }.orEmpty()
        for (place in listOf("", path).distinct()) {
            document(server.at("/.well-known/oauth-protected-resource$place"))?.let { return it }
        }
        return named(server)?.let { document(it) }
    }

    /** A server that wants a login tells in its refusal where to read about it. */
    private suspend fun named(server: HttpUrl): HttpUrl? = get(server, "application/json, text/event-stream") { response ->
        if (response.code != 401) return@get null
        response.headers("WWW-Authenticate").firstNotNullOfOrNull { METADATA.find(it) }
            ?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.toHttpUrlOrNull()
    }

    private suspend fun aboutLogin(login: HttpUrl): JsonObject {
        val path = login.encodedPath.trimEnd('/')
        val places = listOf("/.well-known/oauth-authorization-server$path", "/.well-known/openid-configuration$path", "$path/.well-known/openid-configuration")
        val found = places.distinct().firstWith { document(login.at(it)) }
        return found ?: throw McpOAuthException("oauth_server_metadata_missing")
    }

    /** The first complete document. An incomplete one is kept for the case that there is no better one. */
    private suspend fun List<String>.firstWith(read: suspend (String) -> JsonObject?): JsonObject? {
        var incomplete: JsonObject? = null
        for (place in this) {
            val found = read(place) ?: continue
            if (found.filled("authorization_endpoint") != null && found.filled("token_endpoint") != null) return found
            incomplete = incomplete ?: found
        }
        return incomplete
    }

    private suspend fun document(at: HttpUrl): JsonObject? = get(safe(at), "application/json") { response ->
        if (response.isSuccessful) response.body?.byteStream()?.readAtMost(McpOAuth.MAX_LOGIN_BYTES)?.let(::objectOf) else null
    }

    /** An address that does not answer is one without a document. */
    private suspend fun <T> get(at: HttpUrl, accept: String, read: (Response) -> T?): T? = try {
        client.newCall(Request.Builder().url(at).header("Accept", accept).build()).awaitBody(McpOAuth.TIMEOUT_SEC, read)
    } catch (e: IOException) {
        null
    }

    private fun JsonObject.address(key: String): HttpUrl? = filled(key)?.toHttpUrlOrNull()?.let(::safe)

    private fun HttpUrl.at(path: String): HttpUrl = newBuilder().encodedPath("/").encodedPath(path.ifEmpty { "/" }).query(null).fragment(null).build()

    private companion object {
        val METADATA = Regex("resource_metadata\\s*=\\s*(?:\"([^\"]*)\"|([^\\s,]+))", RegexOption.IGNORE_CASE)
    }
}
