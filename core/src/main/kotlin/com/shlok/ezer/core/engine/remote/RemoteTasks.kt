package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.agent.TaskState
import kotlinx.serialization.json.JsonObject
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
    const val ON_PHONE_NOTE = "This task is waiting on the phone and cannot be controlled remotely."

    fun of(state: TaskState?): String = when (state) {
        null, is TaskState.Idle -> STARTING
        is TaskState.Running -> RUNNING
        is TaskState.Held -> if (state.reason.queued || state.reason.waitingSeat) QUEUED else PAUSED
        is TaskState.WaitingInput -> WAITING_FOR_ANSWER
        is TaskState.WaitingTakeover, is TaskState.WaitingConfirmation -> WAITING_ON_PHONE
        is TaskState.Succeeded -> DONE
        is TaskState.Failed -> FAILED
        is TaskState.Cancelled -> CANCELLED
    }

    fun finished(status: String): Boolean =
        status == DONE || status == FAILED || status == CANCELLED

    fun describe(t: RemoteTask): JsonObject {
        val status = of(t.state)
        return buildJsonObject {
            put("task_id", t.id)
            put("conversation", t.conversation)
            put("goal", t.goal)
            put("created_at_ms", t.createdAtMs)
            put("status", status)
            t.runId?.let { put("run_id", it) }
            when (val s = t.state) {
                is TaskState.Running -> {
                    put("step", s.step)
                    put("note", s.note)
                }
                is TaskState.WaitingInput -> {
                    put("question", s.prompt)
                    s.options?.let { opts ->
                        put("options", buildJsonArray { opts.forEach { add(JsonPrimitive(it)) } })
                    }
                }
                is TaskState.WaitingTakeover -> {
                    put("waiting_for", "hand_to_user")
                    put("note", ON_PHONE_NOTE)
                }
                is TaskState.WaitingConfirmation -> {
                    put("note", ON_PHONE_NOTE)
                }
                is TaskState.Succeeded -> {
                    put("answer", s.answer)
                    if (s.reviewed) put("verified", s.verified)
                    s.note?.let { put("verification_note", it) }
                }
                is TaskState.Failed -> {
                    put("error", s.reason)
                    put("failure_kind", s.kind.name.lowercase())
                }
                is TaskState.Held -> {
                    if (s.reason.why.isNotBlank()) put("note", s.reason.why)
                }
                else -> {}
            }
            if (t.steers.isNotEmpty()) {
                put("steers", buildJsonArray {
                    for (st in t.steers) {
                        add(buildJsonObject {
                            put("message_id", st.messageId)
                            put("state", st.state)
                        })
                    }
                })
            }
            if (t.files.isNotEmpty()) {
                put("files", buildJsonArray {
                    for (f in t.files) {
                        add(buildJsonObject {
                            put("id", f.id)
                            put("name", f.name)
                            put("size", f.size)
                            f.sha256?.let { put("sha256", it) }
                        })
                    }
                })
            }
        }
    }
}
