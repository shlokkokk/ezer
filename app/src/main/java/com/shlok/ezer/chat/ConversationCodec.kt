package com.shlok.ezer.chat

import com.shlok.ezer.cap.sandbox.SharedFile
import com.shlok.ezer.core.agent.Turn
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

internal object ConversationCodec {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
    private val files = ListSerializer(SharedFile.serializer())

    fun encode(records: List<Pair<Turn, List<SharedFile>>>): String = JsonArray(records.map { (turn, fs) ->
        val o = json.encodeToJsonElement(Turn.serializer(), turn).jsonObject
        if (fs.isEmpty()) o else JsonObject(o + ("files" to json.encodeToJsonElement(files, fs)))
    }).toString()

    
    fun decode(text: String): List<Pair<Turn, List<SharedFile>>>? {
        val array = Json.parseToJsonElement(text) as? JsonArray ?: return null
        return array.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val turn = runCatching { json.decodeFromJsonElement(Turn.serializer(), o) }.getOrNull() ?: return@mapNotNull null
            turn to (o["files"] as? JsonArray).orEmpty().mapNotNull { f ->
                runCatching { json.decodeFromJsonElement(SharedFile.serializer(), f) }.getOrNull()
            }
        }
    }
}
