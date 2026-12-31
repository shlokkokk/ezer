package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.calls.CALL_ID_FIELD
import com.shlok.ezer.core.calls.CALL_TASK_FIELD
import com.shlok.ezer.core.calls.MAX_CALL_ID_LENGTH
import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.calls.parsePhoneCallTask
import com.shlok.ezer.core.calls.phoneCallTaskSchema
import com.shlok.ezer.core.engine.tool.ArgError
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Phone calls for an AI on a computer. Letting the AI take calls and its keys are only set on the phone. */
class CallTools(private val calls: PhoneCallPort) {
    val tools: List<RemoteTool> = listOf(
        RemoteTool(STATE, "Read native cellular call status, the current call_id when available, available SIMs, and AI call readiness. " +
            "Never returns API keys.", schema(), readOnly = true),
        RemoteTool(DIAL, "Place one cellular call to a number explicitly requested by the user, using the phone's locally enabled AI calling feature. " +
            "If the user gave an objective, include it as task, with their questions, background and limits when supplied. " +
            "Carrier and AI provider charges may apply. Never dial emergency, USSD or MMI codes. " +
            "A submitted dial request is not proof of connection; follow ezer_call_state. " +
            "Never retry a dial after an uncertain response without checking state.", schema(NUMBER, SIM to SIM_ID, CALL_TASK_FIELD to phoneCallTaskSchema)),
        RemoteTool(ANSWER, "Answer the ringing cellular call identified by call_id from ezer_call_state with the phone's locally configured AI assistant. " +
            "Requires local opt-in and ready credentials. If the call changed, do not answer the replacement automatically.", schema(CALL_ID)),
        RemoteTool(HANGUP, "Hang up the cellular call identified by call_id from ezer_call_state. " +
            "Use only at the user's request or under their agreed call policy. If the call changed, do not hang up the replacement automatically.", schema(CALL_ID)),
        RemoteTool(TAKEOVER, "Stop AI audio and give the active call back to the handset without hanging up.", schema()),
    )

    suspend fun call(name: String, args: JsonObject): JsonObject {
        val takes = when (name) {
            DIAL -> setOf(NUMBER.first, SIM, CALL_TASK_FIELD)
            ANSWER, HANGUP -> setOf(CALL_ID_FIELD)
            else -> emptySet()
        }
        if (!takes.containsAll(args.keys)) throw RemoteToolError("Unexpected call tool argument")
        return when (name) {
            STATE -> calls.state()
            DIAL -> dial(args)
            ANSWER -> calls.answer(callId(args))
            HANGUP -> calls.hangup(callId(args))
            TAKEOVER -> calls.takeover()
            else -> throw RemoteToolError("Unknown call tool")
        }
    }

    private suspend fun dial(args: JsonObject): JsonObject {
        val number = text(args, NUMBER.first)?.takeIf { it.length <= MAX_NUMBER && it.trim().length >= MIN_NUMBER }
            ?: throw RemoteToolError("number must be a phone number string")
        val sim = if (SIM !in args) null else text(args, SIM)?.takeIf { it.isNotBlank() && it.length <= MAX_SIM_ID }
            ?: throw RemoteToolError("sim_id must be a SIM id from ezer_call_state")
        // A task that cannot be read must never become a call without one.
        val task = try {
            parsePhoneCallTask(args[CALL_TASK_FIELD])
        } catch (e: ArgError) {
            throw RemoteToolError(e.message ?: "Invalid task")
        }
        return calls.dial(number, sim, task)
    }

    private fun callId(args: JsonObject): String = text(args, CALL_ID_FIELD)?.takeIf { it.isNotBlank() && it.length <= MAX_CALL_ID_LENGTH }
        ?: throw RemoteToolError("call_id must be the ID returned by ezer_call_state")

    private fun text(args: JsonObject, key: String): String? = (args[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    companion object {
        const val STATE = "ezer_call_state"
        const val DIAL = "ezer_call_dial"
        const val ANSWER = "ezer_call_answer"
        const val HANGUP = "ezer_call_hangup"
        const val TAKEOVER = "ezer_call_takeover"

        private const val MIN_NUMBER = 3
        private const val MAX_NUMBER = 32
        private const val MAX_SIM_ID = 200
        private const val SIM = "sim_id"

        private val NUMBER = "number" to buildJsonObject {
            put("type", "string")
            put("minLength", MIN_NUMBER)
            put("maxLength", MAX_NUMBER)
        }
        private val SIM_ID = buildJsonObject {
            put("type", "string")
            put("description", "SIM id returned by ezer_call_state; required when no unambiguous default exists.")
        }
        private val CALL_ID = CALL_ID_FIELD to buildJsonObject {
            put("type", "string")
            put("minLength", 1)
            put("maxLength", MAX_CALL_ID_LENGTH)
            put("description", "Exact call_id returned by ezer_call_state for this call.")
        }

        /** The first field is the one that has to be there. */
        private fun schema(vararg fields: Pair<String, JsonObject>): JsonObject = buildJsonObject {
            put("type", "object")
            put("properties", JsonObject(fields.toMap()))
            putJsonArray("required") { fields.firstOrNull()?.let { add(it.first) } }
            put("additionalProperties", false)
        }
    }
}
