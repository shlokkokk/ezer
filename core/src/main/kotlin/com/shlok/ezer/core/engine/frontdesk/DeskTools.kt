package com.shlok.ezer.core.engine.frontdesk

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Talking with the user, or on the phone with someone else for them. */
enum class DeskToolSet { User, Phone }

/** The tools of the front desk. It does no work itself: it starts tasks and talks about them. */
object DeskTools {
    const val DISPATCH = "dispatch_task"
    const val ADD = "add_to_task"
    const val ANSWER = "answer_task"
    const val CANCEL = "cancel_task"
    const val READ_RESULT = "read_task_result"
    const val ASK_OWNER = "ask_owner"
    const val RESULT_OF = "result_of"

    fun specs(set: DeskToolSet): List<JsonObject> = when (set) {
        DeskToolSet.User -> USER
        DeskToolSet.Phone -> PHONE
    }

    /** Whether the result of [DISPATCH] says that everything asked for is under way, with nothing left to tell the user. */
    fun started(result: JsonObject): Boolean {
        fun word(key: String) = (result[key] as? JsonPrimitive)?.content
        return word("status").let { it == "started" || it == "queued" } && word(RESULT_OF) != "not_found"
    }

    private val WORDS = "words" to "The user's exact words, copied verbatim, not rephrased"
    private val EARLIER_RESULT = RESULT_OF to
        "Optional. The task id of a finished task whose result this work needs (to continue from it or act on it). Its result goes along as is, " +
        "and the files it handed to the user (documents and the like) are put into the new work's files; never paste them into words or note."

    private val USER = listOf(
        tool(
            DISPATCH,
            "Start doing something for the user. Use it for every request that needs anything done, never only talked about. " +
                "The work you start runs with far more tools than you have here: it operates apps and the user's accounts on the phone, browses " +
                "the web (search, read pages, download files), runs commands in a Linux environment (shell, curl, Python, Node), reads, " +
                "converts and writes files, and writes, runs and tests code. " +
                "Not having a tool for it here never means it cannot be done: start it. One message is one call, even when it asks for several " +
                "things: the work gets the user's whole message and does all of it. Say what you are about to do, never that it is done: " +
                "nothing has happened yet when you call this.",
            WORDS,
            "note" to "Your own context for the task (what you understood, details agreed earlier). Kept apart from the user's words.",
            "title" to "A short label for the task, a few words, in the user's language: at most 24 characters if it has Chinese, Japanese or " +
                "Korean, otherwise 60. Just the label, never a sentence or a reply.",
            EARLIER_RESULT,
            required = listOf("words", "title"),
        ),
        tool(
            ADD,
            "Pass something more the user said to a task that is still running (an extra requirement or a correction).",
            "task_id" to "The task id returned when the task was started.",
            WORDS,
            EARLIER_RESULT,
            required = listOf("task_id", "words"),
        ),
        tool(
            ANSWER,
            "Answer the question a task is waiting on, with the user's reply. While a task is waiting on the user, their next message is that " +
                "reply, even when it reads like a new request; use this, not dispatch_task.",
            "task_id" to "The task id of the task that asked.",
            WORDS,
            required = listOf("task_id", "words"),
        ),
        tool(
            CANCEL,
            "Stop a task, only when the user asks to stop it in what they just said.",
            "task_id" to "The task id of the task to stop.",
            WORDS,
            required = listOf("task_id", "words"),
        ),
        tool(
            READ_RESULT,
            "Read a finished task's whole result together with the files it handed to the user: text documents come in full, other files by " +
                "name. Use it when the user asks about details that are not in what you see.",
            "task_id" to "The task id of the finished task.",
            required = listOf("task_id"),
        ),
    )

    private val PHONE = listOf(
        tool(
            ASK_OWNER,
            "Ask the phone's owner a question when you are not sure what to say on their behalf; wait for the answer before committing to anything.",
            "question" to "The question for the owner, short and self-contained.",
            required = listOf("question"),
        ),
    )

    /** In the form the voice services take. All arguments are texts. */
    private fun tool(name: String, description: String, vararg arguments: Pair<String, String>, required: List<String>): JsonObject = buildJsonObject {
        put("type", "function")
        put("name", name)
        put("description", description)
        putJsonObject("parameters") {
            put("type", "object")
            putJsonObject("properties") {
                for ((argument, meaning) in arguments) putJsonObject(argument) {
                    put("type", "string")
                    put("description", meaning)
                }
            }
            put("required", JsonArray(required.map(::JsonPrimitive)))
            put("additionalProperties", false)
        }
    }
}
