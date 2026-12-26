package com.shlok.ezer.core.engine.knowledge

import kotlinx.coroutines.CancellationException

enum class AppKind(val words: List<String>) {
    CALCULATOR(listOf("calculator")),
    CALENDAR(listOf("calendar")),
    CAMERA(listOf("camera")),
    CLOCK(listOf("alarm clock", "alarm", "clock", "timer", "stopwatch")),
    GALLERY(listOf("gallery", "photos")),
    CONTACTS(listOf("contacts", "address book")),
    DIALER(listOf("dialer", "phone app", "make a call")),
    MESSAGES(listOf("sms", "text messages")),
    EMAIL(listOf("email", "mail app", "inbox")),
    BROWSER(listOf("browser")),
    MAPS(listOf("maps app", "map app")),
    MUSIC(listOf("music")),
    FILES(listOf("file manager", "files app")),
    NOTES(listOf("memo", "notes", "note", "notepad")),
    WEATHER(listOf("weather")),
    RECORDER(listOf("voice recorder", "sound recorder")),
}

fun interface AppKindLookup {
    suspend fun holders(kind: AppKind): List<String>
}

object AppCandidates {
    data class Candidate(
        val label: String,
        val pkg: String,
        val kind: AppKind?,
    )

    internal const val MAX_PER_KIND = 3
    internal const val MAX_TOTAL = 5
    private const val HEADER =
        "Installed apps the request may refer to (matched from this phone's app names and the system's default apps; launch one directly, or list apps if none fits): "

    private val INSIDE = setOf("", "'s", "in", "on", "inside")
    private val BEFORE_NAME = setOf("in", "on", "inside")
    private val GENERIC_LABELS = setOf(
        "settings", "camera", "phone", "messages", "files", "music", "videos",
        "themes", "tools", "health", "calendar", "clock", "weather", "notes",
        "gallery", "photos", "email", "maps", "calculator", "recorder",
        "browser", "contacts", "store", "app store", "play store", "wallet", "search",
    )

    private data class Span(
        val start: Int,
        val end: Int,
        val label: String?,
        val pkg: String?,
        val kind: AppKind?,
    ) {
        val length: Int get() = end - start
    }

    suspend fun resolve(
        text: String,
        installed: List<Pair<String, String>>,
        lookup: AppKindLookup?,
        covered: Set<String> = emptySet(),
        otherNames: List<String> = emptyList(),
    ): List<Candidate> {
        val lower = text.lowercase()
        val usable = installed.filter { it.first.trim().length >= 2 }
        val byPkg = HashMap<String, String>(usable.size)
        for ((label, pkg) in usable) {
            byPkg.putIfAbsent(pkg, label)
        }
        val named = usable.filter { it.first.trim().lowercase() !in GENERIC_LABELS }

        val raw = ArrayList<Span>()
        for ((label, pkg) in named) {
            val term = label.trim().lowercase()
            findSpans(lower, term).forEach { (s, e) ->
                raw.add(Span(s, e, label.trim(), pkg, null))
            }
        }
        for (other in otherNames.distinct()) {
            val term = other.trim().lowercase()
            if (term.length < 2) continue
            findSpans(lower, term).forEach { (s, e) ->
                raw.add(Span(s, e, null, null, null))
            }
        }
        for (kind in AppKind.entries) {
            for (word in kind.words) {
                findSpans(lower, word).forEach { (s, e) ->
                    raw.add(Span(s, e, null, null, kind))
                }
            }
        }

        raw.sortWith(
            compareByDescending<Span> { it.length }
                .thenByDescending { it.pkg != null }
                .thenBy { it.start },
        )

        val accepted = ArrayList<Span>()
        for (span in raw) {
            if (accepted.none { it.start < span.end && span.start < it.end }) {
                accepted.add(span)
            }
        }
        accepted.sortBy { it.start }

        val filtered = accepted.filterIndexed { idx, span ->
            if (span.kind == null) return@filterIndexed true
            val prev = accepted.getOrNull(idx - 1)
            val suppressedByPrev = prev != null && prev.kind == null &&
                lower.substring(prev.end, span.start).trim() in INSIDE
            val next = accepted.getOrNull(idx + 1)
            val suppressedByNext = next != null && next.kind == null &&
                lower.substring(span.end, next.start).trim() in BEFORE_NAME
            !suppressedByPrev && !suppressedByNext
        }

        val out = LinkedHashMap<String, Candidate>()
        for (span in filtered) {
            val pkg = span.pkg ?: continue
            val label = span.label ?: continue
            out.putIfAbsent(pkg, Candidate(label, pkg, null))
        }

        val kinds = filtered.mapNotNull { it.kind }.distinct()
        for (kind in kinds) {
            val system = if (lookup != null) {
                try {
                    lookup.holders(kind)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            } else {
                emptyList()
            }.filter { it in byPkg }

            val byName = usable.filter { (label, _) ->
                val l = label.lowercase()
                kind.words.any { l.contains(it) }
            }.map { it.second }

            val combined = (system + byName).distinct()
            if (combined.isEmpty() || combined.size > MAX_PER_KIND) continue
            for (pkg in combined) {
                out.putIfAbsent(pkg, Candidate(byPkg.getValue(pkg), pkg, kind))
            }
        }

        return out.values.filter { it.pkg !in covered }.take(MAX_TOTAL)
    }

    fun line(candidates: List<Candidate>): String? {
        if (candidates.isEmpty()) return null
        return HEADER + candidates.joinToString(" | ") { c ->
            val kind = c.kind
            if (kind == null) {
                "${c.label} (${c.pkg})"
            } else {
                "${c.label} (${c.pkg}, ${kind.name.lowercase().replace('_', ' ')})"
            }
        }
    }

    private fun findSpans(haystack: String, needle: String): List<Pair<Int, Int>> {
        if (needle.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Int, Int>>()
        var from = 0
        while (from <= haystack.length - needle.length) {
            val idx = haystack.indexOf(needle, from)
            if (idx < 0) break
            val end = idx + needle.length
            val leftOk = idx == 0 || !isAsciiAlnum(haystack[idx - 1])
            val rightOk = end == haystack.length || !isAsciiAlnum(haystack[end])
            if (leftOk && rightOk) {
                out.add(idx to end)
            }
            from = idx + 1
        }
        return out
    }

    private fun isAsciiAlnum(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
}
