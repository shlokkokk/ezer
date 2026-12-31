package com.shlok.ezer.core.agent

import com.shlok.ezer.core.engine.agent.context.ScreenElementTable
import com.shlok.ezer.core.engine.model.TokenEstimate
import com.shlok.ezer.core.screen.uistate.ScreenJson
import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class ElementListCostTest {

    private fun realisticScreen(): ScreenSnapshot {
        val els = mutableListOf<UiElement>()
        var n = 0
        fun el(role: String, name: String, y: Int, clickable: Boolean = false, editable: Boolean = false, scrollable: Boolean = false) {
            n++
            val top = (y - 40).coerceAtLeast(0)
            val bottom = (y + 40).coerceAtMost(2400)
            els += UiElement("@e$n", role, name, 540, y * 24 / 10, listOf(0, top, 999, bottom), null, clickable, editable, scrollable)
        }
        el("text", "Back", 60, clickable = true)
        el("text", "Product details", 60)
        el("text", "Favorite", 60, clickable = true)
        el("image", "Product main image", 300)
        el("text", "[Flagship store] New wireless noise-cancelling headphones, active ANC, Bluetooth 5.3, long battery", 460)
        el("text", "¥ 899", 560)
        el("text", "12k+ sold", 620)
        el("text", "Authenticity guaranteed", 700)
        el("text", "Fast shipping", 700)
        el("text", "7-day returns", 700)
        el("text", "Get coupon", 780, clickable = true)
        el("text", "$100 off $899", 780)
        el("text", "Services", 860, clickable = true)
        el("text", "Installments available · Official warranty", 860)
        el("text", "Color", 940, clickable = true)
        el("text", "Obsidian black · Ivory white · Sierra blue", 940)
        el("text", "Quantity", 1020, clickable = true)
        el("edit", "Quantity 1", 1020, editable = true)
        el("text", "Reviews (23k+)", 1120, clickable = true)
        el("text", "Great sound, noticeable noise cancelling, comfortable to wear", 1200)
        el("text", "Strong battery, one charge lasts a week of commuting", 1260)
        el("text", "Details", 1360, clickable = true)
        el("text", "Store picks", 1460, clickable = true)
        el("text", "More from this store", 1560, clickable = true)
        el("text", "You may also like", 1680)
        el("text", "Similar item 1 wireless earbuds $399", 1780)
        el("text", "Similar item 2 over-ear headphones $599", 1880)
        el("text", "Similar item 3 sport earbuds $299", 1980)
        el("text", "Similar item 4 charging case $129", 2080)
        el("text", "Similar item 5 carry pouch $59", 2180)
        el("text", "Store", 2360, clickable = true)
        el("text", "Support", 2360, clickable = true)
        el("text", "Cart", 2360, clickable = true)
        el("button", "Add to cart", 2360, clickable = true)
        el("button", "Buy now", 2360, clickable = true)
        el("text", "Select Color / Quantity", 1200)
        el("text", "Obsidian black", 1300, clickable = true)
        el("text", "Ivory white", 1300, clickable = true)
        el("text", "Sierra blue", 1300, clickable = true)
        el("button", "Confirm", 1500, clickable = true)
        return ScreenSnapshot("s1", "com.example.shop", els, 1080, 2400)
    }

    private fun resultWith(elements: JsonArray) = buildJsonObject {
        put("snapshotId", "s1")
        put("currentApp", "com.example.shop")
        put("elements", elements)
    }

    
    private fun toOldBounds(e: JsonElement): JsonElement {
        val o = e.jsonObject
        val c = o["center"]?.jsonObject
        val sz = o["size"] as? JsonArray
        val cx = (c?.get("x") as? JsonPrimitive)?.content?.toIntOrNull()
        val cy = (c?.get("y") as? JsonPrimitive)?.content?.toIntOrNull()
        val w = (sz?.getOrNull(0) as? JsonPrimitive)?.content?.toIntOrNull()
        val h = (sz?.getOrNull(1) as? JsonPrimitive)?.content?.toIntOrNull()
        return buildJsonObject {
            o.forEach { (k, v) ->
                if (k == "size" && cx != null && cy != null && w != null && h != null)
                    put("bounds", JsonArray(listOf(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2).map(::JsonPrimitive)))
                else put(k, v)
            }
        }
    }

    private fun dropField(elements: JsonArray, drop: String) = JsonArray(elements.map { e ->
        val o = e.jsonObject
        buildJsonObject { o.forEach { (k, v) -> if (k != drop) put(k, v) } }
    })

    @Test fun measure() {
        val s = realisticScreen()
        val (full, _) = ScreenJson.elements(s, Int.MAX_VALUE)
        val oldBounds = JsonArray(full.map(::toOldBounds))
        val noSize = dropField(full, "size")
        val noCenter = dropField(full, "center")

        val fullRaw = resultWith(full).toString()
        val oldBoundsRaw = resultWith(oldBounds).toString()
        val noSizeRaw = resultWith(noSize).toString()
        val noCenterRaw = resultWith(noCenter).toString()
        val fullTable = ScreenElementTable.text(resultWith(full), true)
        val oldBoundsTable = ScreenElementTable.text(resultWith(oldBounds), true)

        val t = { x: String -> TokenEstimate.of(x) }
        val n = s.elements.size
        val sb = StringBuilder()
        sb.append("=== Element list cost breakdown ($n elements, one real screen) ===\n\n")
        sb.append("%-24s %8s %8s\n".format("Serialization", "token", "vs old format"))
        sb.append("%-24s %8d %8s\n".format("Old format bounds (before change)", t(oldBoundsRaw), "—"))
        sb.append("%-24s %8d %7.0f%%\n".format("Current size (lossless, D)", t(fullRaw), t(fullRaw) * 100.0 / t(oldBoundsRaw)))
        sb.append("%-24s %8d %7.0f%%\n".format("Also drop size", t(noSizeRaw), t(noSizeRaw) * 100.0 / t(oldBoundsRaw)))
        sb.append("%-24s %8d %7.0f%%\n".format("Also drop center", t(noCenterRaw), t(noCenterRaw) * 100.0 / t(oldBoundsRaw)))
        sb.append("%-24s %8d %7.0f%%\n".format("Old format + table compression", t(oldBoundsTable), t(oldBoundsTable) * 100.0 / t(oldBoundsRaw)))
        sb.append("%-24s %8d %7.0f%%\n".format("Current + table compression (on)", t(fullTable), t(fullTable) * 100.0 / t(oldBoundsRaw)))
        sb.append("\n")

        fun fieldCost(drop: String): Int = t(fullRaw) - t(resultWith(dropField(full, drop)).toString())
        val perElem = t(fullRaw).toDouble() / n
        sb.append("Average %6.1f tokens per element; field share (tokens saved by dropping the field from current JSON / total):\n".format(perElem))
        for (f in listOf("size", "center", "name", "role", "ref", "resourceId", "hint")) {
            val cost = fieldCost(f)
            if (cost > 0) sb.append("  %-12s %5d token  (%4.0f%%)\n".format(f, cost, cost * 100.0 / t(fullRaw)))
        }

        val perScreenSave = t(oldBoundsRaw) - t(fullRaw)
        sb.append("\nD (bounds->size) saves %d tokens per screen; 8 screen reads ≈ %d tokens saved (%d units, 1.25x first write).\n".format(
            perScreenSave, perScreenSave * 8, (perScreenSave * 8 * 1.25).toInt()))
        println(sb)
    }
}
