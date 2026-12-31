package com.shlok.ezer.core.engine.mcpclient

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Trust
import com.shlok.ezer.core.screen.observation.Untrusted
import com.shlok.ezer.core.tool.ToolExecution
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Turns the answer of a server into what the model reads. The text of the server is always marked as untrusted. */
internal class ResultForModel(private val connection: McpConnection, private val source: String, private val tool: String) {
    private class Kept(val file: McpAttachment, val path: String?)

    fun of(result: McpResult, seesImages: Boolean): ToolExecution {
        val files = result.attachments.map { a ->
            Kept(a, saved { it.saveBytes(connection.endpoint.serverId, tool, a.bytes, a.mimeType) })
        }
        val lines = files.mapIndexed { i, f ->
            "[attachment ${i + 1}: ${f.file.mimeType}, ${f.file.bytes.size} bytes, ${f.path?.let { "saved to $it" } ?: "not saved"}]"
        }
        val text = (listOf(result.text) + lines).joinToString("\n")
        val long = text.length > connection.previewChars
        val preview = if (long) text.takeWhole(connection.previewChars) else text
        val whole = if (long) saved { it.save(connection.endpoint.serverId, tool, text) } else null
        return ToolExecution(
            buildJsonObject {
                put("ok", !result.isError)
                put("text", Untrusted.wrap(preview))
                whole?.let { put("fullResult", it) }
                if (long) put("truncated", true)
                note(result, lostRest = long && whole == null)?.let { put("note", it) }
                if (files.isNotEmpty()) putJsonArray("files") { files.forEachIndexed { i, f -> addJsonObject { describe(i + 1, f).forEach(::put) } } }
            },
            images = if (seesImages) result.attachments.filter(::viewable).map { it.bytes } else emptyList(),
            observations = listOf(Observation(ObsKind.Output, preview, source = source, trust = Trust.Untrusted)),
        )
    }

    /** Said by this app, so it stands outside the untrusted text. */
    private fun note(result: McpResult, lostRest: Boolean): String? = when {
        result.mayHaveRun -> "The answer was lost, so this action may have run. Check that first, do not simply repeat it."
        lostRest -> "The server did answer. Only the start of the text is here, the rest could not be kept. Do not repeat an action because of that."
        else -> null
    }

    private fun describe(number: Int, f: Kept): JsonObject = buildJsonObject {
        put("attachment", number)
        put("kind", f.file.kind)
        put("mimeType", f.file.mimeType)
        put("bytes", f.file.bytes.size)
        f.path?.let { put("path", it) }
    }

    /** The action is done, whatever happens here. A full disk must not make it look failed. */
    private fun saved(save: (McpResultStore) -> String?): String? = try {
        connection.resultStore?.let(save)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun viewable(a: McpAttachment): Boolean =
        a.kind == "image" && a.bytes.size <= MAX_IMAGE_BYTES && a.mimeType.substringBefore(';').trim().lowercase() in VIEWABLE

    private companion object {
        const val MAX_IMAGE_BYTES = 5 * 1024 * 1024
        val VIEWABLE = setOf("image/png", "image/jpeg", "image/jpg", "image/webp", "image/gif")
    }
}
