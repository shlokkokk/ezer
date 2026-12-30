package com.shlok.ezer.core.engine.memory

import com.shlok.ezer.core.engine.miniapp.PageValues

class TaskMemoryIndex(private val items: List<TaskMemory>) {
    data class Hit(
        val id: String,
        val goal: String,
        val conclusion: String,
        val apps: List<String>,
        val sites: List<String>,
        val createdAt: Long,
        val steps: Int,
    )

    fun search(query: String, app: String?, since: Long?, limit: Int): List<TaskMemory> {
        if (limit <= 0) return emptyList()
        val needle = PageValues.plain(query).trim()
        val appKey = app?.trim()?.takeIf { it.isNotEmpty() }
        return items.asSequence()
            .filter { since == null || it.createdAt >= since }
            .filter { appKey == null || it.apps.contains(appKey) }
            .filter { m ->
                needle.isEmpty() ||
                    PageValues.plain(m.goal).contains(needle, ignoreCase = true) ||
                    m.conclusion.contains(needle, ignoreCase = true) ||
                    m.steps.any { it.label.contains(needle, ignoreCase = true) }
            }
            .sortedByDescending { it.createdAt }
            .take(limit)
            .toList()
    }

    companion object {
        fun hit(m: TaskMemory): Hit = Hit(
            id = m.id,
            goal = m.goal,
            conclusion = m.conclusion,
            apps = m.apps,
            sites = m.sites,
            createdAt = m.createdAt,
            steps = m.steps.size,
        )
    }
}
