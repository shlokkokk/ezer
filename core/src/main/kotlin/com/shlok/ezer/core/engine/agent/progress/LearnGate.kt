package com.shlok.ezer.core.engine.agent.progress

import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.engine.screen.user.UserScreenMessage

/** What Ezer may learn from: only from tasks that are done without a doubt. */
object LearnGate {
    fun done(end: TaskState, outcome: RunOutcome): Boolean =
        outcome == RunOutcome.Done && (end as? TaskState.Succeeded)?.let { it.unconfirmed.isEmpty() && !it.doubtful } == true

    /** A task about what was on the user's screen just then has no way that could be gone again. */
    fun shouldSaveRoute(routesOn: Boolean, end: TaskState, outcome: RunOutcome, runId: String?, goal: String): Boolean =
        routesOn && runId != null && done(end, outcome) && !UserScreenMessage.has(goal)
}
