package com.shlok.ezer.core.mcp

import com.shlok.ezer.core.remote.ExternalDesk
import com.shlok.ezer.core.remote.RemoteUploads
import com.shlok.ezer.core.remote.Upload

class FakeDesk : ExternalDesk {
    val sent = mutableListOf<List<Any?>>()
    val reads = mutableListOf<List<Any?>>()
    var refuse: String? = null
    val created = mutableListOf<Pair<String, Long>>()

    override suspend fun send(caller: ExternalDesk.Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long): ExternalDesk.Reply {
        refuse?.let { throw ExternalDesk.Refused(it) }
        sent += listOf(caller, text, conversation, new, attachments, waitMs)
        return ExternalDesk.Reply("c1", "User (via ${caller.label}): $text\nEzer: OK, I will look into it.", "cur1")
    }

    override suspend fun read(caller: ExternalDesk.Caller, conversation: String, cursor: String?, waitMs: Long): ExternalDesk.Reply {
        reads += listOf(caller, conversation, cursor, waitMs)
        return ExternalDesk.Reply(conversation, "", "cur2")
    }

    override fun list(caller: ExternalDesk.Caller) = listOf(
        ExternalDesk.Line("c1", "Compare robot vacuums", "Claude", 1L, "- task_id t1 · Compare · running"),
        ExternalDesk.Line("c2", "Morning alarm", null, 2L, null),
    )

    override fun file(conversation: String, id: String, offset: Long) =
        if (id == "img") ExternalDesk.FileChunk("image.png", "image/png", 3, null, 0, byteArrayOf(1, 2, 3), null)
        else ExternalDesk.FileChunk("compare.md", "text/markdown", 10, null, offset, "hello".toByteArray(), 5)

    override val uploads = object : RemoteUploads {
        override fun create(name: String, size: Long) = "u1".also { created += name to size }
        override fun append(id: String, offset: Long, bytes: ByteArray) = offset + bytes.size
        override fun discard(id: String) {}
        override fun <T> consume(ids: List<String>, use: (List<Upload>) -> T): T = use(emptyList())
    }
}
