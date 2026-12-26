package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.calls.PhoneCallTask
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class CallTools(private val calls: PhoneCallPort) {
    val tools: List<RemoteTool> = listOf(
        RemoteTool(STATE, "Read current phone call state.", schema(emptySet()), readOnly = true),
        RemoteTool(
            DIAL,
            "Place an outgoing phone call.",
            schema(setOf("number", "sim_id", "task"), listOf("number")),
            readOnly = false,
        ),
        RemoteTool(ANSWER, "Answer an incoming phone call.", schema(setOf("call_id"), listOf("call_id")), readOnly = false),
        RemoteTool(HANGUP, "Hang up a phone call.", schema(setOf("call_id"), listOf("call_id")), readOnly = false),
        RemoteTool(TAKEOVER, "Hand the active call to the user.", schema(emptySet()), readOnly = false),
    )

    suspend fun call(name: String, args: JsonObject): JsonObject = when (name) {
        STATE -> {
            requireAllowed(args, emptySet())
            calls.state()
        }
        DIAL -> {
            requireAllowed(args, setOf("number", "sim_id", "task"))
            val rawNumber = (args["number"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw RemoteToolError("number is required")
            if (rawNumber.length > 32 || rawNumber.trim().length < 3) {
                throw RemoteToolError("Invalid phone number")
            }
            val simId = if ("sim_id" in args) {
                val v = (args["sim_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: throw RemoteToolError("sim_id must be a string")
                if (v.isBlank() || v.length > 200) throw RemoteToolError("Invalid sim_id")
                v
            } else {
                null
            }
            val task = if ("task" in args) {
                val obj = args["task"] as? JsonObject ?: throw RemoteToolError("task must be an object")
                val goal = (obj["goal"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: throw RemoteToolError("task.goal is required")
                val questions = (obj["questions"] as? JsonArray)?.mapNotNull {
                    (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
                }.orEmpty()
                val context = (obj["context"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
                val constraints = (obj["constraints"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
                PhoneCallTask(goal = goal, questions = questions, context = context, constraints = constraints)
            } else {
                null
            }
            calls.dial(rawNumber.trim(), simId = simId, task = task)
        }
        ANSWER -> {
            requireAllowed(args, setOf("call_id"))
            val id = requireCallId(args)
            calls.answer(id)
        }
        HANGUP -> {
            requireAllowed(args, setOf("call_id"))
            val id = requireCallId(args)
            calls.hangup(id)
        }
        TAKEOVER -> {
            requireAllowed(args, emptySet())
            calls.takeover()
        }
        else -> throw RemoteToolError("Unknown tool: $name")
    }

    private fun requireCallId(args: JsonObject): String {
        val id = (args["call_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw RemoteToolError("call_id is required")
        if (id.isBlank() || id.length > 64) throw RemoteToolError("Invalid call_id")
        return id
    }

    private fun requireAllowed(args: JsonObject, allowed: Set<String>) {
        val extra = args.keys - allowed
        if (extra.isNotEmpty()) {
            throw RemoteToolError("Unexpected arguments: ${extra.joinToString(", ")}")
        }
    }

    private fun schema(props: Set<String>, required: List<String> = emptyList()): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            for (p in props) put(p, buildJsonObject { put("type", if (p == "task") "object" else "string") })
        })
        if (required.isNotEmpty()) {
            put("required", JsonArray(required.map { JsonPrimitive(it) }))
        }
        put("additionalProperties", false)
    }

    companion object {
        const val STATE = "ezer_call_state"
        const val DIAL = "ezer_call_dial"
        const val ANSWER = "ezer_call_answer"
        const val HANGUP = "ezer_call_hangup"
        const val TAKEOVER = "ezer_call_takeover"
    }
}
