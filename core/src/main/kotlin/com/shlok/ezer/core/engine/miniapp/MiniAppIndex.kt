package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.engine.prompt.Feedback
import java.util.concurrent.ConcurrentHashMap

/** The mini apps there are, one line each, for the prompt. The ones that matter now come first, and what does not fit is counted. */
object MiniAppIndex {
    const val BUDGET_TOKENS: Int = 600
    const val DESK_BUDGET_TOKENS: Int = 300
    const val FOR_EZER_CHARS: Int = 60
    private const val RECENT_MS = 7L * 24 * 60 * 60 * 1000
    private val SPACE = Regex("\\s+")

    /** For a task. [wrap] is what the prompt puts around it, which counts too. */
    fun render(apps: List<IndexApp>, task: String, nowMs: Long, budgetTokens: Int = BUDGET_TOKENS, wrap: (String) -> String = { it }): String? =
        fitting(apps, task, nowMs, budgetTokens, wrap, "miniapp.index_more") { listOf(it.id, words(it.name), note(it), it.tables.map { (table, rows) -> "$table $rows" }.joinToString(", ")) }

    /** For the chat, which has no use for ids and tables. */
    fun desk(apps: List<IndexApp>, said: String, nowMs: Long, budgetTokens: Int = DESK_BUDGET_TOKENS): String? =
        fitting(apps, said, nowMs, budgetTokens, { it }, "miniapp.desk_index_more") { listOf(words(it.name), note(it)) }

    private fun fitting(apps: List<IndexApp>, said: String, nowMs: Long, budget: Int, wrap: (String) -> String, moreKey: String, fields: (IndexApp) -> List<String>): String? {
        if (apps.isEmpty()) return null
        val lines = sorted(apps, said, nowMs).map { it.foreign to fields(it).filter(String::isNotEmpty).joinToString(" · ") }
        fun first(count: Int): String {
            val (foreign, own) = lines.take(count).partition { it.first }
            val out = own.mapTo(ArrayList()) { it.second }
            // Someone else named and described these, so they are not Ezer's own words.
            if (foreign.isNotEmpty()) out += listOf(Feedback["miniapp.index_foreign"], Untrusted.wrap(foreign.joinToString("\n") { it.second }))
            if (count < lines.size) out += Feedback.format(moreKey, "count" to lines.size - count)
            return out.joinToString("\n")
        }
        var count = 0
        while (count < lines.size && TokenEstimate.of(wrap(first(count + 1))) <= budget) count++
        return first(count)
    }

    /** Named in what the user said, then used within a week, then the rest. */
    private fun sorted(apps: List<IndexApp>, said: String, nowMs: Long): List<IndexApp> {
        val plain = PageValues.plain(said)
        val (named, others) = apps.sortedBy { it.id }.partition { it.name.isNotBlank() && plain.contains(it.name.trim(), ignoreCase = true) }
        val (used, rest) = others.partition { it.usedMs > 0 && nowMs - it.usedMs <= RECENT_MS }
        return named + used.sortedByDescending { it.usedMs } + rest.sortedByDescending { it.updatedMs }
    }

    private fun words(text: String) = text.replace(SPACE, " ").trim()

    private fun note(app: IndexApp): String {
        val text = words(app.forEzer)
        return if (text.codePointCount(0, text.length) <= FOR_EZER_CHARS) text else text.substring(0, text.offsetByCodePoints(0, FOR_EZER_CHARS)) + "…"
    }
}

/** The mini apps for the chat. A version never changes, so its note is read once. */
class DeskApps(private val store: MiniAppStore) {
    private val notes = ConcurrentHashMap<Pair<String, Int>, String>()

    fun list(): List<IndexApp> {
        val apps = store.list()
        notes.keys.retainAll(apps.mapTo(HashSet()) { it.id to it.version })
        return apps.map { app ->
            // One that cannot be read now is tried again next time.
            val note = notes[app.id to app.version] ?: runCatching { store.manifest(app.id, app.version).forEzer }.getOrNull()?.also { notes[app.id to app.version] = it }
            IndexApp(app.id, app.name, note.orEmpty(), emptyMap(), app.usedMs, app.updatedMs, foreign = app.origin != AppOrigin.Own)
        }
    }
}
