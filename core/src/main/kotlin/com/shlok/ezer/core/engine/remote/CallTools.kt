package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.calls.PhoneCallPort
import com.shlok.ezer.core.calls.PhoneCallScene
import com.shlok.ezer.core.calls.PhoneCallTask
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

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
                val taskExtra = obj.keys - setOf("goal", "questions", "context", "constraints", "scene")
                if (taskExtra.isNotEmpty()) {
                    throw RemoteToolError("Unexpected task arguments: ${taskExtra.joinToString(", ")}")
                }
                val goal = (obj["goal"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                    ?.takeIf { it.isNotEmpty() && it.length <= 500 }
                    ?: throw RemoteToolError("task.goal is required")
                val questions = if ("questions" in obj) {
                    val arr = obj["questions"] as? JsonArray ?: throw RemoteToolError("task.questions must be an array")
                    if (arr.size > 8) throw RemoteToolError("task.questions has more than 8 items")
                    arr.map { el ->
                        (el as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
                            ?: throw RemoteToolError("task.questions items must be strings")
                    }
                } else {
                    emptyList()
                }
                val context = if ("context" in obj) {
                    val s = (obj["context"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?: throw RemoteToolError("task.context must be a string")
                    if (s.length > 1000) throw RemoteToolError("task.context is too long")
                    s
                } else {
                    ""
                }
                val constraints = if ("constraints" in obj) {
                    val s = (obj["constraints"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?: throw RemoteToolError("task.constraints must be a string")
                    if (s.length > 1000) throw RemoteToolError("task.constraints is too long")
                    s
                } else {
                    ""
                }
                val scene = if ("scene" in obj) {
                    val s = (obj["scene"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?: throw RemoteToolError("task.scene must be a string")
                    PhoneCallScene.entries.firstOrNull { it.id == s }
                        ?: throw RemoteToolError("Invalid task.scene")
                } else {
                    null
                }
                PhoneCallTask(goal = goal, questions = questions, context = context, constraints = constraints, scene = scene)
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
            for (p in props) {
                if (p == "task") {
                    putJsonObject("task") {
                        put("type", "object")
                        putJsonObject("properties") {
                            putJsonObject("goal") { put("type", "string") }
                            putJsonObject("questions") {
                                put("type", "array")
                                put("maxItems", 8)
                                putJsonObject("items") { put("type", "string") }
                            }
                            putJsonObject("context") { put("type", "string"); put("maxLength", 1000) }
                            putJsonObject("constraints") { put("type", "string"); put("maxLength", 1000) }
                            putJsonObject("scene") {
                                put("type", "string")
                                putJsonArray("enum") {
                                    for (s in PhoneCallScene.entries) add(JsonPrimitive(s.id))
                                }
                            }
                        }
                        putJsonArray("required") { add(JsonPrimitive("goal")) }
                        put("additionalProperties", false)
                    }
                } else {
                    put(p, buildJsonObject { put("type", "string") })
                }
            }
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
