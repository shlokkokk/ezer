package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import com.shlok.ezer.core.screen.uistate.normalize
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The elements of a screen, as the model reads them. */
object ScreenJson {
    /** The first [maxElements], and how many are left out. */
    fun elements(s: ScreenSnapshot, maxElements: Int): Pair<JsonArray, Int> {
        val shown = s.elements.filter { it.meaningful || it.longClickable }
        return JsonArray(shown.take(maxElements).map { one(it, s) }) to (shown.size - maxElements).coerceAtLeast(0)
    }

    private fun one(e: UiElement, s: ScreenSnapshot): JsonObject = buildJsonObject {
        put("ref", e.ref); put("role", e.role); put("name", e.name)
        putJsonObject("center") { put("x", normalize(e.centerX, s.width)); put("y", normalize(e.centerY, s.height)) }
        if (e.bounds.size == 4) putJsonArray("size") { add(e.bounds[2] - e.bounds[0]); add(e.bounds[3] - e.bounds[1]) }
        e.resourceId?.let { put("resourceId", it) }
        if (e.hint) put("hint", true)
        // With a tree, these stand in the tree.
        if (s.windows.isEmpty()) {
            val states = UiStates.ALL.filter { it in e.states }
            if (states.isNotEmpty()) put("states", JsonArray(states.map(::JsonPrimitive)))
            if (e.editable) put("editable", true)
            if (e.scrollable) put("scrollable", true)
            if (e.longClickable) put("longClickable", true)
            if (e.focused) put("focused", true)
            if (e.secret) put("secret", true)
        }
        e.href?.let { put("href", it) }
    }
}
