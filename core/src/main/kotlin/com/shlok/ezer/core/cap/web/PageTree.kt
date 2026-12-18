package com.shlok.ezer.core.cap.web

import com.shlok.ezer.core.net.str
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import com.shlok.ezer.core.screen.uistate.UiStates
import com.shlok.ezer.core.screen.uistate.normalize
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.max
import kotlin.math.roundToInt
import com.shlok.ezer.core.screen.uistate.WebInfo

object PageTree {
    fun parse(json: String, viewportW: Int, viewportH: Int, snapshotId: String, info: WebInfo): ScreenSnapshot {
        val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull()
        val cssW = root.num("vw")?.takeIf { it > 0 }
        val scale = cssW?.takeIf { viewportW > 0 }?.let { viewportW / it }
            ?: root.num("dpr")?.takeIf { it > 0 }
            ?: 1.0
        val elements = (root?.get("els") as? JsonArray).orEmpty()
            .mapIndexedNotNull { i, e -> (e as? JsonObject)?.let { element(i + 1, it, scale, viewportW, viewportH) } }
        return ScreenSnapshot(
            snapshotId = snapshotId,
            packageName = null,
            elements = elements,
            width = viewportW,
            height = viewportH,
            web = info.copy(truncated = root.flag("trunc")),
        )
    }

    private fun element(n: Int, o: JsonObject, scale: Double, w: Int, h: Int): UiElement {
        val l = px(o.num("x"), scale)
        val t = px(o.num("y"), scale)
        val r = px((o.num("x") ?: 0.0) + (o.num("w") ?: 0.0), scale)
        val b = px((o.num("y") ?: 0.0) + (o.num("h") ?: 0.0), scale)
        val id = o.str("id")?.takeIf { it.isNotBlank() }
        return UiElement(
            ref = "@e$n",
            role = o.str("r") ?: "text",
            name = o.str("n") ?: "",
            centerX = ((l + r) / 2).coerceIn(0, max(0, w - 1)),
            centerY = ((t + b) / 2).coerceIn(0, max(0, h - 1)),
            bounds = listOf(normalize(l, w), normalize(t, h), normalize(r, w), normalize(b, h)),
            resourceId = id?.let { if (it.startsWith("#")) it else "#$it" },
            clickable = o.flag("c"),
            editable = o.flag("e"),
            scrollable = o.flag("s"),
            hint = o.flag("ph"),
            focused = o.flag("f"),
            secret = o.flag("pw"),
            placeholder = o.str("ph")?.takeIf { it.isNotBlank() },
            searchField = o.flag("sr"),
            keyShortcuts = o.str("k")?.split(' ')?.filter(String::isNotBlank)?.take(MAX_SHORTCUTS).orEmpty(),
            states = o.str("st")?.split(' ')?.filter { it in UiStates.ALL }?.toSet().orEmpty(),
            href = o.str("u")?.takeIf { it.isNotBlank() },
        )
    }

    
    private fun px(css: Double?, scale: Double): Int = ((css ?: 0.0) * scale).coerceIn(-PX_LIMIT, PX_LIMIT).roundToInt()

    private const val PX_LIMIT = 1e6
    private const val MAX_SHORTCUTS = 8

    private fun JsonObject?.num(key: String): Double? =
        (this?.get(key) as? JsonPrimitive)?.doubleOrNull?.let { if (it.isFinite()) it.coerceIn(-PX_LIMIT, PX_LIMIT) else 0.0 }

    
    private fun JsonObject?.flag(key: String): Boolean {
        val p = this?.get(key) as? JsonPrimitive ?: return false
        return p.booleanOrNull ?: ((p.intOrNull ?: 0) != 0)
    }
}
