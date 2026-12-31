package com.shlok.ezer.core.engine.mcp

import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.RemoteToolError
import com.shlok.ezer.core.engine.remote.RemoteUploads
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Base64

/** Files in both directions, in parts. */
internal class FileTool {
    /** Which token started an upload. The store behind the desk is one for all, and it forgets its uploads at a restart as well. */
    private val owners = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > MAX_REMEMBERED
    }

    fun call(desk: ExternalDesk, args: ToolArgs, owner: String, maxPicture: Int): ToolAnswer {
        args.id("conversation")?.let { return fetch(desk, it, args, maxPicture) }
        val uploads = desk.uploads ?: throw RemoteToolError("This phone cannot take files")
        val id = args.id("upload_id") ?: return start(uploads, args, owner)
        if (args.flag("discard")) {
            // Says nothing about uploads of others.
            if (belongsTo(id, owner)) uploads.discard(id)
            return answer(buildJsonObject { put("discarded", true) })
        }
        val offset = args.required(args.whole("offset"), "offset")
        val data = args.required(args.text("data"), "data")
        val bytes = try { Base64.getDecoder().decode(data) } catch (_: IllegalArgumentException) { throw RemoteToolError("data must be base64") }
        checkOwner(id, owner)
        return answer(buildJsonObject { put("next_offset", uploads.append(id, offset, bytes)) })
    }

    fun checkOwner(uploadId: String, owner: String) {
        if (!belongsTo(uploadId, owner)) throw RemoteToolError("Upload not found or expired")
    }

    private fun belongsTo(id: String, owner: String) = synchronized(owners) { owners[id] }.let { it == null || it == owner }

    private fun start(uploads: RemoteUploads, args: ToolArgs, owner: String): ToolAnswer {
        val name = args.text("name")
        val size = args.whole("size")
        if (name == null || size == null)
            throw RemoteToolError("Give name and size to start an upload, upload_id to go on with one, or conversation and file_id to fetch a file")
        val id = uploads.create(name, size)
        synchronized(owners) { owners[id] = owner }
        return answer(buildJsonObject { put("upload_id", id) })
    }

    private fun fetch(desk: ExternalDesk, conversation: String, args: ToolArgs, maxPicture: Int): ToolAnswer {
        val file = args.id("file_id") ?: throw RemoteToolError("file_id is required to fetch a file")
        val offset = args.whole("offset") ?: 0
        if (offset < 0) throw RemoteToolError("offset must be at least 0")
        val got = desk.file(conversation, file, offset, maxPicture)
        val base64 = Base64.getEncoder().encodeToString(got.data)
        if (!got.mime.startsWith("image/", ignoreCase = true)) return answer(describe(got) { put("data", base64) })
        val note = if (got.smaller) SMALLER else null
        return ToolAnswer(
            describe(got) { note?.let { put("note", it) } },
            listOfNotNull("${got.name} (${got.size} bytes)", note).joinToString("\n\n"),
            ToolAnswer.Picture(got.mime, base64),
        )
    }

    private fun describe(got: ExternalDesk.FileChunk, more: JsonObjectBuilder.() -> Unit) = buildJsonObject {
        put("name", got.name)
        put("mime", got.mime)
        put("size", got.size)
        got.sha256?.let { put("sha256", it) }
        put("offset", got.offset)
        put("next_offset", got.nextOffset)
        more()
    }

    private fun answer(fields: JsonObject) = ToolAnswer(fields, fields.toString())

    private companion object {
        /** More than the store keeps open at once. */
        const val MAX_REMEMBERED = 512
        const val SMALLER = "The picture is too large for this connection, so this is a smaller copy. The original is on the phone."
    }
}
