package com.shlok.ezer.core.engine.safety.gate

import com.shlok.ezer.core.engine.net.str
import com.shlok.ezer.core.engine.screen.CdpKeys
import com.shlok.ezer.core.engine.screen.PressKeys
import com.shlok.ezer.core.safety.gate.FingerPath
import com.shlok.ezer.core.safety.gate.GateTarget
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.safety.gate.Irreversible
import com.shlok.ezer.core.safety.gate.area
import com.shlok.ezer.core.safety.gate.contains
import com.shlok.ezer.core.safety.gate.height
import com.shlok.ezer.core.safety.gate.width
import com.shlok.ezer.core.engine.screen.KeyCombo
import com.shlok.ezer.core.engine.screen.KeyModifier
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.engine.tool.LOCATED_REF
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Tells from a step and the screen whether it sends, pays, deletes, orders or hands something in. `seen` is the screen the model chose
 * from, `now` the one read right before the step; a target has to be harmless on both.
 */
object IrreversibleDetector {
    val TOTAL_LABEL: Regex get() = DetectorWords.TOTAL

    private const val ENTER = 66
    private const val NUMPAD_ENTER = 160
    private const val CENTER = 23
    private const val SPACE = 62
    private const val DEL = 67
    private const val FORWARD_DEL = 112
    private val PRESSING = setOf(ENTER, NUMPAD_ENTER, CENTER, SPACE)
    /** Arrows, page, home and end: they move a choice. */
    private val MOVING = setOf(19, 20, 21, 22, 92, 93, 122, 123)

    /** A short swipe can already push a "Swipe to pay" button to its end. */
    private const val SLIDE_MIN = 100
    private const val THROW_MIN = 400
    private const val WHOLE_ROW = 600
    private const val LOW_LIST = 400
    private const val ROW_HEIGHT = 150
    private val SLIDE_TO = Regex("^\\W*(?:slide|swipe|drag)\\s+(?:right\\s+)?to\\s+", RegexOption.IGNORE_CASE)
    private val CHOICES = setOf("option", "radio", "menuitem", "menuitemradio", "menuitemcheckbox", "treeitem")
    private val CHOOSERS = CHOICES + setOf("combobox", "listbox", "radiogroup", "menu", "menubar", "tree")

    /** False when nothing about this step can matter, so that no screen has to be read for it. */
    fun needsCheck(target: GateTarget?, args: JsonObject): Boolean = when (target) {
        null -> false
        GateTarget.Tap, GateTarget.FileControl -> true
        GateTarget.Enter -> pressesEnter(args) || atPoint(args)
        GateTarget.Key -> keyCode(args) in PRESSING
        GateTarget.Swipe -> Slide.of(args)?.sideways(SLIDE_MIN) == true
        GateTarget.Gesture -> FingerPath.all(args).isNotEmpty()
        GateTarget.Interact -> when (args.str("action")) {
            "drag", "select" -> true
            "key" -> combo(args) != null
            "dialog" -> args.str("answer") == "accept"
            else -> false
        }
    }

    fun classify(target: GateTarget?, args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot? = null): Irreversible? {
        if (!needsCheck(target, args)) return null
        val step = Step(args, snapshot?.let(::Judged), fresh?.let(::Judged))
        return when (target) {
            null -> null
            GateTarget.Tap, GateTarget.FileControl -> tap(step)
            GateTarget.Enter -> (if (atPoint(args)) tap(step) else null) ?: if (pressesEnter(args)) press(step, ENTER) else null
            GateTarget.Key -> press(step, keyCode(args)!!)
            GateTarget.Swipe -> step.screen?.let { swipe(Slide.of(args)!!, it) }
            GateTarget.Gesture -> step.screen?.let { s -> FingerPath.all(args).firstNotNullOfOrNull { finger(it, s) } }
            GateTarget.Interact -> when (args.str("action")) {
                "key" -> keys(step, combo(args)!!)
                "select" -> tap(step) ?: args.str("option")?.let { o -> step.screen.action(o)?.let { Irreversible(it, "option:${o.trim()}") } }
                "dialog" -> dialog(step.screen)
                else -> drag(step)
            }
        }
    }

    /** Why this page asks for money, or null. */
    fun paymentPage(s: ScreenSnapshot): String? = MoneyPage(s).reason

    fun hasPayableAmount(s: ScreenSnapshot): Boolean = MoneyPage(s).payable

    /** Whether a touch nobody can place would be a risk here. With [keys] also a key. */
    fun hasIrreversible(s: ScreenSnapshot, keys: Boolean): Boolean {
        val screen = Judged(s)
        return screen.money.reason != null || s.elements.any { screen.hit(it) != null } || keys && s.elements.any { it.editable && !screen.searches(it) }
    }

