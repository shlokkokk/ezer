package com.shlok.ezer.task

import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.agent.progress.TaskStage
import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.run.RunOrigin
import com.shlok.ezer.i18n.ToolLabels
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform
import com.shlok.ezer.strings.taskEngine

private val tools by lazy { knownTools() }
private val labels by lazy { ToolLabels(tools) }

internal fun taskChip(origin: RunOrigin, state: TaskState, stage: TaskStage? = null): String? {
    if (origin != RunOrigin.Ui) return null
    val label = when (state) {
        is TaskState.WaitingConfirmation -> S.taskEngine.chatWaitApproval
        is TaskState.WaitingInput -> S.taskEngine.chatWaitAnswer
        is TaskState.WaitingTakeover -> S.taskEngine.chipTakeOver
        is TaskState.Held -> when {
            state.reason.queued -> return null
            state.reason.waitingSeat -> return stage?.chip ?: S.taskEngine.running
            state.reason == TaskGate.LOCKED -> S.taskEngine.waitUnlock
            state.reason.needsYou -> S.taskEngine.screensNeedsYou
            else -> S.taskEngine.chatPaused
        }
        TaskState.Idle, is TaskState.Terminal -> return null
        is TaskState.Running -> return stage?.chip ?: (if (state.step <= 1) S.platform.runtimePreparing else S.taskEngine.running)
    }
    return label
}

/** "1/1" says nothing, so a task of one stage has only its name, when that fits. */
private val TaskStage.chip get() = if (total > 1) compact else compact.removePrefix(ordinal).trim().ifEmpty { null }

internal fun chipDetail(state: TaskState.Running, stage: TaskStage? = null): String {
    if (stage != null) return if (stage.total < 2) stage.detail else "${stage.ordinal} · ${stage.detail}"
    val tool = state.tool
    return when {
        state.progress != null || state.step == 0 -> TaskService.describe(state).second
        tool == null -> S.taskEngine.chipThinking
        else -> S.taskEngine.stepNote(step = state.step, note = state.narration?.takeIf { it.isNotBlank() }
            ?: state.reason?.takeIf { it.isNotBlank() } ?: tools[tool]?.let { labels.label(tool) } ?: S.taskEngine.running)
    }
}
