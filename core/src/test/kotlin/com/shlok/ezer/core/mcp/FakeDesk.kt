package com.shlok.ezer.core.mcp

import com.shlok.ezer.core.engine.remote.ExternalDesk
import com.shlok.ezer.core.engine.remote.RemoteUploads
import com.shlok.ezer.core.engine.remote.Upload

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

    val taken = mutableListOf<List<Any?>>()
    val givenBack = mutableListOf<List<Any?>>()

    override suspend fun takeOver(caller: ExternalDesk.Caller, conversation: String?, waitMs: Long): ExternalDesk.Reply {
        taken += listOf(caller.label, conversation)
        return ExternalDesk.Reply("c1", "Ezer: I found three.", "cur3", note = "yours")
    }

    override suspend fun giveBack(caller: ExternalDesk.Caller, conversation: String, done: String, waitMs: Long): ExternalDesk.Reply {
        givenBack += listOf(caller.label, conversation, done)
        return ExternalDesk.Reply("c1", "Ezer: Good.", "cur4")
    }

    override fun list(caller: ExternalDesk.Caller) = listOf(
        ExternalDesk.Line("c1", "Compare robot vacuums", "Claude", 1L, "- task_id t1 · Compare · running"),
        ExternalDesk.Line("c2", "Morning alarm", null, 2L, null),
    )

    override fun file(conversation: String, id: String, offset: Long, maxPicture: Int) =
        if (id == "big") ExternalDesk.FileChunk("photo.png", "image/jpeg", 9_000_000, null, 0, ByteArray(maxPicture), null, smaller = true)
        else if (id == "img") ExternalDesk.FileChunk("image.png", "image/png", 3, null, 0, byteArrayOf(1, 2, 3), null)
        else ExternalDesk.FileChunk("compare.md", "text/markdown", 10, null, offset, "hello".toByteArray(), 5)

    override val uploads = object : RemoteUploads {
        override fun create(name: String, size: Long) = "u1".also { created += name to size }
        override fun append(id: String, offset: Long, bytes: ByteArray) = offset + bytes.size
        override fun discard(id: String) {}
        override fun <T> consume(ids: List<String>, use: (List<Upload>) -> T): T = use(emptyList())
    }
}
