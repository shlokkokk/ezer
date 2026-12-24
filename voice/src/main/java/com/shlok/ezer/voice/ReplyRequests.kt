package com.shlok.ezer.voice

import com.shlok.ezer.voice.LiveVoiceProtocol.string
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * Asks the voice service to speak. It answers one request at a time and refuses another while it is speaking, which happens
 * whenever the caller starts a turn in the same moment. A refused request waits here for the end of that reply.
 * Not thread safe: the session calls it under its own lock.
 */
internal class ReplyRequests(private val send: (String) -> Boolean) {
    private class Request(val frame: JsonObject, val noticeId: String?)

    private val sent = LinkedHashMap<String, Request>()
    private val waiting = ArrayDeque<Request>()
    private var count = 0

    fun ask(frame: String, noticeId: String? = null): Boolean = ask(Request(Json.parseToJsonElement(frame).jsonObject, noticeId))

    private fun ask(request: Request): Boolean {
        val id = "ezer_reply_${++count}"
        sent[id] = request
        if (sent.size > MAX_REMEMBERED) sent.remove(sent.keys.first())
        return send(JsonObject(request.frame + ("event_id" to JsonPrimitive(id))).toString())
    }

    /** True when [error] only says that a reply is running, so the call can go on. */
    fun refused(error: JsonObject?): Boolean {
        if (error?.string("code") != "conversation_already_has_active_response") return false
        // Compatible servers may leave the event out. Then it is the newest one.
        val id = error.string("event_id")?.takeIf { it in sent } ?: sent.keys.lastOrNull() ?: return true
        sent.remove(id)?.let(waiting::addLast)
        return true
    }

    /** A reply has ended. Notices that were given up meanwhile are not spoken any more: whoever sent them has gone another way. */
    fun replyEnded(wanted: (noticeId: String) -> Boolean) {
        while (true) {
            val next = waiting.removeFirstOrNull() ?: return
            if (next.noticeId == null || wanted(next.noticeId)) { ask(next); return }
        }
    }

    private companion object {
        const val MAX_REMEMBERED = 16
    }
}
