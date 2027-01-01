package com.shlok.ezer.core.voice

/**
 * Speech models write something even when nobody spoke: the lines that stood under many of the silent films they learned from.
 * This keeps such a line from becoming a message or a task.
 */
object NothingSaid {
    /** True when nothing in the recording stands out from the room. Anything loud is left to the model. */
    fun silent(pcm: ShortArray): Boolean {
        val levels = pcm.toList().chunked(PART).filter { it.size == PART }.map { part -> kotlin.math.sqrt(part.sumOf { it.toDouble() * it } / PART) }
        if (levels.size < STRETCH) return levels.all { it < FAINT }
        // A knock is one loud part. A word is at least a few in a row.
        val loudest = levels.windowed(STRETCH).maxOf { it.min() }
        if (loudest >= LOUD) return false
        return loudest < maxOf(FAINT, levels.sorted()[levels.size / 5] * STANDS_OUT)
    }

    /** False for a lone "." or "...", which models write for silence. */
    fun hasWords(text: String): Boolean = text.any(Char::isLetterOrDigit)

    /** [text] without the lines nobody said. */
    fun clean(text: String): String = text.trim().split(SENTENCE).filterNot { line -> !hasWords(line) || CREDIT.containsMatchIn(line) || ALONE.matches(line.trim()) }
        .joinToString(" ")

    /** Words that are as often made up as said, so a model that doubts them is believed. */
    fun unsure(text: String): Boolean = DOUBTFUL.matches(text.trim())

    private const val PART = 800
    private const val STRETCH = 3
    private const val LOUD = 640.0
    private const val FAINT = 60.0
    private const val STANDS_OUT = 1.6
    private val SENTENCE = Regex("""(?<=[.!?])\s+|\n+""")
    private val CREDIT = Regex(
        """\b(subtitles?|captions?|untertitel\w*|sous-titr\w*|subt[ií]tul\w*|legendas?|sottotitoli|ondertitel\w*|napisy|transcri\w*)\b.{0,50}\b(amara\.org|castingwords|otter\.ai|zeoranger)""",
        RegexOption.IGNORE_CASE,
    )
    private val ALONE = Regex("""(subtitles by the amara\.org community|(thank you|thanks)( so much| very much)? for watching( (this|the|my) video)?|(please )?(like and )?subscribe( to (my|the|our) channel)?|\[?\(?(blank_audio|silence|music|no speech|inaudible)\)?]?)[.!]*""", RegexOption.IGNORE_CASE)
    private val DOUBTFUL = Regex("""(you|thank you|thanks|bye|bye bye|okay|ok|so|uh|um|hmm|yeah)[.!]*""", RegexOption.IGNORE_CASE)
}
