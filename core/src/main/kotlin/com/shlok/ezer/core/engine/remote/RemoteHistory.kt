package com.shlok.ezer.core.engine.remote

import kotlinx.serialization.json.JsonObject

interface RemoteHistory {
    fun conversations(offset: Int, limit: Int): JsonObject
    fun turns(conversation: String, offset: Int, limit: Int): JsonObject?
    fun run(conversation: String, runId: String, offset: Int, limit: Int): JsonObject?
    fun body(conversation: String, runId: String, spanId: String, offset: Int, limit: Int): JsonObject?
}
