package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.engine.net.jsonObjectOrNull
import com.shlok.ezer.core.engine.net.scalar
import com.shlok.ezer.core.engine.net.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What a service wrote about an error. [words] is everything in small letters, [message] is what a user may read. */
internal class ErrorText private constructor(val words: String, val message: String, val code: String, val type: String, val param: String) {
    /** [message] short enough for the screen. */
    val detail: String get() = if (message.length <= MAX_DETAIL) message else message.substring(0, wholeCut(message, MAX_DETAIL)) + "…"

    fun has(name: String): Boolean = name == code || name == type

    companion object {
        /** [secrets] never get into a message. */
        fun of(body: String, secrets: List<String> = emptyList()): ErrorText {
            val root = Json.jsonObjectOrNull(body)
            if (root != null) return of(root["error"]?.takeUnless(::isEmpty) ?: root, root, secrets)
            val page = body.trimStart().startsWith("<")
            return ErrorText(body.lowercase(), if (page) "" else mask(body.trim(), secrets), "", "", "")
        }

        /** [error] is the error itself, [root] is all that came with it. */
        fun of(error: JsonElement, root: JsonElement, secrets: List<String>): ErrorText {
            val words = StringBuilder().also { collect(root, it, 0) }.toString().trim().lowercase()
            val fields = error as? JsonObject
            val message = fields?.let { f -> MESSAGES.firstNotNullOfOrNull { f.str(it) } }
                ?: (error as? JsonPrimitive)?.content ?: if (words.isEmpty()) "" else error.toString()
            return ErrorText(words, mask(message.trim(), secrets), fields?.scalar("code").orEmpty(), fields?.scalar("type").orEmpty(), fields?.scalar("param").orEmpty())
        }

        fun mask(text: String, secrets: List<String>): String = secrets.fold(text) { all, secret -> all.replace(secret, "***") }

        /** Some gateways fill every field: null, "", {} or an object of nulls says that there is no error. */
        fun isEmpty(error: JsonElement?): Boolean = when (error) {
            null, JsonNull -> true
            is JsonObject -> error.values.all(::isEmpty)
            is JsonArray -> error.isEmpty()
            is JsonPrimitive -> error.content.isEmpty() || error.content == "false"
        }

        private fun collect(from: JsonElement, to: StringBuilder, depth: Int) {
            when {
                depth > MAX_DEPTH -> Unit
                from is JsonObject -> from.values.forEach { collect(it, to, depth + 1) }
                from is JsonArray -> from.forEach { collect(it, to, depth + 1) }
                from is JsonPrimitive && from !is JsonNull -> to.append(from.content).append('\n')
            }
        }

        private const val MAX_DETAIL = 160
        private const val MAX_DEPTH = 12
        private val MESSAGES = listOf("message", "msg", "error", "detail")
    }
}

/** Where to cut for at most [max] characters without splitting a surrogate pair. */
internal fun wholeCut(text: String, max: Int): Int = when {
    text.length <= max -> text.length
    text[max - 1].isHighSurrogate() && text[max].isLowSurrogate() -> max - 1
    else -> max
}
