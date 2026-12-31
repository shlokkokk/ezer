package com.shlok.ezer.core.engine.agent.progress

import com.shlok.ezer.core.engine.knowledge.KnowledgeEntry

/** One part of a task: the word for the small display, the words for the large one, and the app it happens in. */
internal data class Stage(val label: String, val detail: String, val app: String? = null)

/** The names under which a user may speak of an app. */
internal class StageApps private constructor(private val byName: Map<String, App>) {
    private data class App(val id: String, val name: String, val label: String = name, val spoken: List<String> = listOf(name))

    fun idOf(name: String?): String? = byName[name?.lowercase()]?.id

    /**
     * The apps in the order in which [words] wants them used. Empty unless that is certain: at least two apps, each one asked for and not just mentioned,
     * and no word that turns the order round or leaves a choice.
     */
    fun inOrder(words: String): List<Stage> {
        if (words.isBlank() || UNSURE.containsMatchIn(words)) return emptyList()
        val names = byName.keys.filter { words.contains(it, ignoreCase = true) }.sortedByDescending { it.length }
        if (names.isEmpty()) return emptyList()
        val found = Regex(names.joinToString("|", transform = ::alone), RegexOption.IGNORE_CASE).findAll(words)
            .filterNot { it.value.lowercase() in PLAIN_VERBS && VERB_USE.containsMatchIn(words.substring(it.range.last + 1)) }.toList()
        if (found.size < 2 || CHOICE.containsMatchIn(words.substring(found.last().range.last + 1))) return emptyList()

        val before = found.mapIndexed { i, m -> words.substring(if (i == 0) 0 else found[i - 1].range.last + 1, m.range.first) }
        if (before.drop(1).any { it.trim().equals("or", ignoreCase = true) }) return emptyList()
        val onlyNames = before.all(String::isBlank) && words.substring(found.last().range.last + 1).isBlank()
        val wanted = BooleanArray(found.size)
        for ((i, gap) in before.withIndex()) wanted[i] = onlyNames || (i == 0 && gap.isBlank()) || LEADS_TO.containsMatchIn(gap) ||
            // In a list, what counts for the one before counts for this one.
            if (LIST_GAP.matches(gap)) i > 0 && wanted[i - 1] else NEW_CLAUSE.containsMatchIn(gap)

        val apps = found.filterIndexed { i, _ -> wanted[i] }.map { byName.getValue(it.value.lowercase()) }
        return apps.filterIndexed { i, app -> i == 0 || apps[i - 1].id != app.id }.map { Stage(it.label, it.name, it.id) }.takeIf { it.size > 1 }.orEmpty()
    }

    companion object {
        /** Labels that a model may give a stage. They can be seen on a locked phone, so nothing private may be among them. */
        val LABELS = setOf(
            "Tickets", "Book", "Refund", "Rebook", "Reserve", "Find", "Search", "Filter", "Lookup", "Locate", "Pick", "Check", "Compare",
            "Save", "Record", "Plan", "Organize", "Summarize", "Guide",
        )
        private val PLAIN_VERBS = LABELS.map(String::lowercase).toSet()

        /** Known without being installed or described. */
        private val COMMON = listOf(
            App("com.google.android.apps.maps", "Google Maps", "Maps", listOf("Google Maps", "Maps")),
            App("com.ubercab", "Uber"),
            App("com.airbnb.android", "Airbnb"),
            App("com.booking", "Booking.com", "Booking", listOf("Booking.com")),
            App("com.yelp.android", "Yelp"),
            App("com.instagram.android", "Instagram"),
        )

        private fun words(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
        private val UNSURE = words("\\b(?:or|either|whichever|any order|if|instead of|don't|do not|before|earlier)\\b")
        private val CHOICE = words("^\\s*(?:which one|which|pick one|choose one)\\b")
        private val LEADS_TO = words(
            "\\b(?:open|launch|start|visit|check|search|use|using|via|in|on|go to|switch to|back to|then|and then|after that|first|next|finally)\\s+$",
        )
        private val LIST_GAP = words("\\s*(?:→|->|,|\\bthen\\b|\\band then\\b|\\bnext\\b)\\s*")
        private val NEW_CLAUSE = Regex("[,;.!:→]\\s*$")

        /** "Search Google Maps" does not mean an app called Search, "Search and then ..." does. */
        private val VERB_USE = words("^\\s+(?!(?:and|then|to|for|app)\\b)[\\p{L}\\p{N}]")

        private fun Char.isPlain() = code < 128 && isLetterOrDigit()
        private fun alone(name: String) =
            (if (name.first().isPlain()) "(?<![A-Za-z0-9])" else "") + Regex.escape(name) + if (name.last().isPlain()) "(?![A-Za-z0-9])" else ""

        fun of(installed: List<Pair<String, String>>, known: List<KnowledgeEntry>): StageApps {
            val names = LinkedHashMap<String, App>()
            val apps = COMMON + installed.map { (id, name) -> App(id, name) } + known.flatMap { e -> e.packages.map { App(it, e.display) } }
            val shown = installed.toMap()
            for (app in apps.distinctBy { it.id }) {
                val described = known.filter { app.id in it.packages }
                    .flatMap { e -> (e.aliases + e.display).filter { (e.packageAliases[it] ?: e.packages.first()) == app.id } }
                (app.spoken + listOfNotNull(shown[app.id]) + described).filter { it.length > 1 }.forEach { names.putIfAbsent(it.lowercase(), app) }
            }
            return StageApps(names)
        }
    }
}
