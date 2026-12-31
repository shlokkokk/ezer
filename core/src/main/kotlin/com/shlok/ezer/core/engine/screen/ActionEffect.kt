package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.prompt.Feedback
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import com.shlok.ezer.core.tool.Verb
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object EffectTuning {
    /** So many changes, and so great a share of the elements, are more than a detail. */
    const val MAJOR_MIN: Int = 3
    const val MAJOR_SHARE: Double = 0.10
    /** How far, 0 to 999, an element may shift and still be in its place. */
    const val NEAR: Int = 50
    const val SAME_FIELD: Int = 120
    /** With fewer than these the elements tell too little, and the picture decides. */
    const val FEW_ELEMENTS: Int = 3
    const val POINT_REGION: Int = 60
    const val SETTLE_MS: Long = 1_500
    const val RECHECK_MS: Long = 700
    const val PROBE_MS: Long = 1_000
    const val BUDGET_MS: Long = 2_500
}

enum class EffectKind(val wire: String) {
    Done("done"), SmallChange("small_change"), NoEffect("no_effect"), PlaceChanged("place_changed");

    companion object {
        fun of(wire: String?): EffectKind? = entries.firstOrNull { it.wire == wire }
    }
}

/** How many elements differ between two looks. [total]: of the larger one. */
data class InterfaceDiff(val added: Int, val removed: Int, val moved: Int, val edited: Int, val toggled: Int, val focusMoved: Boolean, val total: Int) {
    val changes: Int get() = added + removed + moved + edited + toggled
    val none: Boolean get() = changes == 0 && !focusMoved
    val major: Boolean get() = changes >= max(EffectTuning.MAJOR_MIN.toDouble(), total * EffectTuning.MAJOR_SHARE)

    companion object {
        fun between(before: ScreenSnapshot, after: ScreenSnapshot): InterfaceDiff {
            val old = before.elements.filter { it.meaningful }.toMutableList()
            val new = after.elements.filter { it.meaningful }.toMutableList()
            val total = max(old.size, new.size)
            // From the surest pairs to the least sure ones.
            pairOff(old, new) { a, b -> content(a) == content(b) && a.states == b.states && a.bounds == b.bounds }
            val toggled = pairOff(old, new) { a, b -> content(a) == content(b) && a.bounds == b.bounds }
            val moved = pairOff(old, new) { a, b -> content(a) == content(b) }
            val edited = pairOff(old, new) { a, b -> a.editable && b.editable && a.role == b.role && a.resourceId == b.resourceId && near(a, b) }
            fun focus(s: ScreenSnapshot) = s.elements.firstOrNull { it.meaningful && it.focused }?.let { listOf(it.role, it.resourceId, it.bounds) }
            return InterfaceDiff(new.size, old.size, moved, edited, toggled, focus(before) != focus(after), total)
        }

        private fun pairOff(old: MutableList<UiElement>, new: MutableList<UiElement>, same: (UiElement, UiElement) -> Boolean): Int {
            val before = old.size
            old.removeAll { a -> new.indexOfFirst { same(a, it) }.takeIf { it >= 0 }?.let { new.removeAt(it) } != null }
            return before - old.size
        }

        private fun content(e: UiElement) = listOf(e.role, e.name, e.resourceId.orEmpty(), e.hint)

            /** Without a place on the screen the id has to do. */
        private fun near(a: UiElement, b: UiElement) = if (a.bounds.size != 4 || b.bounds.size != 4) a.resourceId != null else distance(a, b) <= EffectTuning.NEAR
    }
}

/** What the text field shows after typing. */
data class Readback(val text: String?, val secret: Boolean, val matches: Boolean)

/** Where the action led. [name]: for the hint. [detail]: under [kind] in the result. */
data class NewPlace(val name: String, val kind: String, val detail: JsonObject)

/** What the one who carried out the action knows. [changed]: null when unknown. [verified]: the text was read back. [onUserScreen]: the app that opened there. */
data class PortFacts(val changed: Boolean? = null, val switchedTo: String? = null, val verified: Boolean = false, val loading: Boolean = false, val onUserScreen: String? = null)

