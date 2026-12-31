package com.shlok.ezer.core.engine.general

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Whether the user asks to have something remembered, changed or forgotten. The words of each language are data, in `asking/memory.json`. */
internal object MemoryWords {
    @Serializable
    private class Entry(
        val language: String, val remember: String, val asksWhatIsKnown: String, val doNotRemember: String, val change: String, val doNotChange: String,
        val delete: String, val doNotDelete: String, val ifISaid: String, val whatWouldYouDo: String,
        val lower: Boolean = false, val anyCase: Boolean = false, val drop: String? = null, val toSpace: String? = null,
        /** Its word for "no" is the English one, so that word alone does not show which language it is. */
        val noIsEnglishToo: Boolean = false,
    )

    private class Words(private val e: Entry) {
        val language get() = e.language
        val noIsEnglishToo get() = e.noIsEnglishToo
        private val drop = e.drop?.let(::Regex)
        private val toSpace = e.toSpace?.let(::Regex)
        private val remember = pattern(e.remember)
        private val asksWhatIsKnown = pattern(e.asksWhatIsKnown)
        private val doNotRemember = pattern(e.doNotRemember)
        private val change = pattern(e.change)
        private val doNotChange = pattern(e.doNotChange)
        private val delete = pattern(e.delete)
        private val doNotDelete = pattern(e.doNotDelete)
        private val ifISaid = pattern(e.ifISaid)
        private val whatWouldYouDo = pattern(e.whatWouldYouDo)

        private fun pattern(text: String) = if (e.anyCase) Regex(text, RegexOption.IGNORE_CASE) else Regex(text)
        private fun Regex.fits(text: String) = containsMatchIn(plain(text))

        /** As the patterns expect it. */
        private fun plain(text: String): String {
            var s = if (e.lower) text.lowercase() else text
            drop?.let { s = it.replace(s, "") }
            toSpace?.let { s = it.replace(s, " ") }
            return s
        }

        fun asksToRemember(said: String) = remember.fits(said) && !asksWhatIsKnown.fits(said)
        fun refusesToRemember(said: String) = doNotRemember.fits(said)
        fun asks(edit: Edit, said: String) = (if (edit == Edit.Update) change else delete).fits(said)
        fun refuses(edit: Edit, said: String) = (if (edit == Edit.Update) doNotChange else doNotDelete).fits(said)

        /** "If I asked you to delete it, what would you do?" */
        fun onlyWonders(said: String) = ifISaid.fits(said) && whatWouldYouDo.fits(said)
    }

    enum class Edit { Update, Delete }

    private val all: List<Words> by lazy {
        val text = checkNotNull(MemoryWords::class.java.getResourceAsStream("/asking/memory.json")).bufferedReader(Charsets.UTF_8).use { it.readText() }
        Json.decodeFromString<List<Entry>>(text).map(::Words)
    }
    private val english get() = all.first()
    val languages: List<String> get() = all.map { it.language }

    private fun String.straight() = replace('’', '\'')

    /** Read as English, a Spanish or Portuguese "no" says nothing of its own. */
    private fun refused(readAsEnglish: Boolean, no: (Words) -> Boolean) = all.any { !(readAsEnglish && it.noIsEnglishToo) && no(it) }

    /** [clause] is one clause of what the user said, so that "don't save this, but remember that" is two answers. */
    fun asksToRemember(clause: String): Boolean {
        val said = clause.straight()
        return all.any { it.asksToRemember(said) } && !refused(english.asksToRemember(said)) { it.refusesToRemember(said) }
    }

    /** [quote] asks for the change, and none of the [messages] it stands in takes it back or only wonders about it. */
    fun asksFor(edit: Edit, quote: String, messages: List<String>): Boolean {
        val said = quote.straight()
        if (messages.isEmpty() || all.none { it.asks(edit, said) }) return false
        val readAsEnglish = english.asks(edit, said)
        return messages.map { it.straight() }.none { m -> refused(readAsEnglish) { it.refuses(edit, m) } || all.any { it.onlyWonders(m) } }
    }
}
