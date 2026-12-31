package com.shlok.ezer.core.engine.model

import java.util.UUID

/** Services keep their cache and their routing by this id. It says nothing about the conversation. */
@JvmInline
value class ModelSession(val id: String) {
    companion object {
        /** The same for one conversation for ever. */
        fun of(conversationId: String) = ModelSession(UUID.nameUUIDFromBytes("ezer-conversation:$conversationId".toByteArray()).toString())
        fun fresh() = ModelSession(UUID.randomUUID().toString())
    }
}

object ClientHeaders {
    /** [sessionHeader] is the name of the header in which the service wants the session. */
    fun of(userAgent: String, sessionHeader: String?, session: ModelSession): Map<String, String> = buildMap {
        put("User-Agent", userAgent)
        if (!sessionHeader.isNullOrBlank()) put(sessionHeader, session.id)
    }
}
