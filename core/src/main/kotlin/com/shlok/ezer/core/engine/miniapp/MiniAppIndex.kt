package com.shlok.ezer.core.engine.miniapp

import com.shlok.ezer.core.miniapp.AppOrigin
import com.shlok.ezer.core.miniapp.IndexApp
import com.shlok.ezer.core.model.TokenEstimate
import com.shlok.ezer.core.model.takeWhole
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** Ranks and renders compact mini app indexes for agent and desk prompts. */
object MiniAppIndex {
    const val BUDGET_TOKENS = 600
    const val DESK_BUDGET_TOKENS = 300
    const val FOR_EZER_CHARS = 60
    private const val RECENT_MS = 7L * 24 * 60 * 60 * 1000L

    fun render(
        apps: List<IndexApp>,
        taskText: String,
        nowMs: Long,
        budgetTokens: Int = BUDGET_TOKENS,
        bound: String? = null,
        wrap: (String) -> String = { it },
    ): String {
        if (apps.isEmpty()) return ""
        val ranked = rank(apps, taskText, nowMs, bound)
        val own = ranked.filter { !it.foreign }
        val foreign = ranked.filter { it.foreign }

        val lines = mutableListOf<String>()
        for (a in own) {
            val tables = a.tables.entries.joinToString(", ") { "${it.key}:${it.value}" }
            val desc = a.forEzer.trim().let { if (it.length > FOR_EZER_CHARS) it.takeWhole(FOR_EZER_CHARS) + "…" else it }
            val line = buildString {
                append("- ${a.name} (${a.id})")
                if (desc.isNotEmpty()) append(" · $desc")
                if (tables.isNotEmpty()) append(" [$tables]")
            }
            val candidate = (lines + line).joinToString("\n")
            if (lines.isNotEmpty() && TokenEstimate.of(candidate) > budgetTokens) break
            lines += line
        }

        if (foreign.isNotEmpty()) {
            val foreignLines = mutableListOf<String>()
            for (a in foreign) {
                val desc = a.forEzer.trim().let { if (it.length > FOR_EZER_CHARS) it.takeWhole(FOR_EZER_CHARS) + "…" else it }
                val line = "- ${a.name} (${a.id})" + if (desc.isNotEmpty()) " · $desc" else ""
                val candidate = (lines + foreignLines + line).joinToString("\n")
                if (TokenEstimate.of(candidate) > budgetTokens) break
                foreignLines += line
            }
            if (foreignLines.isNotEmpty()) {
                lines += wrap(foreignLines.joinToString("\n"))
            }
        }
        return lines.joinToString("\n")
    }

    fun desk(
        apps: List<IndexApp>,
        taskText: String,
        nowMs: Long,
        budgetTokens: Int = DESK_BUDGET_TOKENS,
    ): String? {
        if (apps.isEmpty()) return null
        val ranked = rank(apps, taskText, nowMs, bound = null)
        val lines = mutableListOf<String>()
        for (a in ranked) {
            val desc = a.forEzer.trim().let { if (it.length > FOR_EZER_CHARS) it.takeWhole(FOR_EZER_CHARS) + "…" else it }
            val line = if (desc.isNotEmpty()) "${a.name} · $desc" else a.name
            val candidate = (lines + line).joinToString("\n")
            if (lines.isNotEmpty() && TokenEstimate.of(candidate) > budgetTokens) break
            lines += line
        }
        return lines.joinToString("\n").ifEmpty { null }
    }

    private fun rank(apps: List<IndexApp>, taskText: String, nowMs: Long, bound: String?): List<IndexApp> {
        val plain = PageValues.plain(taskText)
        return apps.sortedWith(
            compareBy<IndexApp>(
                { a ->
                    when {
                        bound != null && a.id == bound -> -1
                        a.name.isNotBlank() && plain.contains(a.name.trim(), ignoreCase = true) -> 0
                        nowMs - a.usedMs <= RECENT_MS -> 1
                        else -> 2
                    }
                },
                { a -> if (nowMs - a.usedMs <= RECENT_MS) -a.usedMs else -a.updatedMs },
                { a -> a.id },
            ),
        )
    }
}

/** Cached provider of IndexApp entries backed by MiniAppStore. */
class DeskApps(
    private val store: MiniAppStore,
) {
    private val cache = ConcurrentHashMap<String, Pair<Pair<Long, Long>, IndexApp>>()
    private val zone: ZoneId = ZoneId.systemDefault()

    fun list(): List<IndexApp> {
        val entries = store.list()
        val liveIds = entries.map { it.id }.toSet()
        cache.keys.removeIf { it !in liveIds }
        return entries.map { entry ->
            val dv = store.dataVersion(entry.id)
            val stamp = entry.updatedMs to dv
            val cached = cache[entry.id]
            if (cached != null && cached.first == stamp) {
                cached.second.copy(usedMs = entry.usedMs)
            } else {
                val m = store.manifest(entry.id)
                val counts = if (m != null) runCatching { store.engine(entry.id, zone).counts() }.getOrDefault(emptyMap()) else emptyMap()
                val idx = IndexApp(
                    id = entry.id,
                    name = entry.name,
                    forEzer = m?.forEzer.orEmpty(),
                    tables = counts,
                    usedMs = entry.usedMs,
                    updatedMs = entry.updatedMs,
                    foreign = entry.origin != AppOrigin.Own,
                )
                cache[entry.id] = stamp to idx
                idx
            }
        }
    }
}
