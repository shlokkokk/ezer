package com.shlok.ezer.core.engine.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class OAuthClientInfo(
    val id: String,
    val name: String,
    val host: String,
    val approvedAt: Long,
    val lastUsedAt: Long?,
)

class RemoteOAuth(
    private val issuer: () -> String?,
    private val resourcePath: String,
    private val load: () -> String? = { null },
    private val save: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxFailures: Int = 5,
    private val lockMs: Long = 60_000L,
    private val random: SecureRandom = SecureRandom(),
) {
    data class ClientRef(val id: String, val name: String)

    @Serializable
    internal data class Client(
        val id: String,
        val name: String,
        val redirects: List<String>,
        val createdAt: Long,
        val approvedAt: Long? = null,
        val lastUsedAt: Long? = null,
        val accessHash: String? = null,
        val accessExpires: Long = 0L,
        val refreshHash: String? = null,
        val refreshExpires: Long = 0L,
    )

    @Serializable
    internal data class Stored(val clients: List<Client> = emptyList())

    private data class Pending(
        val client: String,
        val redirect: String,
        val challenge: String,
        val expires: Long,
        val hasRedirect: Boolean,
    )

    private data class AuthRequest(
        val client: Client,
        val redirect: String,
        val state: String?,
        val challenge: String,
        val hasRedirect: Boolean,
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val clientsMap = LinkedHashMap<String, Client>()
    private val pending = LinkedHashMap<String, Pending>()
    private var wrongCount = 0
    private var lockedUntil = 0L

    private val codeFlow = MutableStateFlow(generateCode())
    val code: StateFlow<String> = codeFlow.asStateFlow()

    private val clientsFlow = MutableStateFlow<List<OAuthClientInfo>>(emptyList())
    val clients: StateFlow<List<OAuthClientInfo>> = clientsFlow.asStateFlow()

    init {
        val raw = load()
        if (!raw.isNullOrBlank()) {
            try {
                val parsed = json.decodeFromString<Stored>(raw)
                for (c in parsed.clients) {
                    clientsMap[c.id] = c
                }
            } catch (_: Exception) {
            }
        }
        publish()
    }

    fun newCode() {
        codeFlow.value = generateCode()
    }

    @Synchronized
    fun remove(id: String) {
        if (clientsMap.remove(id) != null) {
            pending.entries.removeAll { it.value.client == id }
            persist()
            publish()
        }
    }

    @Synchronized
    fun revokeAll() {
        if (clientsMap.isNotEmpty() || pending.isNotEmpty()) {
            clientsMap.clear()
            pending.clear()
            persist()
            publish()
        }
    }

    fun challenge(): String {
        val base = issuer()?.trimEnd('/')
        return if (!base.isNullOrBlank()) {
            """Bearer resource_metadata="$base$RESOURCE_METADATA""""
        } else {
            "Bearer"
        }
    }

    fun accepts(token: String): Boolean = clientFor(token) != null

    @Synchronized
    fun clientFor(token: String): ClientRef? {
        if (token.isEmpty()) return null
        val h = hash(token)
        val now = clock()
        var found: Client? = null
        for (c in clientsMap.values) {
            val ah = c.accessHash ?: continue
            if (RemoteAccess.same(ah, h) && c.accessExpires > now && c.approvedAt != null) {
                found = c
            }
        }
        val match = found ?: return null
        val last = match.lastUsedAt
        if (last == null || now - last >= LAST_USED_THROTTLE_MS) {
            clientsMap[match.id] = match.copy(lastUsedAt = now)
            persist()
            publish()
        }
        return ClientRef(match.id, match.name)
    }

    fun handle(req: HttpRequest): HttpResponse? {
        if (!owns(req.path)) return null
        val base = issuer()?.trimEnd('/') ?: return oauthError(404, "not_found", "No such endpoint")
        return when (req.path) {
            RESOURCE_METADATA, "$RESOURCE_METADATA$resourcePath" -> {
                if (req.method != "GET") return oauthError(405, "invalid_request", "Method not allowed")
                jsonResponse(200, buildJsonObject {
                    put("resource", "$base$resourcePath")
                    put("authorization_servers", buildJsonArray { add(JsonPrimitive(base)) })
                    put("bearer_methods_supported", buildJsonArray { add(JsonPrimitive("header")) })
                })
            }
            SERVER_METADATA -> {
                if (req.method != "GET") return oauthError(405, "invalid_request", "Method not allowed")
                jsonResponse(200, buildJsonObject {
                    put("issuer", base)
                    put("authorization_endpoint", "$base$AUTHORIZE")
                    put("token_endpoint", "$base$TOKEN")
                    put("registration_endpoint", "$base$REGISTER")
                    put("response_types_supported", buildJsonArray { add(JsonPrimitive("code")) })
                    put("grant_types_supported", buildJsonArray {
                        add(JsonPrimitive("authorization_code"))
                        add(JsonPrimitive("refresh_token"))
                    })
                    put("code_challenge_methods_supported", buildJsonArray { add(JsonPrimitive("S256")) })
                    put("token_endpoint_auth_methods_supported", buildJsonArray { add(JsonPrimitive("none")) })
                    put("authorization_response_iss_parameter_supported", true)
                })
            }
            REGISTER -> register(req)
            AUTHORIZE -> if (req.method == "GET") authorizeGet(req) else if (req.method == "POST") authorizePost(req, base) else oauthError(405, "invalid_request", "Method not allowed")
            TOKEN -> token(req)
            else -> oauthError(404, "not_found", "No such endpoint")
        }
    }

    @Synchronized
    private fun register(req: HttpRequest): HttpResponse {
        if (req.method != "POST") return oauthError(405, "invalid_request", "Method not allowed")
        val obj = try {
            json.parseToJsonElement(req.body.toString(StandardCharsets.UTF_8)).jsonObject
        } catch (_: Exception) {
            return oauthError(400, "invalid_client_metadata", "Body must be a JSON object")
        }
        val redirectsEl = obj["redirect_uris"]
        if (redirectsEl !is JsonArray || redirectsEl.isEmpty() || redirectsEl.size > MAX_REDIRECTS) {
            return oauthError(400, "invalid_redirect_uri", "redirect_uris must be https URLs or loopback http URLs")
        }
        val redirects = mutableListOf<String>()
        for (item in redirectsEl.jsonArray) {
            val uri = (item as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: return oauthError(400, "invalid_redirect_uri", "redirect_uris must be https URLs or loopback http URLs")
            if (!validRedirect(uri)) {
                return oauthError(400, "invalid_redirect_uri", "redirect_uris must be https URLs or loopback http URLs")
            }
            redirects.add(uri)
        }
        val now = clock()
        val rawName = (obj["client_name"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        val host = hostOf(redirects[0])
        val name = if (!rawName.isNullOrEmpty()) {
            if (rawName.length <= MAX_NAME_LEN) rawName else {
                val end = if (Character.isHighSurrogate(rawName[MAX_NAME_LEN - 1])) MAX_NAME_LEN - 1 else MAX_NAME_LEN
                rawName.substring(0, end)
            }
        } else host
        pruneUnapproved(now)
        val id = randomToken()
        val client = Client(id = id, name = name, redirects = redirects, createdAt = now)
        clientsMap[id] = client
        persist()
        publish()
        return jsonResponse(201, buildJsonObject {
            put("client_id", id)
            put("client_name", name)
            put("redirect_uris", buildJsonArray { redirects.forEach { add(JsonPrimitive(it)) } })
            put("grant_types", buildJsonArray {
                add(JsonPrimitive("authorization_code"))
                add(JsonPrimitive("refresh_token"))
            })
            put("response_types", buildJsonArray { add(JsonPrimitive("code")) })
            put("token_endpoint_auth_method", "none")
            put("client_id_issued_at", now / 1000L)
        })
    }

    @Synchronized
    private fun authorizeGet(req: HttpRequest): HttpResponse {
        val params = try {
            QueryParams.parse(req.query, plusAsSpace = true)
        } catch (_: IllegalArgumentException) {
            return html(400, errorPage("bad_request"))
        }
        val auth = validateAuth(params) ?: return html(400, errorPage(authProblem(params)))
        return html(200, approvePage(auth, params, error = null))
    }

    @Synchronized
    private fun authorizePost(req: HttpRequest, base: String): HttpResponse {
        val params = try {
            QueryParams.parse(req.body.toString(StandardCharsets.UTF_8), plusAsSpace = true)
        } catch (_: IllegalArgumentException) {
            return oauthError(400, "invalid_request", "Duplicate or malformed form field")
        }
        val auth = validateAuth(params) ?: return html(400, errorPage(authProblem(params)))
        val action = params["action"] ?: "deny"
        if (action != "allow") {
            return redirect(auth.redirect, buildList {
                add("error" to "access_denied")
                if (auth.state != null) add("state" to auth.state)
                add("iss" to base)
            })
        }
        val now = clock()
        if (lockedUntil > now) {
            return html(400, approvePage(auth, params, error = "Too many wrong codes. Please wait and try again."))
        }
        val digits = (params["code"] ?: "").filter { it in '0'..'9' }
        if (digits.length != 6 || !RemoteAccess.same(digits, codeFlow.value)) {
            wrongCount++
            if (wrongCount >= maxFailures) {
                lockedUntil = now + lockMs
                wrongCount = 0
            }
            return html(400, approvePage(auth, params, error = "Wrong code. Check the 6-digit code shown on the phone."))
        }
        wrongCount = 0
        lockedUntil = 0L
        newCode()
        prunePending(now)
        val rawCode = randomToken()
        val codeHash = hash(rawCode)
        pending[codeHash] = Pending(
            client = auth.client.id,
            redirect = auth.redirect,
            challenge = auth.challenge,
            expires = now + CODE_TTL_MS,
            hasRedirect = auth.hasRedirect,
        )
        return redirect(auth.redirect, buildList {
            add("code" to rawCode)
            if (auth.state != null) add("state" to auth.state)
            add("iss" to base)
        })
    }

    @Synchronized
    private fun token(req: HttpRequest): HttpResponse {
        if (req.method != "POST") return oauthError(405, "invalid_request", "Method not allowed")
        val p = try {
            QueryParams.parse(req.body.toString(StandardCharsets.UTF_8), plusAsSpace = true)
        } catch (_: IllegalArgumentException) {
            return oauthError(400, "invalid_request", "Duplicate or malformed form field")
        }
        val grantType = p["grant_type"]
        val now = clock()
        return when (grantType) {
            "authorization_code" -> {
                val rawCode = p["code"]
                if (rawCode.isNullOrEmpty()) {
                    return oauthError(400, "invalid_grant", "Authorization code is invalid or expired")
                }
                val entry = pending.remove(hash(rawCode))
                if (entry == null || entry.expires <= now) {
                    return oauthError(400, "invalid_grant", "Authorization code is invalid or expired")
                }
                val clientId = p["client_id"]
                if (clientId.isNullOrEmpty()) {
                    return oauthError(400, "invalid_client", "client_id is required")
                }
                if (clientId != entry.client) {
                    return oauthError(400, "invalid_client", "Unknown client")
                }
                val client = clientsMap[entry.client]
                    ?: return oauthError(400, "invalid_client", "Unknown client")
                val redirectUri = p["redirect_uri"]
                if (entry.hasRedirect && redirectUri == null) {
                    return oauthError(400, "invalid_grant", "redirect_uri does not match")
                }
                if (redirectUri != null && redirectUri != entry.redirect) {
                    return oauthError(400, "invalid_grant", "redirect_uri does not match")
                }
                val verifier = p["code_verifier"]
                if (verifier.isNullOrEmpty()) {
                    return oauthError(400, "invalid_grant", "code_verifier is required")
                }
                if (!RemoteAccess.same(s256(verifier), entry.challenge)) {
                    return oauthError(400, "invalid_grant", "PKCE verification failed")
                }
                issueTokens(client, now, approve = true)
            }
            "refresh_token" -> {
                val rt = p["refresh_token"]
                if (rt.isNullOrEmpty()) {
                    return oauthError(400, "invalid_grant", "Refresh token is invalid or expired")
                }
                val rHash = hash(rt)
                var found: Client? = null
                for (c in clientsMap.values) {
                    val ch = c.refreshHash ?: continue
                    if (RemoteAccess.same(ch, rHash) && c.refreshExpires > now) {
                        found = c
                    }
                }
                val client = found ?: return oauthError(400, "invalid_grant", "Refresh token is invalid or expired")
                val clientId = p["client_id"]
                if (clientId != null && clientId != client.id) {
                    return oauthError(400, "invalid_client", "Unknown client")
                }
                issueTokens(client, now, approve = false)
            }
            else -> oauthError(400, "unsupported_grant_type", "Only authorization_code and refresh_token are supported")
        }
    }

    private fun issueTokens(client: Client, now: Long, approve: Boolean): HttpResponse {
        val access = randomToken()
        val refresh = randomToken()
        val updated = client.copy(
            approvedAt = if (approve) (client.approvedAt ?: now) else client.approvedAt,
            lastUsedAt = now,
            accessHash = hash(access),
            accessExpires = now + ACCESS_TTL,
            refreshHash = hash(refresh),
            refreshExpires = now + REFRESH_TTL,
        )
        clientsMap[client.id] = updated
        persist()
        publish()
        return jsonResponse(200, buildJsonObject {
            put("access_token", access)
            put("token_type", "Bearer")
            put("expires_in", ACCESS_TTL / 1000L)
            put("refresh_token", refresh)
        })
    }

    private fun validateAuth(params: Map<String, String>): AuthRequest? {
        val clientId = params["client_id"] ?: return null
        val client = clientsMap[clientId] ?: return null
        val rawRedirect = params["redirect_uri"]
        val hasRedirect = rawRedirect != null
        val redirect = rawRedirect ?: if (client.redirects.size == 1) client.redirects[0] else return null
        if (redirect !in client.redirects) return null
        if (params["response_type"] != "code") return null
        val challenge = params["code_challenge"] ?: return null
        if (!CHALLENGE_RE.matches(challenge)) return null
        if (params["code_challenge_method"] != "S256") return null
        val state = params["state"]?.takeIf { it.isNotEmpty() }
        if (state != null && state.length > MAX_STATE_LEN) return null
        return AuthRequest(client, redirect, state, challenge, hasRedirect)
    }

    private fun authProblem(params: Map<String, String>): String {
        val clientId = params["client_id"]
        val client = clientId?.let { clientsMap[it] } ?: return "unknown_client"
        val rawRedirect = params["redirect_uri"]
        val redirect = rawRedirect ?: if (client.redirects.size == 1) client.redirects[0] else return "bad_redirect"
        if (redirect !in client.redirects) return "bad_redirect"
        return "bad_request"
    }

    private fun pruneUnapproved(now: Long) {
        val unapprovedExpired = clientsMap.values.filter { it.approvedAt == null && now - it.createdAt > UNAPPROVED_TTL_MS }
        unapprovedExpired.forEach { clientsMap.remove(it.id) }
        val pendingClients = clientsMap.values.filter { it.approvedAt == null }.sortedBy { it.createdAt }
        if (pendingClients.size >= MAX_PENDING_CLIENTS) {
            val drop = pendingClients.size - MAX_PENDING_CLIENTS + 1
            pendingClients.take(drop).forEach { clientsMap.remove(it.id) }
        }
    }

    private fun prunePending(now: Long) {
        pending.entries.removeAll { it.value.expires <= now }
        while (pending.size >= MAX_PENDING_CODES) {
            val oldest = pending.entries.minByOrNull { it.value.expires }?.key ?: break
            pending.remove(oldest)
        }
    }

    private fun persist() {
        save(json.encodeToString(Stored(clientsMap.values.toList())))
    }

    private fun publish() {
        clientsFlow.value = clientsMap.values
            .filter { it.approvedAt != null }
            .sortedByDescending { it.lastUsedAt ?: it.approvedAt ?: 0L }
            .map {
                OAuthClientInfo(
                    id = it.id,
                    name = it.name,
                    host = hostOf(it.redirects.firstOrNull() ?: ""),
                    approvedAt = it.approvedAt ?: 0L,
                    lastUsedAt = it.lastUsedAt,
                )
            }
    }

    private fun generateCode(): String {
        val n = random.nextInt(1_000_000)
        return n.toString().padStart(6, '0')
    }

    private fun randomToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun approvePage(auth: AuthRequest, params: Map<String, String>, error: String?): String {
        val host = hostOf(auth.redirect)
        val hidden = buildString {
            for (key in listOf("client_id", "redirect_uri", "response_type", "code_challenge", "code_challenge_method", "state")) {
                val v = params[key] ?: continue
                append("""<input type="hidden" name="${esc(key)}" value="${esc(v)}">""")
            }
        }
        val errHtml = if (error != null) """<p class="err">${esc(error)}</p>""" else ""
        return """<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Connect to Ezer</title><style>body{font-family:system-ui,-apple-system,sans-serif;max-width:420px;margin:2rem auto;padding:1rem}.err{color:#b00020}input{font-size:1.2rem;padding:.5rem;width:100%;box-sizing:border-box;margin:.5rem 0}button{padding:.6rem 1.2rem;margin-right:.5rem}</style></head><body><h1>Allow “${esc(auth.client.name)}” to use Ezer on your phone?</h1><p>Returns to: <b>${esc(host)}</b></p>$errHtml<form method="post" action="$AUTHORIZE">$hidden<label>6-digit code<input name="code" inputmode="numeric" autocomplete="one-time-code" maxlength="12"></label><div><button type="submit" name="action" value="allow">Allow</button><button type="submit" name="action" value="deny">Deny</button></div></form></body></html>"""
    }

    private fun errorPage(problem: String): String {
        val msg = when (problem) {
            "unknown_client" -> "This AI's registration has expired. Go back to the AI and connect again."
            "bad_redirect" -> "The return address doesn't match the registered one. Refused."
            else -> "Invalid authorization request."
        }
        return """<!doctype html><html lang="en"><head><meta charset="utf-8"><title>Authorization error</title><style>body{font-family:system-ui,-apple-system,sans-serif;max-width:420px;margin:2rem auto;padding:1rem}</style></head><body><h1>Cannot connect</h1><p>${esc(msg)}</p></body></html>"""
    }

    private fun redirect(base: String, params: List<Pair<String, String>>): HttpResponse {
        val sep = if ('?' in base) '&' else '?'
        val qs = params.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        return HttpResponse.empty(302, mapOf("Location" to "$base$sep$qs"))
    }

    companion object {
        const val RESOURCE_METADATA = "/.well-known/oauth-protected-resource"
        const val SERVER_METADATA = "/.well-known/oauth-authorization-server"
        const val REGISTER = "/oauth/register"
        const val AUTHORIZE = "/oauth/authorize"
        const val TOKEN = "/oauth/token"
        const val ACCESS_TTL = 3_600_000L
        const val REFRESH_TTL = 90L * 24L * 3_600_000L

        private const val CODE_TTL_MS = 5 * 60_000L
        private const val UNAPPROVED_TTL_MS = 7L * 24L * 3_600_000L
        private const val LAST_USED_THROTTLE_MS = 10 * 60_000L
        private const val MAX_REDIRECTS = 10
        private const val MAX_NAME_LEN = 80
        private const val MAX_STATE_LEN = 1024
        private const val MAX_PENDING_CLIENTS = 20
        private const val MAX_PENDING_CODES = 64

        private val CHALLENGE_RE = Regex("[A-Za-z0-9_-]{43,128}")
        private val LOOPBACK_HOSTS = setOf("localhost", "127.0.0.1", "[::1]", "::1")

        fun owns(path: String): Boolean =
            path == RESOURCE_METADATA ||
                path.startsWith("$RESOURCE_METADATA/") ||
                path == SERVER_METADATA ||
                path == REGISTER ||
                path == AUTHORIZE ||
                path == TOKEN

        fun hash(s: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(StandardCharsets.UTF_8))
            val hex = CharArray(digest.size * 2)
            val chars = "0123456789abcdef"
            for (i in digest.indices) {
                val v = digest[i].toInt() and 0xff
                hex[i * 2] = chars[v ushr 4]
                hex[i * 2 + 1] = chars[v and 0x0f]
            }
            return String(hex)
        }

        fun s256(verifier: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.UTF_8))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        private fun validRedirect(raw: String): Boolean {
            val uri = try {
                URI(raw)
            } catch (_: Exception) {
                return false
            }
            if (uri.fragment != null || uri.rawUserInfo != null) return false
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase() ?: return false
            return when (scheme) {
                "https" -> true
                "http" -> host in LOOPBACK_HOSTS
                else -> false
            }
        }

        private fun hostOf(raw: String): String = try {
            URI(raw).host ?: raw
        } catch (_: Exception) {
            raw
        }

        private fun jsonResponse(status: Int, obj: JsonObject): HttpResponse =
            HttpResponse.json(status, obj.toString())

        private fun html(status: Int, body: String): HttpResponse =
            HttpResponse(
                status,
                body.toByteArray(StandardCharsets.UTF_8),
                mapOf("Content-Type" to "text/html; charset=utf-8"),
            )

        private fun oauthError(status: Int, code: String, description: String): HttpResponse =
            jsonResponse(status, buildJsonObject {
                put("error", code)
                put("error_description", description)
            })

        private fun esc(s: String): String = buildString(s.length) {
            for (c in s) when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }
}
