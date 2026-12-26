package com.shlok.ezer.core.engine.proactive

object CatchUp {
    fun select(
        active: List<NoticeRecord>,
        enabledAtMs: Long,
        lastLockedAtMs: Long,
    ): List<NoticeRecord> {
        val floor = maxOf(enabledAtMs, lastLockedAtMs)
        return active.filter { it.postedAtMs > floor }.sortedBy { it.postedAtMs }
    }
}
