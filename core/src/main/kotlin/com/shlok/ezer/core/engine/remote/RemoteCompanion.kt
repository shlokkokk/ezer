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
    val outcome: String,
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
    fun of(conversationId: String, goal: String, state: TaskState, runId: String? = null): RemoteRunning {
        val shownGoal = RemoteText.clip(goal, RemoteCompanion.MAX_GOAL)
        val progress = when (state) {
            is TaskState.Running -> state.narration ?: state.reason ?: state.note
            is TaskState.Held -> state.reason.why.ifBlank { state.reason.code }
            is TaskState.WaitingConfirmation -> state.request.app
            is TaskState.WaitingTakeover -> state.message.ifBlank { state.reason }
            else -> null
        }?.let { RemoteText.clip(it, RemoteCompanion.MAX_PROGRESS) }
        val asking = state as? TaskState.WaitingInput
        val question = asking?.let { RemoteText.clip(it.prompt, RemoteCompanion.MAX_PROGRESS) }
        return RemoteRunning(
            conversationId = conversationId,
            goal = shownGoal.text,
            status = RemoteStatus.of(state),
            runId = runId,
            step = (state as? TaskState.Running)?.step,
            progress = progress?.text,
            question = question?.text,
            options = asking?.options.orEmpty().take(RemoteCompanion.MAX_STEERS),
            needsYou = asking != null || state is TaskState.WaitingConfirmation || state is TaskState.WaitingTakeover ||
                (state as? TaskState.Held)?.reason?.needsYou == true,
            truncated = listOfNotNull(shownGoal, progress, question).any { it.truncated },
        )
    }
}
