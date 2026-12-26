package com.shlok.ezer.core.engine.frontdesk

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

enum class DeskToolSet {
    User,
    Phone,
}

object DeskTools {
    const val DISPATCH = "dispatch_task"
    const val ADD = "add_to_task"
    const val ANSWER = "answer_task"
    const val CANCEL = "cancel_task"
    const val READ_RESULT = "read_task_result"
    const val ASK_OWNER = "ask_owner"
    const val RESULT_OF = "result_of"

    fun specs(set: DeskToolSet): List<JsonObject> = when (set) {
        DeskToolSet.User -> listOf(
            dispatchSpec(),
            addSpec(),
            answerSpec(),
            cancelSpec(),
            readResultSpec(),
        )
        DeskToolSet.Phone -> listOf(
            askOwnerSpec(),
        )
    }

    fun started(result: JsonObject): Boolean {
        val status = (result["status"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return false
        return status == "started" || status == "queued"
    }

    private fun toolJson(
        name: String,
        description: String,
        properties: JsonObject,
        required: List<String>,
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put("parameters", buildJsonObject {
            put("type", "object")
            put("properties", properties)
            put("required", JsonArray(required.map(::JsonPrimitive)))
            put("additionalProperties", false)
        })
    }

    private fun prop(type: String, description: String): JsonObject = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    private fun dispatchSpec(): JsonObject = toolJson(
        name = DISPATCH,
        description = "Start a new background task for the user's request.",
        properties = buildJsonObject {
            put("words", prop("string", "The user's own words verbatim, never rephrased."))
            put("title", prop("string", "A short label for the task in the user's language."))
            put("note", prop("string", "Optional context or plan notes for the task."))
            put(RESULT_OF, prop("string", "Optional task_id of a finished task whose full result should be attached."))
        },
        required = listOf("words", "title"),
    )

    private fun addSpec(): JsonObject = toolJson(
        name = ADD,
        description = "Add an extra requirement or correction to a running task.",
        properties = buildJsonObject {
            put("task_id", prop("string", "The id of the task to update."))
            put("words", prop("string", "The user's own words verbatim."))
            put(RESULT_OF, prop("string", "Optional task_id of a finished task whose full result should be attached."))
        },
        required = listOf("task_id", "words"),
    )

    private fun answerSpec(): JsonObject = toolJson(
        name = ANSWER,
        description = "Pass the user's answer to a task that is waiting for input.",
        properties = buildJsonObject {
            put("task_id", prop("string", "The id of the waiting task."))
            put("words", prop("string", "The user's answer verbatim."))
        },
        required = listOf("task_id", "words"),
    )

    private fun cancelSpec(): JsonObject = toolJson(
        name = CANCEL,
        description = "Cancel a task when the user asks to stop it in their current message.",
        properties = buildJsonObject {
            put("task_id", prop("string", "The id of the task to cancel."))
            put("words", prop("string", "The user's current words asking to stop the task."))
        },
        required = listOf("task_id", "words"),
    )

    private fun readResultSpec(): JsonObject = toolJson(
        name = READ_RESULT,
        description = "Read the full answer and documents produced by a finished task.",
        properties = buildJsonObject {
            put("task_id", prop("string", "The id of the finished task."))
        },
        required = listOf("task_id"),
    )

    private fun askOwnerSpec(): JsonObject = toolJson(
        name = ASK_OWNER,
        description = "Ask the phone owner a question and wait for their answer.",
        properties = buildJsonObject {
            put("question", prop("string", "The concise question for the owner."))
        },
        required = listOf("question"),
    )
}
