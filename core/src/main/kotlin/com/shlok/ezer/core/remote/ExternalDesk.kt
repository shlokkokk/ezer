package com.shlok.ezer.core.remote

interface ExternalDesk {
    
    suspend fun send(caller: Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long): Reply

    
    suspend fun read(caller: Caller, conversation: String, cursor: String?, waitMs: Long): Reply

    /** The caller works on it from now on. Ezer stops first. Without [conversation] it is the one the user offered on the phone. */
    suspend fun takeOver(caller: Caller, conversation: String?, waitMs: Long): Reply

    /** The caller is done. [done] says what it did, so Ezer knows. */
    suspend fun giveBack(caller: Caller, conversation: String, done: String, waitMs: Long): Reply

    
    fun list(caller: Caller): List<Line>

    
    /** A picture over [maxPicture] bytes comes back as a smaller copy. */
    fun file(conversation: String, id: String, offset: Long, maxPicture: Int): FileChunk

    
    val uploads: RemoteUploads?

    
    fun holdMs(caller: Caller): Long = ClientHolds.START_MS

    
    fun gaveUp(caller: Caller, afterMs: Long) {}

    /** The caller was still there when its answer came after [ms]. */
    fun waited(caller: Caller, ms: Long) {}

    
    data class Caller(val key: String, val label: String)

    
    data class Reply(
        val conversation: String,
        val text: String,
        val cursor: String,
        val replying: Boolean = false,
        val note: String? = null,
    )

    
    data class Line(val conversation: String, val title: String, val via: String?, val updatedAt: Long?, val active: String?)

    
    class FileChunk(val name: String, val mime: String, val size: Long, val sha256: String?, val offset: Long, val data: ByteArray, val nextOffset: Long?,
        val smaller: Boolean = false)

    
    class Refused(message: String) : Exception(message)
}
