package com.shlok.ezer.core.engine.run.record

import java.time.LocalDate

data class TaskWeek(
    val from: LocalDate,
    val done: Int,
    val failed: Int,
    val stopped: Int,
    val ms: Long,
    val tokens: Long,
) {
    val rate: Double?
        get() {
            val total = done + failed
            return if (total == 0) null else done.toDouble() / total
        }
}

data class TaskWeeks(
    val weeks: List<TaskWeek>,
    val since: LocalDate,
    val cut: Boolean,
) {
    companion object {
        const val SHOWN: Int = 12
    }
}
