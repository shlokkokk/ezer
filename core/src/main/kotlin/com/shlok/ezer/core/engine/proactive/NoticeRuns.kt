package com.shlok.ezer.core.engine.proactive

import com.shlok.ezer.core.general.NOTICES_READ
import com.shlok.ezer.core.engine.memory.TaskMemory
import com.shlok.ezer.core.engine.memory.TaskMemoryRecorder
import com.shlok.ezer.core.run.record.RunEvent

object NoticeRuns {
    fun readNotices(events: List<RunEvent>, noticeTurnInContext: Boolean): Boolean =
        noticeTurnInContext || events.any { it is RunEvent.Activity && it.label == NOTICES_READ }

    fun summary(
        task: TaskMemory,
        events: List<RunEvent>,
        noticeTurnInContext: Boolean,
    ): TaskMemory {
        if (!readNotices(events, noticeTurnInContext)) return task
        return task.copy(conclusion = TaskMemoryRecorder.outcome(events))
    }
}