    /** A tap on a spot where nothing is known, or on a big button without a word on a page that asks for money. */
    fun unresolved(target: GateTarget?, args: JsonObject, snapshot: ScreenSnapshot?, fresh: ScreenSnapshot? = null): Boolean {
        fun nothingAt(a: JsonObject) = Step(a, snapshot?.let(::Judged), fresh?.let(::Judged)).targets().let { t -> t.isEmpty() || t.any { (e, s) -> s.isWordlessPayButton(e) } }
        return when (target) {
            GateTarget.Tap -> nothingAt(args)
            GateTarget.Gesture -> FingerPath.all(args).any { FingerPath.stays(it) && nothingAt(FingerPath.args(it.first())) }
            else -> false
        }
    }

    fun matchName(name: String, screen: ScreenSnapshot? = null, hit: UiElement? = null): IrrevAction? = ButtonWords.action(name, screen?.let(::MoneyPage), hit)

    private fun Judged?.action(name: String): IrrevAction? = ButtonWords.action(name, this?.money, null)

    /** One step with the screens it is judged on. */
    private class Step(val args: JsonObject, val seen: Judged?, val now: Judged?) {
        val screen: Judged? get() = now ?: seen

        /** What the touch lands on, on both screens. */
        fun targets(): List<Pair<UiElement, Judged>> {
            if (args.str("ref") != null) {
                val named = named() ?: return emptyList()
                val b = named.first.bounds
                val there = now?.takeIf { b.size == 4 }?.let { s -> s.at((b[0] + b[2]) / 2, (b[1] + b[3]) / 2)?.let { it to s } }
                return listOfNotNull(named, there)
            }
            val s = screen ?: return emptyList()
            return listOfNotNull(s.at(number(args["x"]) ?: return emptyList(), number(args["y"]) ?: return emptyList())?.let { it to s })
        }

        /** The element a ref stands for, only on the screen that gave the ref. */
        fun named(): Pair<UiElement, Judged>? {
            val ref = args.str("ref") ?: return null
            val s = seen?.takeIf { it.screen.snapshotId == args.str("snapshotId") } ?: return null
            return s.screen.elements.firstOrNull { it.ref == ref }?.let { it to s }
        }
    }

    private fun tap(step: Step): Irreversible? {
        val targets = step.targets()
        if (targets.isNotEmpty() && targets.all { (e, s) -> s.onlyEdits(e) }) return null
        targets.firstNotNullOfOrNull { (e, s) -> s.hit(e) }?.let { return it }
        val screen = step.screen
        val y = number(step.args["y"])
        // A point on an icon without a word: the row says what it belongs to.
        if (screen != null && y != null && step.args.str("ref") == null && targets.all { (e, s) -> s.nameless(e) }) {
            screen.row(y).filterNot(screen::edits).firstNotNullOfOrNull { e -> screen.byName(e) }?.let { return it }
        }
        // What the model says it aims at.
        return listOf("target", "text", "seen").firstNotNullOfOrNull { field -> step.args.str(field)?.let { t -> screen.action(t)?.let { Irreversible(it, t.trim()) } } }
    }

    private fun drag(step: Step): Irreversible? {
        val a = step.args
        val from = listOf("ref", "x", "y", "snapshotId")
        val ends = listOf(JsonObject(a.filterKeys(from::contains)), buildJsonObject {
            for ((name, value) in listOf("ref" to a["toRef"], "snapshotId" to a["snapshotId"], "x" to a["toX"], "y" to a["toY"])) if (value != null) put(name, value)
        })
        return ends.firstNotNullOfOrNull { tap(Step(it, step.seen, step.now)) }?.let { it.copy(matched = "drag:${it.matched}") }
    }

    // Keys

    private fun press(step: Step, key: Int): Irreversible? {
        val name = if (key == SPACE) "Space" else "Enter"
        val screen = step.screen
        val field = step.named()?.first ?: screen?.screen?.elements?.firstOrNull { it.focused }
        if (field == null) {
            val fields = screen?.screen?.elements.orEmpty().filter { it.editable }
            return if (fields.isNotEmpty() && fields.all { screen!!.searches(it) }) null else Irreversible(IrrevAction.send, "$name: focus unknown")
        }
        if (!field.editable) return screen?.hit(field)
        if (key == SPACE || screen?.searches(field) == true) return null
        val pays = screen != null && screen.asksForCard(field) && screen.money.payable
        return Irreversible(if (pays) IrrevAction.pay else IrrevAction.send, "$name:${screen?.label(field) ?: field.ref}")
    }

    /** A key in a web page. Pages give letters and Delete a meaning of their own where nobody is typing. */
    private fun keys(step: Step, combo: KeyCombo): Irreversible? {
        val code = combo.key.androidKeyCode
        if (code == ENTER || code == SPACE) return press(step, code)
        val screen = step.screen ?: return null
        val focus = screen.screen.elements.firstOrNull { it.focused }
        if (focus?.editable == true) return null
        fun choice(e: UiElement) = screen.choices(e).firstNotNullOfOrNull(screen::hit)
        if (code in MOVING) return focus?.takeIf { it.role in CHOOSERS }?.let(::choice)
        val deletes = code == DEL || code == FORWARD_DEL
        val types = combo.key.text != null && combo.key.text != " "
        if (!deletes && !types) return null
        if (focus == null) return if (deletes) Irreversible(IrrevAction.delete, "${combo.key.key}: focus unknown") else screen.shortcut(combo)
        // A letter jumps to the entry that begins with it.
        val jumps = types && focus.role in CHOOSERS && combo.modifiers.all { it == KeyModifier.Shift }
        return (if (jumps) choice(focus) else screen.hit(focus)) ?: screen.shortcut(combo)
    }

