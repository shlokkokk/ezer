package com.shlok.ezer.core.engine.remote

import java.nio.charset.StandardCharsets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** A request that is refused, as the client sees it. */
internal class ApiError(
    val status: Int,
    val code: String,
    message: String,
    val headers: Map<String, String> = emptyMap(),
) : Exception(message)

internal fun invalid(message: String): Nothing = throw ApiError(400, "invalid_argument", message)

internal fun noEndpoint(message: String = "No such endpoint"): Nothing = throw ApiError(404, "not_found", message)

/** What both HTTP interfaces check in a request, in the same words. */
internal class ApiRequest(val http: HttpRequest) {
    val path: String get() = http.path

    fun mustAccept(vararg kinds: String) {
        val accept = http.header("accept")?.lowercase() ?: return
        if ((kinds.toList() + "*/*" + "application/*").none { it in accept }) {
            throw ApiError(406, "not_acceptable", "Accept must include application/json")
        }
    }

    fun method(expected: String) {
        if (http.method != expected) throw ApiError(405, "method_not_allowed", "Method not allowed", mapOf("Allow" to expected))
    }

    val query: Map<String, String> by lazy {
        // Every field needs its "=", so that a forgotten value is not taken for an empty one.
        if (http.query.isNotEmpty() && http.query.split('&').any { '=' !in it }) invalid("Malformed query")
        try {
            QueryParams.parse(http.query, plusAsSpace = true)
        } catch (_: QueryParams.DuplicateParamException) {
            invalid("Duplicate query parameter")
        } catch (_: QueryParams.MalformedParamException) {
            invalid("Malformed query")
        }
    }

    fun onlyQuery(vararg names: String, otherwise: String) {
        if (query.keys.any { it !in names }) invalid(otherwise)
    }

    /** The JSON sent along. With [fields], nothing else may be in it. */
    fun body(fields: Set<String>? = null): JsonObject {
        if (http.header("content-type")?.substringBefore(';')?.trim()?.lowercase() != "application/json") {
            throw ApiError(415, "unsupported_media_type", "Content-Type must be application/json")
        }
        val body = runCatching { Json.parseToJsonElement(http.body.toString(StandardCharsets.UTF_8)) }.getOrNull() as? JsonObject
            ?: invalid("Body must be a JSON object")
        if (fields != null && body.keys.any { it !in fields }) invalid("Unsupported request fields")
        return body
    }
}

internal fun JsonObject.text(key: String): String? = when (val value = this[key]) {
    null, JsonNull -> null
    else -> (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid("$key must be a string")
}

internal fun JsonObject.number(key: String): Long? = when (val value = this[key]) {
    null, JsonNull -> null
    else -> (value as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: invalid("$key must be an integer")
}
