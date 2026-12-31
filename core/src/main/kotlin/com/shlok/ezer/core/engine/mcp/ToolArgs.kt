package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.RemoteToolError
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Reads the arguments of a tool call. The messages go to the other AI's model, so that it can correct itself. */
internal class ToolArgs(private val tool: String, private val given: JsonObject) {

    fun allowOnly(known: Collection<String>) {
        val wrong = given.entries.firstOrNull { it.key !in known && it.value !is JsonNull }?.key ?: return
        throw RemoteToolError("$tool has no argument \"${quoted(wrong)}\". It takes: ${known.joinToString()}")
    }

    fun text(key: String): String? {
        val v = given.given(key) ?: return null
        return v.text() ?: throw RemoteToolError("$key must be a string")
    }

    /** For ids and the like. Models often send an empty text for "not given". */
    fun id(key: String): String? = text(key)?.takeIf { it.isNotBlank() }

    fun flag(key: String): Boolean = when ((given.given(key) ?: return false).let { it as? JsonPrimitive }?.content?.lowercase()) {
        "true" -> true
        "false" -> false
        else -> throw RemoteToolError("$key must be true or false")
    }

    /** Some clients write whole numbers as `5.0` or `1e3`. */
    fun whole(key: String): Long? {
        val v = given.given(key) ?: return null
        val number = (v as? JsonPrimitive)?.takeIf { it.isNumber() }?.content
        return number?.toLongOrNull()
            ?: number?.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 && it in -MAX_FLOAT..MAX_FLOAT }?.toLong()
            ?: throw RemoteToolError("$key must be an integer")
    }

    fun texts(key: String): List<String> {
        val v = given.given(key) ?: return emptyList()
        if (v !is JsonArray) throw RemoteToolError("$key must be an array of upload_ids")
        return v.map { it.text() ?: throw RemoteToolError("$key must be upload_ids") }
    }

    fun <T : Any> required(value: T?, key: String): T = value ?: throw RemoteToolError("$key is required")

    private companion object {
        /** Up to here every whole number has an exact form. */
        const val MAX_FLOAT = 1e15
    }
}
