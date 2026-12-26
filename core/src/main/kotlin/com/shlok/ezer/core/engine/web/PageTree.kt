package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import com.shlok.ezer.core.screen.uistate.WebInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.round
import kotlin.math.roundToInt

/** The elements the page script found, as a screen. The page counts in CSS pixels, the screen in its own. */
object PageTree {
    fun parse(json: String, width: Int, height: Int, snapshotId: String, info: WebInfo): ScreenSnapshot {
        val page = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject
        val scale = page?.number("vw")?.takeIf { it > 0 }?.let { width / it } ?: page?.number("dpr")?.takeIf { it > 0 } ?: 1.0
        // The page keeps its own list in the same order, so an entry nobody can read still uses up its number.
        val elements = (page?.get("els") as? JsonArray).orEmpty().mapIndexedNotNull { i, e -> (e as? JsonObject)?.let { element(i + 1, it, scale, width, height) } }
        return ScreenSnapshot(snapshotId, null, elements, width, height, web = info.copy(truncated = page?.flag("trunc") == true))
    }

    private fun element(number: Int, o: JsonObject, scale: Double, width: Int, height: Int): UiElement {
        val left = px(o.number("x"), scale); val top = px(o.number("y"), scale)
        val right = px((o.number("x") ?: 0.0) + (o.number("w") ?: 0.0), scale); val bottom = px((o.number("y") ?: 0.0) + (o.number("h") ?: 0.0), scale)
        fun part(at: Int, all: Int) = if (all <= 0) 0 else round(at.toDouble() / all * 1000).toInt().coerceIn(0, 999)
        fun middle(a: Int, b: Int, all: Int) = ((a.toLong() + b) / 2).coerceIn(0, maxOf(0, all - 1).toLong()).toInt()
        return UiElement(
            ref = "@e$number", role = o.text("r") ?: "text", name = o.text("n").orEmpty(), centerX = middle(left, right, width), centerY = middle(top, bottom, height),
            bounds = listOf(part(left, width), part(top, height), part(right, width), part(bottom, height)),
            resourceId = o.text("id")?.takeIf { it.isNotEmpty() }?.let { "#${it.removePrefix("#")}" },
            clickable = o.flag("c"), editable = o.flag("e"), scrollable = o.flag("s"), hint = o.flag("ph"), focused = o.flag("f"),
            keyShortcuts = o.words("k"), secret = o.flag("pw"), placeholder = o.text("ph"), searchField = o.flag("sr"),
            states = o.words("st").filterTo(LinkedHashSet()) { it in UiStates.ALL }, href = o.text("u")?.takeIf { it.isNotEmpty() },
        )
    }

    /** Numbers of a page can be anything, also infinite. */
    private fun px(css: Double?, scale: Double): Int = ((css ?: 0.0) * scale).let { if (it.isNaN()) 0 else it.roundToInt() }

    private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.words(key: String) = text(key).orEmpty().split(' ').filter { it.isNotEmpty() }
    private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.doubleOrNull?.let { n -> n != 0.0 } } == true
}
