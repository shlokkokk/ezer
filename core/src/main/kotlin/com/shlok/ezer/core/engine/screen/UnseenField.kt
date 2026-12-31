package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.uistate.ActionResult
import com.shlok.ezer.core.screen.uistate.Verification
import com.shlok.ezer.core.screen.uistate.VisibleTextLine

/** Typing where the app does not tell about its fields: only the picture shows whether the text arrived. */
object UnseenField {
    const val POINT_NOT_TYPED: String = "point_not_typed"
    const val NO_FOCUS: String = "no_focus"
    /** A longer text is wrapped and partly misread, so that its two ends have to do. */
    private const val WHOLE = 16
    private const val END = 6

    /** [before], [after]: the lines on the picture, null when it could not be read. [atPoint]: a place was named, and tapped first. */
    fun typed(text: String, before: List<VisibleTextLine>?, after: List<VisibleTextLine>?, changed: Boolean, keyboardUp: Boolean, atPoint: Boolean = false): ActionResult {
        val seen = verify(text, before, after, changed)
        return when {
            seen != Verification.MISMATCH -> ActionResult.Ok(changed = changed, verification = seen, hint = Feedback["type.unseen_pasted"])
            atPoint -> ActionResult.Failed(POINT_NOT_TYPED, Feedback["type.point_not_typed"])
            !keyboardUp -> ActionResult.Failed(NO_FOCUS, Feedback["type.unseen_not_focused"])
            else -> ActionResult.Ok(changed = changed, verification = seen, hint = Feedback["type.unseen_pasted"])
        }
    }

    fun cleared(r: ActionResult, keyboardUp: Boolean, atPoint: Boolean = false): ActionResult = when {
        r !is ActionResult.Ok -> r
        r.changed == false && atPoint -> ActionResult.Failed(POINT_NOT_TYPED, Feedback["clear.point_not_cleared"])
        r.changed == false && !keyboardUp -> ActionResult.Failed(NO_FOCUS, Feedback["clear.unseen_not_focused"])
        else -> r.copy(hint = Feedback["clear.unseen_cleared"])
    }

    /** The tap that should have reached the field opened [pkg]. */
    fun tapSwitched(pkg: String): ActionResult = ActionResult.Failed(POINT_NOT_TYPED, Feedback.format("type.point_switched", "pkg" to pkg))

    fun verify(text: String, before: List<VisibleTextLine>?, after: List<VisibleTextLine>?, changed: Boolean): Verification {
        if (before == null || after == null) return Verification.UNKNOWN
        val typed = key(text)
        val (was, now) = joined(before) to joined(after)
        val parts = if (typed.length <= WHOLE) listOf(typed) else listOf(typed.take(END), typed.takeLast(END))
        return when {
            typed.isNotEmpty() && parts.all { count(now, it) > count(was, it) } -> Verification.MATCH
            !changed && was == now -> Verification.MISMATCH
            else -> Verification.UNKNOWN
        }
    }

    /** The lines that do not stand on the [keyboard]. */
    fun outside(lines: List<VisibleTextLine>, keyboard: List<Int>?): List<VisibleTextLine> {
        if (keyboard?.size != 4) return lines
        return lines.filterNot { l -> l.bounds.size == 4 && (l.bounds[0] + l.bounds[2]) / 2 in keyboard[0]..keyboard[2] && (l.bounds[1] + l.bounds[3]) / 2 in keyboard[1]..keyboard[3] }
    }

    private fun joined(lines: List<VisibleTextLine>) = lines.sortedWith(compareBy({ it.bounds.getOrElse(1) { 0 } }, { it.bounds.getOrElse(0) { 0 } })).joinToString("") { key(it.text) }

    private fun key(text: String) = text.lowercase().filter(Char::isLetterOrDigit)

    private fun count(all: String, part: String): Int = all.split(part).size - 1
}
