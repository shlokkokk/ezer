package com.shlok.ezer.core.engine.remote

import com.shlok.ezer.core.agent.TaskState

data class RemoteConversation(
    val id: String,
    val title: String,
    val updatedAtMs: Long,
    val pinnedAtMs: Long? = null,
    val turnCount: Int = 0,
)

data class RemoteConversationPage(
    val id: String,
    val title: String,
    val total: Int,
    val from: Int,
    val turns: List<RemoteTurn>,
)

data class RemoteTurn(
    val index: Int,
    val userText: String,
    val outcome: String? = null,
    val status: String,
    val note: String? = null,
    val runId: String? = null,
    val steers: List<String> = emptyList(),
    val truncated: Boolean = false,
)

data class RemoteRunning(
    val conversationId: String,
    val goal: String,
    val status: String,
    val runId: String? = null,
    val step: Int? = null,
    val progress: String? = null,
    val question: String? = null,
    val options: List<String> = emptyList(),
    val needsYou: Boolean = false,
    val truncated: Boolean = false,
)

interface RemoteCompanion {
    fun conversations(limit: Int): List<RemoteConversation>
    fun conversation(id: String, from: Int, limit: Int): RemoteConversationPage?
    fun running(): List<RemoteRunning>

    companion object {
        const val DEFAULT_LIST = 20
        const val MAX_LIST = 50
        const val DEFAULT_PAGE = 8
        const val MAX_PAGE = 10
        const val TAIL = -1
        const val MAX_USER_TEXT = 2_000
        const val MAX_OUTCOME = 4_000
        const val MAX_NOTE = 500
        const val MAX_STEER = 500
        const val MAX_STEERS = 10
        const val MAX_TITLE = 200
        const val MAX_GOAL = 1_000
        const val MAX_PROGRESS = 500
        const val MAX_RUNNING = 20
    }
}

object RemoteText {
    data class Clipped(val text: String, val truncated: Boolean)

    fun clip(text: String, max: Int): Clipped {
        if (text.length <= max) return Clipped(text, false)
        var cut = max
        if (cut > 0 && Character.isHighSurrogate(text[cut - 1])) cut--
        return Clipped(text.substring(0, cut) + "…", true)
    }
}

object RemoteRunningView {
    fun of(
        conversationId: String,
        goal: String,
        state: TaskState?,
        runId: String? = null,
    ): RemoteRunning {
        val status = RemoteStatus.of(state)
        val clippedGoal = RemoteText.clip(goal, RemoteCompanion.MAX_GOAL)
        var step: Int? = null
        var progress: String? = null
        var question: String? = null
        var options: List<String> = emptyList()
        var needsYou = false
        var truncated = clippedGoal.truncated

        when (state) {
            is TaskState.Running -> {
                step = state.step
                val text = state.narration?.takeIf { it.isNotBlank() } ?: state.note
                if (text.isNotBlank()) {
                    val cp = RemoteText.clip(text, RemoteCompanion.MAX_PROGRESS)
                    progress = cp.text
                    truncated = truncated || cp.truncated
                }
            }
            is TaskState.WaitingInput -> {
                needsYou = true
                val cq = RemoteText.clip(state.prompt, RemoteCompanion.MAX_PROGRESS)
                question = cq.text
                truncated = truncated || cq.truncated
                options = state.options.orEmpty()
            }
            is TaskState.WaitingTakeover -> {
                needsYou = true
                if (state.message.isNotBlank()) {
                    val cp = RemoteText.clip(state.message, RemoteCompanion.MAX_PROGRESS)
                    progress = cp.text
                    truncated = truncated || cp.truncated
                }
            }
            is TaskState.WaitingConfirmation -> {
                needsYou = true
                val app = state.request.app
                if (app.isNotBlank()) {
                    val cp = RemoteText.clip(app, RemoteCompanion.MAX_PROGRESS)
                    progress = cp.text
                    truncated = truncated || cp.truncated
                }
            }
            is TaskState.Held -> {
                needsYou = state.reason.needsYou
                if (state.reason.why.isNotBlank()) {
                    val cp = RemoteText.clip(state.reason.why, RemoteCompanion.MAX_PROGRESS)
                    progress = cp.text
                    truncated = truncated || cp.truncated
                }
            }
            else -> {}
        }
        return RemoteRunning(
            conversationId = conversationId,
            goal = clippedGoal.text,
            status = status,
            runId = runId,
            step = step,
            progress = progress,
            question = question,
            options = options,
            needsYou = needsYou,
            truncated = truncated,
        )
    }
}
