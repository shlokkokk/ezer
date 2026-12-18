package com.shlok.ezer.core.learn.knowledge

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
    data class Candidate(val label: String, val pkg: String, val kind: AppKind?)

    
    internal const val MAX_PER_KIND = 3
    internal const val MAX_TOTAL = 5
    private const val HEADER = "Installed apps the request may refer to (matched from this phone's app names and the system's default apps; " +
        "launch one directly, or list apps if none fits): "

    private data class Span(val start: Int, val end: Int, val label: String?, val pkg: String?, val kind: AppKind?)

    
    suspend fun resolve(
        text: String, installed: List<Pair<String, String>>, lookup: AppKindLookup?, covered: Set<String> = emptySet(),
        otherNames: List<String> = emptyList(),
    ): List<Candidate> {
        val t = text.lowercase()
        val labels = installed.filter { it.second.trim().length >= 2 }
        val named = labels.filter { it.second.trim().lowercase() !in GENERIC_LABELS }
        val raw = mutableListOf<Span>()
        named.forEach { (pkg, label) ->
            val term = label.trim().lowercase()
            occurrences(t, term).forEach { raw += Span(it, it + term.length, label.trim(), pkg, null) }
        }
        otherNames.map { it.trim().lowercase() }.filter { it.length >= 2 }.distinct()
            .forEach { n -> occurrences(t, n).forEach { raw += Span(it, it + n.length, null, null, null) } }
        AppKind.entries.forEach { k -> k.words.forEach { w -> w.lowercase().let { term -> occurrences(t, term).forEach { raw += Span(it, it + term.length, null, null, k) } } } }
        val accepted = mutableListOf<Span>()
        for (s in raw.sortedWith(compareBy({ -(it.end - it.start) }, { it.pkg == null }, { it.start }))) {
            if (accepted.any { it.start < s.end && s.start < it.end }) continue
            accepted += s
        }
        val kept = accepted.filter { s ->
            s.kind == null || accepted.none { name ->
                name.kind == null && (name.end <= s.start && t.substring(name.end, s.start).trim() in INSIDE ||
                    s.end <= name.start && t.substring(s.end, name.start).trim() in BEFORE_NAME)
            }
        }

        val out = LinkedHashMap<String, Candidate>()
        kept.filter { it.pkg != null }.sortedBy { it.start }
            .forEach { out.putIfAbsent(it.pkg!!, Candidate(it.label!!, it.pkg, null)) }
        val byPkg = installed.toMap()
        for (kind in kept.mapNotNull { it.kind }.distinct()) {
            val system = try {
                lookup?.holders(kind).orEmpty()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }.filter { it in byPkg }
            val byName = labels.filter { (_, l) -> kind.words.any { w -> l.trim().lowercase().contains(w.lowercase()) } }.map { it.first }
            val pkgs = (system + byName).distinct()
            if (pkgs.isEmpty() || pkgs.size > MAX_PER_KIND) continue
            pkgs.forEach { out.putIfAbsent(it, Candidate(byPkg.getValue(it), it, kind)) }
        }
        return out.values.filter { it.pkg !in covered }.take(MAX_TOTAL)
    }

    
    fun line(candidates: List<Candidate>): String? {
        if (candidates.isEmpty()) return null
        return HEADER + candidates.joinToString(" | ") { c ->
            "${c.label} (${c.pkg}" + (c.kind?.let { ", ${it.name.lowercase().replace('_', ' ')}" } ?: "") + ")"
        }
    }

    private fun occurrences(text: String, term: String): List<Int> {
        if (term.isEmpty()) return emptyList()
        val out = mutableListOf<Int>()
        var from = 0
        while (true) {
            val i = text.indexOf(term, from)
            if (i < 0) return out
            val before = text.getOrNull(i - 1)
            val after = text.getOrNull(i + term.length)
            val leftOk = !term.first().isAsciiAlnum() || before == null || !before.isAsciiAlnum()
            val rightOk = !term.last().isAsciiAlnum() || after == null || !after.isAsciiAlnum()
            if (leftOk && rightOk) out += i
            from = i + 1
        }
    }

    
    private val INSIDE = setOf("", "'s", "in", "on", "inside")
    /** "the notes in Instagram", "a note on Instagram": the word belongs to the named app. */
    private val BEFORE_NAME = setOf("in", "on", "inside")

    private fun Char.isAsciiAlnum() = this in 'a'..'z' || this in '0'..'9'

    
    private val GENERIC_LABELS = setOf(
        "settings", "camera", "phone", "messages", "files", "music", "videos", "themes", "tools", "health",
        "calendar", "clock", "weather", "notes", "gallery", "photos", "email", "maps", "calculator", "recorder", "browser",
        "contacts", "store", "app store", "play store", "wallet", "search",
    )
}
