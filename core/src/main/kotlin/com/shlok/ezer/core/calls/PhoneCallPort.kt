package com.shlok.ezer.core.calls

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Native phone calls. Permission and local opt-in are checked by the Android implementation. */
interface PhoneCallPort {
    suspend fun state(): JsonObject
    
    suspend fun dial(number: String, simId: String? = null, task: PhoneCallTask? = null, ownerConversationId: String? = null): JsonObject
    /** [callId] must still identify the exact call reported by [state]. */
    suspend fun answer(callId: String): JsonObject
    suspend fun hangup(callId: String): JsonObject
    suspend fun takeover(): JsonObject
    
    fun callTemplates(): List<PhoneCallTemplate> = emptyList()
}

internal const val CALL_ID_FIELD = "call_id"
internal const val MAX_CALL_ID_LENGTH = 64
internal const val CALL_WAIT_FIELD = "wait_seconds"
internal const val MAX_CALL_WAIT_SECONDS = 60
internal const val CALL_WAIT_HELP =
    "Wait up to this many seconds for the current call to end and answer as soon as it has. Without it the answer is immediate."
internal const val CALL_ENDING_FIELD = "ending"

private const val CALL_LOOK_MS = 1_000L

/** The state once no call is left, or whatever it is after [seconds]. */
internal suspend fun PhoneCallPort.stateAfter(seconds: Int): JsonObject {
    fun over(state: JsonObject) = CALL_ID_FIELD !in state && state[CALL_ENDING_FIELD] != JsonPrimitive(true)
    var last = state()
    withTimeoutOrNull(seconds * 1_000L) { while (!over(last)) { delay(CALL_LOOK_MS); last = state() } }
    return last
}
