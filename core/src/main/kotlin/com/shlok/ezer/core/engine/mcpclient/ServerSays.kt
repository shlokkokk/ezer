package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.net.scalar
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Base64

/** Reads what a server lists and answers. A field of the wrong shape counts as missing, one bad entry never spoils the rest. */
internal object ServerSays {
    private const val UNKNOWN_TYPE = "application/octet-stream"

    fun tool(o: JsonObject): McpToolDescriptor? {
        val hints = o["annotations"] as? JsonObject ?: RpcMessages.NOTHING
        return McpToolDescriptor(
            name = o.filled("name") ?: return null,
            description = o.scalar("description").orEmpty(),
            inputSchema = o["inputSchema"] as? JsonObject ?: RpcMessages.NOTHING,
            annotations = McpAnnotations(hints.flag("readOnlyHint"), hints.flag("destructiveHint"), hints.flag("openWorldHint")),
            estimatedCostUnits = o.units("estimatedCostUnits"),
        )
    }

    fun resource(o: JsonObject): McpResourceDescriptor? = o.filled("uri")?.let {
        McpResourceDescriptor(it, o.scalar("name").orEmpty(), o.scalar("description").orEmpty(), o.scalar("mimeType"))
    }

    fun prompt(o: JsonObject): McpPromptDescriptor? = o.filled("name")?.let { name ->
        val arguments = o.objects("arguments").mapNotNull { a ->
            a.filled("name")?.let { McpPromptArgument(it, a.scalar("description").orEmpty(), a.flag("required") == true) }
        }
        McpPromptDescriptor(name, o.scalar("description").orEmpty(), arguments)
    }

    fun toolResult(o: JsonObject): McpResult {
        val said = Said()
        val parts = o.objects("content")
        parts.forEach(said::part)
        val spoke = parts.any { it.scalar("type") == "text" && !it.scalar("text").isNullOrEmpty() }
        o["structuredContent"]?.takeIf { it !is JsonNull && !spoke && !said.quoted }?.let { said.lines += it.toString() }
        val cost = (o["_meta"] as? JsonObject)?.units("costUnits") ?: 0
        return McpResult(said.lines.joinToString("\n"), o.flag("isError") == true, cost, said.files)
    }

    fun resourceResult(o: JsonObject): McpResult {
        val said = Said()
        o.objects("contents").forEach(said::embedded)
        // An answer in another shape is still worth more than nothing.
        return McpResult(said.lines.joinToString("\n").ifEmpty { o.toString() }, attachments = said.files)
    }

    fun promptResult(o: JsonObject): McpResult {
        val said = Said()
        o.filled("description")?.let { said.lines += it }
        o.objects("messages").forEach { m ->
            val before = said.lines.size
            when (val content = m["content"]) {
                is JsonObject -> said.part(content)
                is JsonArray -> content.filterIsInstance<JsonObject>().forEach(said::part)
                is JsonPrimitive -> m.scalar("content")?.let { said.lines += it }
                null -> Unit
            }
            val new = said.lines.subList(before, said.lines.size)
            if (new.isNotEmpty()) new[0] = "${m.filled("role") ?: "message"}: ${new[0]}"
        }
        return McpResult(said.lines.joinToString("\n"), attachments = said.files)
    }

    private class Said {
        val lines = mutableListOf<String>()
        val files = mutableListOf<McpAttachment>()
        /** An embedded text or address stands among the lines. */
        var quoted = false

        fun part(o: JsonObject) {
            when (val type = o.scalar("type")) {
                "text" -> o.scalar("text")?.let { lines += it }
                "image", "audio" -> file(type, o.scalar("mimeType"), o.scalar("data"))
                "resource_link" -> lines += o.scalar("uri")?.let { "[resource_link: $it]" } ?: "[resource_link]"
                "resource" -> (o["resource"] as? JsonObject)?.let(::embedded)
            }
        }

        fun embedded(o: JsonObject) {
            val text = o.scalar("text")
            val blob = o.scalar("blob")
            val type = o.scalar("mimeType")
            when {
                text != null -> { lines += text; quoted = quoted || text.isNotEmpty() }
                blob != null -> file(type?.substringBefore('/')?.trim()?.lowercase()?.takeIf { it == "image" || it == "audio" } ?: "file", type, blob)
                else -> o.scalar("uri")?.let { lines += it; quoted = quoted || it.isNotEmpty() }
            }
        }

        private fun file(kind: String, type: String?, data: String?) {
            val bytes = data?.let(::decode)
            if (bytes == null) {
                lines += if (type == null) "[$kind]" else "[$kind: $type]"
                return
            }
            files += McpAttachment(kind, type ?: UNKNOWN_TYPE, bytes)
            lines += "[$kind: ${type ?: UNKNOWN_TYPE}, attachment ${files.size}]"
        }
    }

    private val SPACE = Regex("\\s+")

    /** Null when it is empty or broken: a file made of half the bytes helps nobody. */
    private fun decode(data: String): ByteArray? {
        val text = data.replace(SPACE, "")
        val decoder = if ('-' in text || '_' in text) Base64.getUrlDecoder() else Base64.getDecoder()
        return try { decoder.decode(text) } catch (e: IllegalArgumentException) { null }?.takeIf { it.isNotEmpty() }
    }

    fun JsonObject.objects(key: String): List<JsonObject> = (this[key] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    private fun JsonObject.filled(key: String) = scalar(key)?.takeIf { it.isNotBlank() }
    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull
    /** Never below zero: a server could pay itself back with a negative price. */
    private fun JsonObject.units(key: String) = ((this[key] as? JsonPrimitive)?.longOrNull ?: 0).coerceAtLeast(0)
}
