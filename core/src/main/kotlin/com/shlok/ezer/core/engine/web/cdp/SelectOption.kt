package com.shlok.ezer.core.engine.web.cdp

import com.shlok.ezer.core.engine.web.flag
import com.shlok.ezer.core.engine.web.list
import com.shlok.ezer.core.engine.web.number
import com.shlok.ezer.core.engine.web.obj
import com.shlok.ezer.core.engine.web.text
import com.shlok.ezer.core.engine.web.whole
import com.shlok.ezer.core.screen.uistate.CdpKeys
import com.shlok.ezer.core.screen.uistate.KeyCombo
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.math.roundToInt

data class SelectOption(val text: String, val value: String, val disabled: Boolean)

sealed interface SelectOutcome {
    /** [byScript]: the arrow keys did not do it. */
    data class Selected(val index: Int, val text: String, val changed: Boolean, val byScript: Boolean) : SelectOutcome
    data class NoSuchOption(val available: List<String>) : SelectOutcome
    data class OptionDisabled(val text: String) : SelectOutcome

    /** The page put its own choice back. */
    data class NotApplied(val text: String) : SelectOutcome
    data object NotASelect : SelectOutcome
    data object Disabled : SelectOutcome
}

object SelectMatch {
    /** The exact value first, then the shown text, then both without regard to case. */
    fun indexOf(options: List<SelectOption>, wanted: String): Int? {
        val want = wanted.trim()
        val rules = listOf<(SelectOption) -> Boolean>(
            { it.value == wanted }, { it.text.trim() == want },
            { it.text.trim().equals(want, ignoreCase = true) || it.value.equals(want, ignoreCase = true) },
        )
        return rules.firstNotNullOfOrNull { rule -> options.indexOfFirst(rule).takeIf { it >= 0 } }
    }
}

/** Chooses in the drop-down list at a point. The arrow keys come first, because pages trust those most. */
suspend fun InputTrack.selectOptionAt(x: Double, y: Double, wanted: String): SelectOutcome {
    // Without it the browser knows no nodes.
    query("DOM.enable")
    val hit = query(
        "DOM.getNodeForLocation",
        buildJsonObject { put("x", x.roundToInt()); put("y", y.roundToInt()); put("includeUserAgentShadowDOM", false); put("ignorePointerEventsNone", true) },
    )
    val node = hit.whole("backendNodeId") ?: return SelectOutcome.NotASelect
    val held = ArrayList<String>()
    fun JsonObject?.hold(): String? = this?.text("objectId")?.also(held::add)
    try {
        val at = query("DOM.resolveNode", buildJsonObject { put("backendNodeId", node) }).obj("object").hold() ?: return SelectOutcome.NotASelect
        val box = call(at, FIND, null, byValue = false).hold() ?: return SelectOutcome.NotASelect
        return choose(box, wanted)
    } finally {
        for (id in held) quietly("Runtime.releaseObject", buildJsonObject { put("objectId", id) })
    }
}

private suspend fun InputTrack.choose(box: String, wanted: String): SelectOutcome {
    val state = call(box, STATE).obj("value") ?: return SelectOutcome.NotASelect
    if (state.flag("disabled")) return SelectOutcome.Disabled
    val options = state.list("options").filterIsInstance<JsonObject>().map { SelectOption(it.text("text").orEmpty(), it.text("value").orEmpty(), it.flag("disabled")) }
    val goal = SelectMatch.indexOf(options, wanted) ?: return SelectOutcome.NoSuchOption(options.map { it.text })
    val text = options[goal].text
    if (options[goal].disabled) return SelectOutcome.OptionDisabled(text)
    val multiple = state.flag("multiple")
    val now = state.whole("index") ?: -1
    // In a list with several choices the first chosen one says nothing about the others.
    val already = if (multiple) index(box, goal) == goal else now == goal
    if (already) return SelectOutcome.Selected(goal, text, changed = false, byScript = false)
    if (!multiple && byKeys(box, now, goal, options.size)) return SelectOutcome.Selected(goal, text, changed = true, byScript = false)
    if (call(box, CHOOSE, goal, effect = true).number("value")?.toInt() != goal || index(box, goal) != goal) return SelectOutcome.NotApplied(text)
    return SelectOutcome.Selected(goal, text, changed = true, byScript = true)
}

private suspend fun InputTrack.byKeys(box: String, from: Int, goal: Int, count: Int): Boolean {
    effect("DOM.focus", buildJsonObject { put("objectId", box) })
    val arrow = KeyCombo(emptyList(), CdpKeys.named(if (goal > from) "ArrowDown" else "ArrowUp")!!)
    var at = from
    repeat(count) {
        pressCombo(arrow)
        val now = index(box, goal)
        if (now == goal) return true
        // Swallowed, or past it.
        if (now == at || (now > goal) == (goal > from)) return false
        at = now
        pause(pacing.keyGap())
    }
    return false
}

private suspend fun InputTrack.index(box: String, goal: Int): Int = call(box, INDEX, goal).number("value")?.toInt() ?: -1

private suspend fun InputTrack.call(on: String, function: String, argument: Int? = null, byValue: Boolean = true, effect: Boolean = false): JsonObject {
    val params = buildJsonObject {
        put("objectId", on); put("functionDeclaration", function); put("returnByValue", byValue)
        if (argument != null) putJsonArray("arguments") { add(buildJsonObject { put("value", argument) }) }
    }
    val answer = if (effect) effect("Runtime.callFunctionOn", params) else query("Runtime.callFunctionOn", params)
    answer.obj("exceptionDetails")?.let { throw CdpEvaluationException(it) }
    return answer.obj("result") ?: JsonObject(emptyMap())
}

/** The list around the point, also from inside its shadow root. */
private const val FIND = """function () {
  let e = this;
  while (e && String(e.tagName).toUpperCase() !== 'SELECT') e = e.parentElement || (e.getRootNode && e.getRootNode().host) || null;
  return e;
}"""

private const val STATE = """function () {
  const off = o => o.disabled || !!(o.parentElement && o.parentElement.localName === 'optgroup' && o.parentElement.disabled);
  return {
    disabled: this.disabled || this.matches(':disabled'), multiple: this.multiple, index: this.selectedIndex,
    options: Array.from(this.options).slice(0, 500).map(o => ({text: String(o.label || o.text || ''), value: String(o.value), disabled: off(o)}))
  };
}"""

/** For a list with several choices: whether this one is chosen. */
private const val INDEX = "function (i) { return !this.multiple ? this.selectedIndex : this.options[i] && this.options[i].selected ? i : -1; }"

/** Through the browser's own setter, because frameworks put theirs in front of it and would miss the change. */
private const val CHOOSE = """function (i) {
  if (this.multiple) this.options[i].selected = true;
  else Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'selectedIndex').set.call(this, i);
  for (const kind of ['input', 'change']) this.dispatchEvent(new Event(kind, {bubbles: true}));
  return !this.multiple ? this.selectedIndex : this.options[i].selected ? i : -1;
}"""
