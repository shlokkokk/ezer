package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object Redactor {
    const val MASK: String = "***"
    private const val CODE_WINDOW: Int = 24

    private val SK_KEY = Regex("""\bsk-[A-Za-z0-9_-]{16,}""")
    private val BEARER = Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]{8,}""")
    private val GOOGLE_KEY = Regex("""\bAIza[0-9A-Za-z_-]{30,}""")
    private val GOOGLE_AUTH_KEY = Regex("""\bya29\.[0-9A-Za-z._-]{20,}""")
    private val GITHUB_TOKEN = Regex("""\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})""")
    private val JWT = Regex("""\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}""")
    private val CODE_WORD = Regex("""(?i)\b(?:otp|pin|passcode|verification\s+code|security\s+code|one[- ]time\s+(?:code|password)|auth(?:entication)?\s+code)\b""")
    private val CODE_DIGITS = Regex("""\b\d{4,8}\b""")
    private val JSON_PAIR = Regex("""(?i)"([a-z0-9_-]*(?:token|secret|password|passwd|api_?key|authorization|cookie|credential|session_?id|private_?key|client_?secret|refresh_?token|access_?token)[a-z0-9_-]*)"\s*:\s*"([^"]*)"""")
    private val FORM = Regex("""(?i)(^|[?&;\s])([a-z0-9_.-]*(?:token|secret|password|passwd|api_?key|key|auth|signature|sig|cookie|session)[a-z0-9_.-]*)=([^&\s;"']+)""")
    private val LONG_WITH_SLASH = Regex("""\b[A-Za-z0-9+/=_-]{32,}\b""")
    private val LONG = Regex("""\b[A-Za-z0-9_-]{32,}\b""")
    private val CASE_BOUNDARY = Regex("""([a-z0-9])([A-Z])""")
    private val WORD_SPLIT = Regex("""[^a-z0-9]+""")

    private val SECRET_WORDS: Set<String> = setOf(
        "password", "passwd", "pwd", "secret", "token", "apikey", "key", "auth",
        "authorization", "bearer", "cookie", "credential", "credentials", "pin", "otp",
        "cvv", "cvc", "ssn", "passcode", "passphrase", "signature", "sig",
    )

    private val SECRET_COMPOUNDS: Set<String> = setOf(
        "api_key", "private_key", "access_token", "refresh_token", "client_secret",
        "session_id", "auth_token", "id_token", "webhook_secret", "bot_token",
    )

    val KEYS: List<Regex> = listOf(SK_KEY, BEARER, GOOGLE_KEY, GOOGLE_AUTH_KEY, GITHUB_TOKEN, JWT)

    fun secretName(name: String): Boolean {
        val snake = CASE_BOUNDARY.replace(name, "$1_$2").lowercase()
        if (snake in SECRET_COMPOUNDS) return true
        val parts = WORD_SPLIT.split(snake).filter { it.isNotEmpty() }
        return parts.any { it in SECRET_WORDS }
    }

    fun args(verb: Verb?, argsJson: String, secret: Boolean): String {
        if (secret && verb == Verb.TypeText) {
            return runCatching {
                val obj = Json.parseToJsonElement(argsJson) as? JsonObject ?: return MASK
                buildJsonObject {
                    for ((k, v) in obj) {
                        if (k == "text") put(k, MASK) else put(k, redactElement(v))
                    }
                }.toString()
            }.getOrDefault(MASK)
        }
        return runCatching {
            val elem = Json.parseToJsonElement(argsJson)
            redactElement(elem).toString()
        }.getOrElse {
            text(argsJson)
        }
    }

    fun result(verb: Verb?, obj: JsonObject): JsonObject = buildJsonObject {
        for ((k, v) in obj) {
            if (verb == Verb.AskUser && k == "answer") {
                put(k, "(user's answer, not recorded)")
            } else if (secretName(k)) {
                put(k, MASK)
            } else {
                put(k, redactElement(v))
            }
        }
    }

    fun evidence(s: String): String = text(s)

    fun text(s: String): String {
        if (s.isEmpty()) return s
        var out = s
        out = SK_KEY.replace(out, MASK)
        out = BEARER.replace(out, "Bearer $MASK")
        out = GOOGLE_KEY.replace(out, MASK)
        out = GOOGLE_AUTH_KEY.replace(out, MASK)
        out = GITHUB_TOKEN.replace(out, MASK)
        out = JWT.replace(out, MASK)
        out = JSON_PAIR.replace(out) { m -> "\"${m.groupValues[1]}\":\"$MASK\"" }
        out = FORM.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}=$MASK" }
        out = maskCodes(out)
        return out
    }

    data class Network(
        val url: String,
        val body: String,
        val headers: Map<String, String>,
    )

    fun network(url: String, body: String, headers: Map<String, String> = emptyMap()): Network {
        val cleanUrl = FORM.replace(text(url)) { m -> "${m.groupValues[1]}${m.groupValues[2]}=$MASK" }
        val cleanBody = LONG_WITH_SLASH.replace(text(body), MASK)
        val cleanHeaders = headers.mapValues { (k, v) ->
            if (secretName(k) || k.equals("authorization", true) || k.equals("cookie", true) || k.equals("set-cookie", true)) {
                MASK
            } else {
                text(v)
            }
        }
        return Network(cleanUrl, cleanBody, cleanHeaders)
    }

    fun pageData(s: String): String {
        val out = text(s)
        return LONG.replace(out) { m ->
            val token = m.value
            val hasDigit = token.any { it.isDigit() }
            val hasAlpha = token.any { it.isLetter() }
            if (hasDigit && hasAlpha) MASK else token
        }
    }

    private fun redactElement(elem: JsonElement): JsonElement = when (elem) {
        is JsonObject -> buildJsonObject {
            for ((k, v) in elem) {
                if (secretName(k)) {
                    put(k, MASK)
                } else {
                    put(k, redactElement(v))
                }
            }
        }
        is JsonArray -> JsonArray(elem.map(::redactElement))
        is JsonPrimitive -> if (elem.isString) JsonPrimitive(text(elem.content)) else elem
    }

    private fun maskCodes(s: String): String {
        val wordMatches = CODE_WORD.findAll(s).toList()
        if (wordMatches.isEmpty()) return s
        val digitMatches = CODE_DIGITS.findAll(s).toList()
        if (digitMatches.isEmpty()) return s
        val windows = wordMatches.map { m ->
            (m.range.first - CODE_WINDOW).coerceAtLeast(0)..(m.range.last + CODE_WINDOW).coerceAtMost(s.length - 1)
        }
        val toMask = digitMatches.filter { d ->
            windows.any { w -> d.range.first in w || d.range.last in w }
        }
        if (toMask.isEmpty()) return s
        val sb = StringBuilder(s)
        for (d in toMask.sortedByDescending { it.range.first }.distinctBy { it.range.first }) {
            sb.replace(d.range.first, d.range.last + 1, MASK)
        }
        return sb.toString()
    }
}