    private fun Judged.shortcut(combo: KeyCombo): Irreversible? = screen.elements.filter { e ->
        e.keyShortcuts.any { s -> CdpKeys.parseCombo(s)?.let { it.key.code == combo.key.code && it.modifiers.toSet() == combo.modifiers.toSet() } == true }
    }.firstNotNullOfOrNull(::hit)

    /** What an arrow or a letter could choose from here. */
    private fun Judged.choices(focus: UiElement): List<UiElement> = listOf(focus) + screen.elements.filter { e ->
        e !== focus && e.role in CHOICES && (com.shlok.ezer.core.safety.gate.inside(e, focus) || e.role == focus.role)
    }

    private fun dialog(s: Judged?): Irreversible? {
        val message = s?.screen?.web?.dialog?.message?.trim().orEmpty()
        if (s == null || message.isEmpty()) return null
        return ButtonWords.anywhere(message, s.money)?.let { Irreversible(it, "dialog:${message.take(40)}") }
    }

    // Swipes and finger paths

    private fun swipe(slide: Slide, s: Judged): Irreversible? {
        if (slide.sideways(SLIDE_MIN)) for (e in s.row(slide.y)) {
            val name = e.name.trim()
            // The handle is often an element of its own, so the whole row counts.
            if (SLIDE_TO.containsMatchIn(name)) ButtonWords.action(name.replace(SLIDE_TO, ""), s.money, e)?.let { return Irreversible(it, name) }
        }
        if (!slide.sideways(THROW_MIN)) return null
        val under = s.screen.elements.filter { contains(it, slide.x, slide.y) }
        if (under.any { it.scrollable && height(it) < LOW_LIST }) return null
        val thrown = under.filter { it.clickable && !it.scrollable && width(it) >= WHOLE_ROW }.minByOrNull(::area) ?: return null
        return Irreversible(IrrevAction.delete, "swipe on ${s.label(thrown)}")
    }

    /** A finger presses what it does not leave, drops what it held first, and otherwise swipes. */
    private fun finger(path: List<Pair<Int, Int>>, s: Judged): Irreversible? {
        fun tapAt(p: Pair<Int, Int>) = tap(Step(FingerPath.args(p), null, s))
        val start = path.first()
        val end = path.last()
        if (FingerPath.stays(path)) return tapAt(start)
        val button = s.at(start.first, start.second)
        if (button != null && button.clickable && height(button) <= ROW_HEIGHT && contains(button, end.first, end.second)) tapAt(start)?.let { return it }
        val held = path.size > 2 && FingerPath.near(path[1], start)
        if (held) tapAt(end)?.let { return it.copy(matched = "drag:${it.matched}") }
        val turn = path.maxBy { abs(it.first - start.first) }
        return swipe(Slide(start.first, start.second, turn.first - start.first, turn.second - start.second), s)
    }

    /** Where a swipe begins and how far it goes, out of 999. */
    private class Slide(val x: Int, val y: Int, val dx: Int, val dy: Int) {
        fun sideways(least: Int) = abs(dx) >= least && abs(dx) > abs(dy)

        companion object {
            fun of(args: JsonObject): Slide? {
                if ("startX" in args) {
                    val (x, y) = listOf("startX", "startY").map { number(args[it]) ?: return null }
                    val (toX, toY) = listOf("endX", "endY").map { number(args[it]) ?: return null }
                    return Slide(x, y, toX - x, toY - y)
                }
                // Scrolling left moves the finger to the right, and the other way round. Sizes as the scroll tool uses them.
                val way = when (args.str("direction")) { "left" -> 1; "right" -> -1; else -> return null }
                val far = minOf(650, (number(args["amount"]) ?: 3) * 100)
                val start = ((number(args["x"]) ?: 500) - way * far / 2.0).roundToInt().coerceIn(50, 949)
                return Slide(start, number(args["y"]) ?: 500, way * far, 0)
            }
        }
    }

    // Arguments

    private fun pressesEnter(args: JsonObject) = (args["pressEnter"] as? JsonPrimitive)?.contentOrNull?.trim().equals("true", ignoreCase = true)
    private fun atPoint(args: JsonObject) = "x" in args || args.str("ref")?.let(LOCATED_REF::matches) == true
    private fun keyCode(args: JsonObject): Int? = args.str("key")?.let(PressKeys::resolve)
    private fun combo(args: JsonObject): KeyCombo? = args.str("key")?.let(CdpKeys::parseCombo)

    /** A number, also as text, or the middle of a pair. */
    private fun number(e: JsonElement?): Int? {
        fun one(v: JsonElement?) = (v as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf(Double::isFinite)
        if (e is JsonArray && e.size == 2) return one(e[0])?.let { a -> one(e[1])?.let { b -> ((a + b) / 2).roundToInt() } }
        return one(e)?.roundToInt()
    }
}
