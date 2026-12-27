package com.shlok.ezer.core.engine.agent

import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.engine.run.RunInbox
import com.shlok.ezer.core.engine.run.RunProvenance
import com.shlok.ezer.core.engine.run.record.RunEvent

/**
 * Helper routines for preparing opening context, injecting runtime state,
 * and appending queued user steers to conversation history.
 */
object AgentLoopPrep {
    const val STEER_MARKER = "<user_interjection>"

    fun taskSourceNote(provenance: RunProvenance): String? = when (provenance.origin.name) {
        "Mcp" -> "Task source: MCP bridge."
        "Trigger" -> "Task source: scheduled trigger."
        else -> null
    }

    fun prepareOpening(
        goal: String,
        priorTurns: List<String>,
        provenance: RunProvenance,
        contextBuilder: ContextBuilder,
        appCandidates: List<String> = emptyList(),
        emit: (RunEvent) -> Unit = {},
        clock: () -> Long = System::currentTimeMillis,
    ): List<Message> {
        if (priorTurns.isNotEmpty()) {
            val clipped = TokenEstimate.clip(priorTurns.takeLast(5).joinToString("\n"), 2_500)
            contextBuilder.add(ContextKind.PriorTurns, clipped)
        }
        taskSourceNote(provenance)?.let { contextBuilder.add(ContextKind.TaskSource, it) }
        if (appCandidates.isNotEmpty()) {
            emit(RunEvent.State(clock(), AgentLoop.APP_CANDIDATES_STATE, appCandidates.joinToString(",")))
            contextBuilder.add(ContextKind.RuntimeState, "Candidate apps: ${appCandidates.joinToString(", ")}")
        }
        val built = contextBuilder.start()
        val goalMessage = Message(Role.User, listOf(Part.Text(goal)), Author.User)
        return built + goalMessage
    }

    fun appendSteers(
        history: MutableList<Message>,
        steers: List<RunInbox.UserSteer>,
        emit: (RunEvent) -> Unit,
        clock: () -> Long = System::currentTimeMillis,
    ): String? {
        if (steers.isEmpty()) return null
        var latest: String? = null
        for (steer in steers) {
            val text = steer.text.trim()
            if (text.isEmpty()) continue
            history += Message(
                role = Role.User,
                parts = listOf(Part.Text("$STEER_MARKER\n$text")),
                author = Author.User,
            )
            latest = text
            emit(RunEvent.State(clock(), "steer_received", text.take(200)))
        }
        return latest
    }

    fun appendNotice(history: MutableList<Message>, text: String) {
        if (text.isBlank()) return
        history += Message(Role.User, listOf(Part.Text(text)), Author.Ezer)
    }

    fun appendRuntimeState(
        history: MutableList<Message>,
        step: Int,
        maxSteps: Int,
        latestWords: String?,
        progressNote: String? = null,
    ) {
        val stateLine = buildString {
            append("[Runtime state] step=")
            append(step)
            if (maxSteps != Int.MAX_VALUE) {
                append('/').append(maxSteps)
            }
            if (!latestWords.isNullOrBlank()) {
                append(" | user=\"").append(latestWords.take(120)).append('"')
            }
            if (!progressNote.isNullOrBlank()) {
                append(" | ").append(progressNote)
            }
        }
        val part = Part.Text(stateLine)
        val last = history.lastOrNull()
        if (last != null && last.role == Role.User && last.author == Author.Ezer) {
            history[history.lastIndex] = last.copy(parts = last.parts + part)
        } else {
            history += Message(Role.User, listOf(part), Author.Ezer)
        }
    }
}
