package com.shlok.ezer.core.miniapp

import com.shlok.ezer.core.model.TokenEstimate
import com.shlok.ezer.core.prompt.Feedback
import com.shlok.ezer.core.screen.observation.Untrusted
import java.util.concurrent.ConcurrentHashMap

object MiniAppIndex {
    const val BUDGET_TOKENS = 600

    
    const val DESK_BUDGET_TOKENS = 300
    const val FOR_EZER_CHARS = 60
    private const val RECENT_MS = 7L * 24 * 3600 * 1000
    private val SPACES = Regex("\\s+")

    
    fun render(
        apps: List<IndexApp>,
        task: String,
        nowMs: Long,
        budgetTokens: Int = BUDGET_TOKENS,
        @Suppress("UNUSED_PARAMETER") bound: String? = null,
        wrap: (String) -> String = { it },
    ): String? {
        return fit(apps, task, nowMs, budgetTokens, wrap) { kept, dropped -> text(kept, dropped, ::line, "miniapp.index_more") }
    }

    
    fun desk(apps: List<IndexApp>, said: String, nowMs: Long, budgetTokens: Int = DESK_BUDGET_TOKENS): String? =
        fit(apps, said, nowMs, budgetTokens, { it }) { kept, dropped -> text(kept, dropped, ::deskLine, "miniapp.desk_index_more") }

    private fun fit(apps: List<IndexApp>, task: String, nowMs: Long, budgetTokens: Int, wrap: (String) -> String,
        text: (List<IndexApp>, Int) -> String): String? {
        if (apps.isEmpty()) return null
        val ordered = apps.sortedWith(order(task, nowMs))
        val kept = mutableListOf<IndexApp>()
        for (app in ordered) {
            val trial = kept + app
            if (TokenEstimate.of(wrap(text(trial, ordered.size - trial.size))) > budgetTokens) break
            kept += app
        }
        return text(kept, ordered.size - kept.size)
    }

    private fun order(said: String, nowMs: Long): Comparator<IndexApp> {
        val task = PageValues.plain(said)
        fun rank(a: IndexApp) = when {
            a.name.isNotBlank() && task.contains(a.name.trim(), ignoreCase = true) -> 0
            a.usedMs > 0 && nowMs - a.usedMs <= RECENT_MS -> 1
            else -> 2
        }
        fun recency(a: IndexApp) = when (rank(a)) {
            1 -> -a.usedMs
            2 -> -a.updatedMs
            else -> 0L
        }
        return compareBy<IndexApp>({ rank(it) }, { recency(it) }, { it.id })
    }

    
    private fun text(kept: List<IndexApp>, dropped: Int, line: (IndexApp) -> String, moreKey: String): String {
        val foreign = kept.filter { it.foreign }.map(line)
        return buildList {
            addAll(kept.filterNot { it.foreign }.map(line))
            if (foreign.isNotEmpty()) {
                add(Feedback["miniapp.index_foreign"])
                add(Untrusted.wrap(foreign.joinToString("\n")))
            }
            if (dropped > 0) add(Feedback.format(moreKey, "count" to dropped))
        }.joinToString("\n")
    }

    
    private fun line(app: IndexApp): String {
        val tables = app.tables.entries.joinToString(", ") { (t, n) -> "$t $n" }
        return listOf(app.id, flat(app.name), clip(flat(app.forEzer)), tables).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    
    private fun deskLine(app: IndexApp): String =
        listOf(flat(app.name), clip(flat(app.forEzer))).filter { it.isNotEmpty() }.joinToString(" · ")

    private fun flat(s: String) = s.replace(SPACES, " ").trim()

    
    private fun clip(s: String): String {
        if (s.codePointCount(0, s.length) <= FOR_EZER_CHARS) return s
        return s.substring(0, s.offsetByCodePoints(0, FOR_EZER_CHARS)) + "…"
    }
}

class DeskApps(private val store: MiniAppStore) {
    private val forEzer = ConcurrentHashMap<Pair<String, Int>, String>()

    fun list(): List<IndexApp> {
        val entries = store.list()
        forEzer.keys.retainAll(entries.mapTo(HashSet()) { it.id to it.version })
        return entries.map { e ->
            val key = e.id to e.version
            val note = forEzer[key]
                ?: runCatching { store.manifest(e.id, e.version).forEzer }.getOrNull()?.also { forEzer[key] = it }
            IndexApp(e.id, e.name, note.orEmpty(), emptyMap(), e.usedMs, e.updatedMs, foreign = e.origin != AppOrigin.Own)
        }
    }
}