/** What an action did to the screen. [treeBlind]: the elements could not have shown it. */
data class ActionEffect(
    val kind: EffectKind, val place: NewPlace? = null, val diff: InterfaceDiff? = null, val frame: FrameChange? = null, val readback: Readback? = null, val loading: Boolean = false, val treeBlind: Boolean = false,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("kind", kind.wire)
        place?.let { put("to", it.name); put(it.kind, it.detail) }
        diff?.let { d ->
            for ((name, count) in listOf("added" to d.added, "removed" to d.removed, "moved" to d.moved, "edited" to d.edited, "toggled" to d.toggled)) if (count > 0) put(name, count)
            if (d.focusMoved) put("focusMoved", true)
        }
        frame?.let { put("frameChanged", (it.whole * 100).roundToInt() / 100.0) }
        readback?.let { put("readback", if (it.secret) HIDDEN else it.text.orEmpty().takeWhole(READBACK_CHARS)); put("readbackMatches", it.matches) }
        if (loading) put("mayStillBeLoading", true)
        if (treeBlind) put("treeBlind", true)
    }

    companion object {
        const val HIDDEN: String = "(hidden)"
        private const val READBACK_CHARS = 200
        private val BLIND_VERBS = setOf(Verb.Tap, Verb.PhoneGesture)

        /** Whether the elements of [before] could not show what the action did. [region]: where it was done. */
        internal fun treeBlind(verb: Verb, quality: TreeQuality?, before: ScreenSnapshot?, target: UiElement?, region: List<Int>?): Boolean = verb in BLIND_VERBS && when (quality) {
            TreeQuality.Unusable -> true
            TreeQuality.Partial -> target == null && region?.size == 4 && before?.elements.orEmpty().none { e ->
                e.meaningful && e.bounds.size == 4 && (region[0] + region[2]) / 2 in e.bounds[0]..e.bounds[2] && (region[1] + region[3]) / 2 in e.bounds[1]..e.bounds[3]
            }
            else -> false
        }

        /** Null when nothing is known. */
        fun classify(
            verb: Verb, before: ScreenSnapshot?, after: ScreenSnapshot?, port: PortFacts, frame: FrameChange?, target: UiElement? = null, typed: String? = null, pressedEnter: Boolean = false, secret: Boolean = false,
        ): ActionEffect? {
            val diff = if (before != null && after != null) InterfaceDiff.between(before, after) else null
            val place = place(before, after, port)
            if (diff == null && place == null && port.changed == null && frame?.visible != true) return null
            val readback = if (before == null || after == null || pressedEnter || place != null) null else when (verb) {
                Verb.TypeText -> typed?.let { readback(after, target, it, secret) }
                Verb.ClearText -> readback(after, target, "", secret)
                else -> null
            }
            val loading = port.loading || after != null && (after.changedDuringRead || showsProgress(after))
            val drawn = after != null && after.elements.count { it.meaningful } < EffectTuning.FEW_ELEMENTS
            val nothing = diff?.none != false && port.changed != true && frame?.visible != true
            val kind = when {
                place != null -> EffectKind.PlaceChanged
                readback?.matches == true || diff != null && readback?.secret != false && port.verified && !pressedEnter -> EffectKind.Done
                readback?.secret == false -> if (nothing && !loading) EffectKind.NoEffect else EffectKind.SmallChange
                diff?.major == true || drawn && diff?.none == true && frame?.large == true -> EffectKind.Done
                nothing && !loading -> EffectKind.NoEffect
                else -> EffectKind.SmallChange
            }
            return ActionEffect(kind, place, diff.takeIf { place == null }, frame, readback, loading && kind == EffectKind.SmallChange)
        }

        private fun place(before: ScreenSnapshot?, after: ScreenSnapshot?, port: PortFacts): NewPlace? {
            fun app(pkg: String) = NewPlace(pkg, "app", buildJsonObject { put("package", pkg) })
            port.switchedTo?.let { return app(it) }
            port.onUserScreen?.let { return NewPlace(it, "app", buildJsonObject { put("package", it); put("onUserScreen", true) }) }
            val (was, web) = before?.web to after?.web
            if (was != null || web != null) {
                if (was == null || web == null || was.tabId == web.tabId && page(was.url) == page(web.url)) return null
                return NewPlace(after?.packageName ?: web.url, "web", buildJsonObject { put("url", web.url); put("title", web.title); put("tabId", web.tabId) })
            }
            val pkg = after?.packageName
            return if (pkg != null && before?.packageName != null && pkg != before.packageName) app(pkg) else null
        }

        private fun page(url: String) = url.substringBefore('#')

        private fun showsProgress(s: ScreenSnapshot) = s.elements.any { "progress" in it.role.lowercase() && UiStates.DISABLED !in it.states }

        private fun readback(after: ScreenSnapshot, target: UiElement?, typed: String, secret: Boolean): Readback? {
            val fields = after.elements.filter { it.editable }
            val same = target?.let { t -> fields.filter { it.role == t.role && it.resourceId == t.resourceId && distance(it, t) <= EffectTuning.SAME_FIELD }.minByOrNull { distance(it, t) } }
            val field = same ?: fields.firstOrNull { it.focused }
            if (field == null) return null
            if (secret || field.secret) return Readback(null, true, false)
            val shown = if (field.hint) "" else field.name
            return Readback(shown, false, plain(shown) == plain(typed))
        }

        private fun plain(text: String) = text.filterNot(Char::isWhitespace)
    }
}

private fun distance(a: UiElement, b: UiElement): Int {
    if (a.bounds.size != 4 || b.bounds.size != 4) return 0
    fun apart(i: Int) = (a.bounds[i] + a.bounds[i + 2] - b.bounds[i] - b.bounds[i + 2]) / 2.0
    return hypot(apart(0), apart(1)).toInt()
}

object EffectFeedback {
    /** What the model is told about [e]. [portSwitched]: it was already told that another app opened. */
    fun hint(e: ActionEffect, verb: Verb, portSwitched: Boolean): String? {
        val differs = e.readback?.takeIf { !it.matches && !it.secret }?.let { Feedback.format("effect.readback_differs", "readback" to JsonPrimitive(it.text.orEmpty()).toString()) }
        return when (e.kind) {
            EffectKind.Done -> null
            EffectKind.PlaceChanged -> if (portSwitched) null else Feedback.format("effect.place_changed", "to" to e.place?.name.orEmpty())
            EffectKind.SmallChange -> differs ?: Feedback[if (e.loading) "effect.loading" else "effect.small_change"]
            EffectKind.NoEffect -> listOfNotNull(differs, Feedback[when {
                e.treeBlind -> "effect.no_visible_change"
                verb == Verb.Back -> "effect.no_effect.back"
                verb == Verb.Scroll || verb == Verb.Swipe -> "effect.no_effect.scroll"
                else -> "effect.no_effect"
            }]).joinToString(" ")
        }
    }
}
