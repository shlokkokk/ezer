package com.shlok.ezer.core.engine.remote

interface ExternalDesk {
    data class Caller(val key: String, val label: String)

    data class Reply(
        val conversation: String,
        val text: String,
        val cursor: String,
        val replying: Boolean = false,
        val note: String? = null,
    )

    data class Line(
        val conversation: String,
        val title: String,
        val via: String,
        val updatedAt: Long?,
        val active: String?,
    )

    class FileChunk(
        val name: String,
        val mime: String,
        val size: Long,
        val sha256: String,
        val offset: Long,
        val data: ByteArray,
        val nextOffset: Long?,
        val smaller: Boolean = false,
    )

    class Refused(message: String) : Exception(message)

    suspend fun send(
        caller: Caller,
        conversation: String?,
        text: String,
        takeOver: Boolean,
        attachments: List<String>,
        waitMs: Long,
    ): Reply

    suspend fun read(caller: Caller, conversation: String, cursor: String, waitMs: Long): Reply
    suspend fun takeOver(caller: Caller, conversation: String, waitMs: Long): Reply
    suspend fun giveBack(caller: Caller, conversation: String, note: String?, waitMs: Long): Reply
    fun list(caller: Caller): List<Line>
    fun file(conversation: String, id: String, offset: Long, maxBytes: Int): FileChunk
    val uploads: RemoteUploads?
    fun holdMs(caller: Caller): Long = ClientHolds.START_MS
    fun gaveUp(caller: Caller, afterMs: Long) {}
    fun waited(caller: Caller, ms: Long) {}
}
