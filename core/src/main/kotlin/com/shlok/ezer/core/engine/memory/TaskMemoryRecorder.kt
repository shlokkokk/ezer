package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.model.takeWhole
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.PlaceKind

object TaskMemoryRecorder {
    private const val SITE_PREFIX = "Site "
    private const val GOAL_MAX = 120
    private const val CONCLUSION_MAX = 200
    private const val LABEL_MAX = 200
    private const val DETAIL_MAX = 800
    private const val STEP_MAX = 60
    private const val APP_MAX = 8
    private const val SITE_MAX = 8

    fun record(
        goal: String,
        events: List<RunEvent>,
        now: Long,
        id: String,
        label: (String) -> String = { it },
        appLabel: (String) -> String = { it },
    ): TaskMemory? {
        val acts = events.filterIsInstance<RunEvent.Activity>()
        if (acts.isEmpty()) return null
        val hasAction = acts.any { it.kind != "observe" }
        if (!hasAction && acts.size < 2) return null

        val readsByStep = events.filterIsInstance<RunEvent.Observed>()
            .filter { it.kind == ObsKind.Read.wire }
            .groupBy { it.step }
            .mapValues { (_, list) -> list.joinToString("\n") { it.text }.trim() }

        val steps = ArrayList<TaskMemoryStep>()
        var lastObserveLine: String? = null
        val sorted = acts.sortedBy { it.step }
        for (a in sorted) {
            val where = a.target?.let { t ->
                if (t.startsWith(SITE_PREFIX)) t else appLabel(t)
            }
            val what = listOfNotNull(
                label(a.label).takeIf { it.isNotBlank() },
                where?.takeIf { it.isNotBlank() },
                a.title?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            val tags = ArrayList<String>(2)
            if (a.outward && !a.failed) tags.add("sent outward")
            if (a.failed) tags.add("failed")
            val line = "Step ${a.step} $what" + if (tags.isEmpty()) "" else " (${tags.joinToString(", ")})"
            if (a.kind == "observe") {
                if (line == lastObserveLine) continue
                lastObserveLine = line
            } else {
                lastObserveLine = null
            }
            val detail = readsByStep[a.step].orEmpty()
            steps.add(TaskMemoryStep(a.atMs, clip(line, LABEL_MAX), clip(detail, DETAIL_MAX)))
            if (steps.size >= STEP_MAX) break
        }
        if (steps.isEmpty()) return null

        val apps = acts.mapNotNull { it.target }
            .filter { it.isNotBlank() && !it.startsWith(SITE_PREFIX) }
            .distinct()
            .take(APP_MAX)
        val sitesFromActs = acts.mapNotNull { it.target }
            .filter { it.startsWith(SITE_PREFIX) }
            .map { it.removePrefix(SITE_PREFIX).trim() }
            .filter { it.isNotEmpty() }
        val sitesFromObs = events.filterIsInstance<RunEvent.Observed>()
            .mapNotNull { it.place }
            .filter { it.kind == PlaceKind.Site }
            .map { it.name.trim() }
            .filter { it.isNotEmpty() }
        val sites = (sitesFromActs + sitesFromObs).distinct().take(SITE_MAX)

        return TaskMemory(
            id = id,
            goal = clip(goal.trim(), GOAL_MAX),
            conclusion = clip(conclusion(events), CONCLUSION_MAX),
            apps = apps,
            sites = sites,
            createdAt = now,
            steps = steps,
        )
    }

    fun outcome(events: List<RunEvent>): String = conclusion(events, text = false)

    private fun conclusion(events: List<RunEvent>, text: Boolean = true): String {
        val judged = events.filterIsInstance<RunEvent.OutcomeJudged>().lastOrNull()
        if (judged != null) {
            val word = when (judged.outcome) {
                "done" -> "Done"
                "partial" -> "Partly done"
                "not_possible" -> "Not done"
                else -> ""
            }
            if (!text) return word
            val reason = judged.reason.trim()
            return if (word.isEmpty()) reason else if (reason.isEmpty()) word else "$word: $reason"
        }
        val ended = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull() ?: return ""
        val word = when (ended.outcome) {
            "succeeded" -> "Completed"
            "unverified" -> "Completed (unverified)"
            "failed" -> "Failed"
            "cancelled" -> "Cancelled"
            "error" -> "Error"
            else -> ""
        }
        if (!text) return word
        val reason = ended.answerOrReason.trim()
        return if (word.isEmpty()) reason else if (reason.isEmpty()) word else "$word: $reason"
    }

    private fun clip(s: String, max: Int): String =
        if (s.length <= max) s else s.takeWhole(max) + "…"
}
