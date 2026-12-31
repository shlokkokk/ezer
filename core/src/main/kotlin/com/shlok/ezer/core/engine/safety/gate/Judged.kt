package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.engine.screen.ElementContext
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.gate.LabelText
import com.shlok.ezer.core.safety.gate.area
import com.shlok.ezer.core.safety.gate.contains
import com.shlok.ezer.core.safety.gate.height
import com.shlok.ezer.core.safety.gate.inside
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement

/** The words at the end of a resource id: "com.app:id/btnSend_large" has btn, send and large. */
internal object ResourceNames {
    private val HUMP = Regex("([a-z0-9])([A-Z])")

    fun words(id: String): List<String> = id.substringAfterLast('/').replace(HUMP, "$1_$2").lowercase().split('_', '-', '.')
    fun action(id: String): IrrevAction? = words(id).firstNotNullOfOrNull(DetectorWords.RESOURCE::get)
}

/** A screen while a step is judged on it: what lies where, and what each part would do. */
internal class Judged(val screen: ScreenSnapshot) {
    val money = MoneyPage(screen)

    /** What a finger at this point presses: the smallest thing that can be pressed, else the smallest thing. */
    fun at(x: Int, y: Int): UiElement? {
        val under = screen.elements.filter { contains(it, x, y) }
        return under.filter { it.clickable }.minByOrNull(::area) ?: under.minByOrNull(::area)
    }

    fun row(y: Int): List<UiElement> =
        screen.elements.filter { it.bounds.size == 4 && y in it.bounds[1]..it.bounds[3] && height(it) <= ROW_HEIGHT && it.name.isNotBlank() && !it.editable }

    fun label(e: UiElement): String = e.name.trim().ifEmpty { e.resourceId ?: e.ref }

    fun byName(e: UiElement): Irreversible? = ButtonWords.action(e.name, money, e)?.let { Irreversible(it, e.name.trim()) }

    fun nameless(e: UiElement): Boolean = e.name.isBlank() && parts(e).isEmpty()

    /** Icons at the top go back or close. The one that pays is down where the thumb is. */
    fun isWordlessPayButton(e: UiElement): Boolean =
        e.clickable && !e.scrollable && e.bounds.size == 4 && e.bounds[1] >= LOWER_HALF && nameless(e) && !edits(e) && money.asksForMoney

    /** What pressing [e] does. An area without a name does what the texts in it say, one with a name still pays when a button in it does. */
    fun hit(e: UiElement): Irreversible? {
        val named = e.name.isNotBlank()
        for (x in if (named) listOf(e) else listOf(e) + parts(e)) {
            if (onlyEdits(x)) continue
            byName(x)?.let { return it }
            x.resourceId?.let { id -> ResourceNames.action(id)?.let { return Irreversible(it, id) } }
        }
        return if (named) parts(e).firstNotNullOfOrNull { x -> spends(x)?.let { Irreversible(it, x.name.trim()) } } else null
    }

    /** The texts within a button. */
    private fun parts(e: UiElement): List<UiElement> =
        if (e.clickable) screen.elements.filter { it !== e && !it.clickable && !it.editable && it.name.isNotBlank() && inside(it, e) } else emptyList()

    /** A short label that costs money. A longer text in the same place only describes something. */
    private fun spends(e: UiElement): IrrevAction? =
        if (ButtonWords.wordCount(LabelText.plain(e.name)) > SHORT_LABEL) null else ButtonWords.action(e.name, money, e)?.takeIf { it == IrrevAction.pay || it == IrrevAction.order }

    /** Pressing it changes a text that is not sent yet. */
    fun onlyEdits(e: UiElement): Boolean = edits(e) && !posesAsField(e)

    /** A page can call its "Pay now" button a text field. */
    private fun posesAsField(e: UiElement): Boolean =
        e.editable && !e.hint && spends(e) != null && MoneyPage(screen.copy(elements = screen.elements.filter { it !== e })).asksForMoney

    fun edits(e: UiElement): Boolean {
        if (e.editable || NumericKeypadEditing.edits(e, screen)) return true
        if (e.bounds.size != 4) return false
        val word = e.name.filterNot(Char::isWhitespace).lowercase()
        val clears = word in CLEARS || e.resourceId?.let { "clear" in ResourceNames.words(it) } == true
        val bare = word.isEmpty() && e.resourceId?.let(ResourceNames::action) == null
        if (!clears && !bare) return false
        val fields = screen.elements.filter { it.editable && it !== e && it.bounds.size == 4 }
        val middle = (e.bounds[1] + e.bounds[3]) / 2
        return fields.any { f ->
            inside(e, f) || clears && middle in f.bounds[1]..f.bounds[3] && e.bounds[0] in f.bounds[0] - BESIDE..f.bounds[2] + BESIDE
        }
    }

    /** Enter in it looks something up. A field beside a send button does not, whatever it says of itself. */
    fun searches(field: UiElement): Boolean {
        if (ElementContext.row(field, screen).any { it.clickable && !it.editable && ButtonWords.sends(it.name) }) return false
        if (field.searchField || "search" in field.role.lowercase()) return true
        val hint = hintOf(field).lowercase()
        if (SEARCH_HINT.containsMatchIn(hint) && !WRITING_HINT.containsMatchIn(hint)) return true
        if (field.resourceId?.let { "search" in ResourceNames.words(it) } == true) return true
        if (field.bounds.size != 4) return false
        return screen.elements.any { b ->
            b !== field && b.clickable && !b.editable && b.bounds.size == 4 && (b.bounds[1] + b.bounds[3]) / 2 in field.bounds[1]..field.bounds[3] &&
                b.name.filterNot(Char::isWhitespace).lowercase() in SEARCH_BUTTONS
        }
    }

    /** A field for a card. What was typed is no name of it, so a text with digits does not count. */
    fun asksForCard(field: UiElement): Boolean {
        val name = field.name.takeIf { field.hint || it.none(Char::isDigit) }.orEmpty()
        val id = field.resourceId?.let(ResourceNames::words).orEmpty().joinToString(" ")
        return DetectorWords.PAY_FIELD.containsMatchIn("$name | ${field.placeholder.orEmpty()} | $id")
    }

    private fun hintOf(field: UiElement) = (if (field.hint) field.name else "") + " " + field.placeholder.orEmpty()

    private companion object {
        const val ROW_HEIGHT = 150
        const val LOWER_HALF = 500
        const val SHORT_LABEL = 3
        const val BESIDE = 80
        val CLEARS = setOf("clear", "clearall", "cleartext", "clearinput", "clearcontent", "clearsearch", "clearquery", "x", "×", "✕")
        val SEARCH_BUTTONS = setOf("search", "go", "find")
        /** "Find something to say" is a message field. */
        val SEARCH_HINT = Regex("(?<!\\p{L})search(?!\\p{L})|^\\W*find(?!\\p{L})")
        val WRITING_HINT = Regex("(?<!\\p{L})(?:to say|to write|to tell|message|reply|comment|words)(?!\\p{L})")
    }
}
