package com.shlok.ezer.core.engine.remote

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

internal object QueryParams {
    class DuplicateParamException(val name: String) : IllegalArgumentException("Duplicate parameter: $name")
    class MalformedParamException(message: String) : IllegalArgumentException(message)

    fun parse(raw: String, plusAsSpace: Boolean = false): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val out = linkedMapOf<String, String>()
        for (part in raw.split('&')) {
            if (part.isEmpty()) throw MalformedParamException("Malformed query")
            val eq = part.indexOf('=')
            val rawKey = if (eq >= 0) part.substring(0, eq) else part
            val rawVal = if (eq >= 0) part.substring(eq + 1) else ""
            val key = decode(rawKey, plusAsSpace)
            if (key.isEmpty()) throw MalformedParamException("Malformed query")
            if (out.containsKey(key)) throw DuplicateParamException(key)
            out[key] = decode(rawVal, plusAsSpace)
        }
        return out
    }

    private fun decode(s: String, plusAsSpace: Boolean): String {
        val input = if (plusAsSpace) s else s.replace("+", "%2B")
        return try {
            URLDecoder.decode(input, StandardCharsets.UTF_8.name())
        } catch (e: IllegalArgumentException) {
            throw MalformedParamException("Malformed query")
        }
    }
}
