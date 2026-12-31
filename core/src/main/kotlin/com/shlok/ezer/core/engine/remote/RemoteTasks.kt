package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.agent.TaskState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object RemoteOwnership {
    const val UNSCOPED = "unscoped"
    const val USB = "usb"
    const val NETWORK = "network"

    fun of(token: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(token.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}

data class RemoteTask(
    val id: String,
    val conversation: String,
    val goal: String,
    val createdAtMs: Long,
    val state: TaskState?,
    val steers: List<RemoteSteer> = emptyList(),
    val runId: String? = null,
    val files: List<TaskFile> = emptyList(),
    val owner: String? = null,
)

data class RemoteTaskPage(
    val tasks: List<RemoteTask>,
    val nextBefore: String? = null,
)

data class RemoteSteer(
    val messageId: String,
    val state: String,
)

sealed interface StartOutcome {
    data class Started(val task: RemoteTask) : StartOutcome
    data class Refused(val message: String) : StartOutcome
}

interface RemoteTasks {
    val fileAccess: RemoteTaskFiles? get() = null
    fun scope(owner: String): RemoteTasks = this
    fun start(goal: String, conversation: String?, requestId: String? = null, attachments: List<String> = emptyList()): StartOutcome
    fun get(id: String): RemoteTask?
    fun list(limit: Int): List<RemoteTask>
    fun page(limit: Int, before: String? = null): RemoteTaskPage = RemoteTaskPage(list(limit), null)
    fun answer(id: String, text: String): Boolean
    fun steer(id: String, text: String): String?
    fun cancel(id: String): Boolean
}

object RemoteStatus {
    const val STARTING = "starting"
    const val RUNNING = "running"
    const val QUEUED = "queued"
    const val PAUSED = "paused"
    const val WAITING_FOR_ANSWER = "waiting_for_answer"
    const val WAITING_ON_PHONE = "waiting_on_phone"
    const val DONE = "done"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"
    const val ON_PHONE_NOTE = "This step needs the user on the phone and cannot be answered remotely. " +
        "Ezer has shown its usual notification there; keep waiting or cancel the task."

    fun of(state: TaskState?): String = when (state) {
        null, is TaskState.Idle -> STARTING
        is TaskState.Running -> RUNNING
        is TaskState.Held -> when {
            state.reason.needsYou -> WAITING_ON_PHONE
            state.reason.queued -> QUEUED
            state.reason.waitingSeat -> RUNNING
            else -> PAUSED
        }
        is TaskState.WaitingInput -> WAITING_FOR_ANSWER
        is TaskState.WaitingTakeover, is TaskState.WaitingConfirmation -> WAITING_ON_PHONE
        is TaskState.Succeeded -> DONE
        is TaskState.Failed -> FAILED
        is TaskState.Cancelled -> CANCELLED
    }

    fun finished(status: String): Boolean =
        status == DONE || status == FAILED || status == CANCELLED

    fun describe(t: RemoteTask): JsonObject = buildJsonObject {
        put("task_id", t.id)
        put("status", of(t.state))
        put("conversation", t.conversation)
        put("goal", t.goal)
        put("started_at_ms", t.createdAtMs)
        t.runId?.let { put("run_id", it) }
        details(t.state)
        if (t.files.isNotEmpty()) put("files", buildJsonArray {
            for (f in t.files) add(buildJsonObject {
                put("id", f.id)
                put("name", f.name)
                put("size", f.size)
                f.sha256?.let { put("sha256", it) }
            })
        })
        put("answerable", t.state is TaskState.WaitingInput)
        if (t.steers.isNotEmpty()) put("steers", buildJsonArray {
            for (st in t.steers) add(buildJsonObject {
                put("message_id", st.messageId)
                put("state", st.state)
            })
        })
    }

    private fun JsonObjectBuilder.details(state: TaskState?) {
        fun text(key: String, value: String?) {
            if (!value.isNullOrBlank()) put(key, value)
        }
        when (state) {
            is TaskState.Running -> {
                put("step", state.step)
                text("progress", state.narration ?: state.reason ?: state.note)
            }
            is TaskState.Held -> {
                put("waiting_for", state.reason.code)
                text("progress", state.reason.why)
                if (state.reason.needsYou) put("note", ON_PHONE_NOTE)
            }
            is TaskState.WaitingInput -> {
                put("question", state.prompt)
                state.options?.takeIf { it.isNotEmpty() }?.let { put("options", texts(it)) }
                put("note", "Ezer is asking a question. Answer this question remotely or on the phone.")
            }
            is TaskState.WaitingConfirmation -> {
                put("waiting_for", "confirmation")
                put("app", state.request.app)
                put("note", ON_PHONE_NOTE)
            }
            is TaskState.WaitingTakeover -> {
                put("waiting_for", "hand_to_user")
                put("reason", state.reason)
                put("message", state.message)
                put("note", ON_PHONE_NOTE)
            }
            is TaskState.Succeeded -> {
                put("answer", state.answer)
                if (state.reviewed) put("verified", state.verified)
                state.note?.let { put("verification_note", it) }
                if (state.unconfirmed.isNotEmpty()) put("unconfirmed", texts(state.unconfirmed))
            }
            is TaskState.Failed -> {
                put("reason", state.reason)
                put("failure_kind", state.kind.name.lowercase())
            }
            null, is TaskState.Idle, is TaskState.Cancelled -> Unit
        }
    }

    private fun texts(values: List<String>) = JsonArray(values.map(::JsonPrimitive))
}
