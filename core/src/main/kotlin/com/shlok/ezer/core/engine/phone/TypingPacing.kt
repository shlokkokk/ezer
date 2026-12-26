package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.screen.uistate.TextField
import kotlin.random.Random
import kotlinx.coroutines.delay

/** Writes a text into a field bit by bit. Without [random] all at once. */
class TypingPacing(private val random: Random?, val limits: Limits = Limits()) {
    data class Limits(
        val latinMs: LongRange = 60L..170L,
        /** For each character of a language that is typed with a conversion, which puts in a word at a time. */
        val cjkMs: LongRange = 160L..380L, val cjkGroup: IntRange = 1..3,
        val pauseChance: Double = 0.05, val pauseMs: LongRange = 300L..900L,
        /** A long text goes in bigger bits, and faster. */
        val maxSteps: Int = 40, val maxTotalMs: Long = 6_000,
    ) {
        companion object {
            val CAREFUL: Limits = Limits(90L..230L, 220L..520L, pauseChance = 0.1, pauseMs = 500L..1_400L, maxSteps = 60, maxTotalMs = 12_000)
        }
    }

    /** After [delayMs] the text is there up to [end]. */
    data class Step(val end: Int, val delayMs: Long)

    val paced: Boolean get() = random != null

    fun plan(text: String): List<Step> {
        val r = random ?: return listOf(Step(text.length, 0))
        val starts = units(text) + text.length
        val single = ArrayList<Step>()
        var at = 0
        while (at < starts.lastIndex) {
            val from = at
            if (isCjk(text, starts[at])) {
                val most = r.nextInt(limits.cjkGroup.first, limits.cjkGroup.last + 1)
                while (at < starts.lastIndex && at - from < most && isCjk(text, starts[at])) at++
            } else at++
            val range = if (isCjk(text, starts[from])) limits.cjkMs else limits.latinMs
            single += Step(starts[at], (from until at).sumOf { r.within(range) } + thinking(r, text.codePointAt(starts[from])))
        }
        return shorter(joined(single))
    }

    /** At the end of a word or sentence people think twice as often. */
    private fun thinking(r: Random, code: Int): Long {
        val chance = limits.pauseChance * if (Character.isWhitespace(code) || isPunctuation(code)) 2 else 1
        return if (r.nextDouble() < chance) r.within(limits.pauseMs) else 0
    }

    private fun joined(steps: List<Step>): List<Step> {
        if (steps.size <= limits.maxSteps) return steps
        val each = (steps.size + limits.maxSteps - 1) / limits.maxSteps
        return steps.chunked(each) { part -> Step(part.last().end, part.sumOf { it.delayMs }) }
    }

    private fun shorter(steps: List<Step>): List<Step> {
        val total = steps.sumOf { it.delayMs }
        return if (total <= limits.maxTotalMs) steps else steps.map { it.copy(delayMs = it.delayMs * limits.maxTotalMs / total) }
    }

    /** A web field may only take a whole text, and a secret one cannot be read back to see how far it is. */
    fun forField(web: Boolean, secret: Boolean): TypingPacing = if (web || secret) Instant else this

    /** Everything but the last bit, which the caller writes together with its own checks. False: the field does not take a text bit by bit. */
    suspend fun leadIn(field: TextField, text: String, sleep: suspend (Long) -> Unit = { delay(it) }): Boolean {
        if (!paced) return false
        val steps = plan(text)
        for ((i, step) in steps.withIndex()) {
            sleep(step.delayMs)
            if (i == steps.lastIndex) break
            val part = text.substring(0, step.end)
            if (!field.write(part) || field.read() != part) return false
        }
        return true
    }

    companion object {
        val Instant: TypingPacing = TypingPacing(null)

        fun human(random: Random = Random.Default, limits: Limits = Limits()): TypingPacing = TypingPacing(random, limits)

        /** Where each character starts that a person sees as one. */
        internal fun units(text: String): List<Int> {
            val starts = ArrayList<Int>()
            var i = 0
            var joins = false
            var halfFlag = false
            while (i < text.length) {
                val code = text.codePointAt(i)
                val flag = code in FLAG_LETTERS
                if (i == 0 || !(joins || attaches(code) || flag && halfFlag)) starts += i
                halfFlag = flag && !halfFlag
                joins = code == JOINER
                i += Character.charCount(code)
            }
            return starts
        }

        private fun attaches(code: Int): Boolean = code == JOINER || code in SKIN_TONES || code in TAGS ||
            Character.getType(code).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.ENCLOSING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() }

        private fun isCjk(text: String, at: Int): Boolean = Character.UnicodeScript.of(text.codePointAt(at)) in CJK

        private fun isPunctuation(code: Int): Boolean = when (Character.getType(code).toByte()) {
            Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
            Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION -> true
            else -> false
        }

        private val CJK = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL, Character.UnicodeScript.BOPOMOFO)
        private const val JOINER = 0x200D
        private val SKIN_TONES = 0x1F3FB..0x1F3FF
        private val FLAG_LETTERS = 0x1F1E6..0x1F1FF
        /** What the flags of England, Scotland and Wales are spelled with. */
        private val TAGS = 0xE0020..0xE007F
    }
}
