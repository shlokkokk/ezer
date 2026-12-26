package com.shlok.ezer.core.engine.screen

import com.shlok.ezer.core.screen.uistate.ScreenSnapshot
import com.shlok.ezer.core.screen.uistate.UiTreeNode
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.math.max
import kotlin.math.min

/** Text read off the picture of a screen, for what the app does not tell about itself. */
object VisibleText {
    private const val MIN_CONFIDENCE = 0.4f
    /** Up to this many letters and digits, a scrap between Chinese, Japanese or Korean text is mostly one of its signs misread. */
    private const val FRAGMENT = 4
    private const val ON_SECRET = 0.3
    private const val ON_KNOWN = 0.5
    private const val ON_ANOTHER = 0.65
    private const val SHORTEST_PART = 3

    /** Without what was surely read wrong. */
    fun legible(lines: List<VisibleTextLine>): List<VisibleTextLine> {
        val sure = lines.filter { (it.confidence ?: 1f) >= MIN_CONFIDENCE }
        val letters = lines.flatMap { l -> l.text.filter(Char::isLetter).toList() }
        val eastAsian = letters.count(::eastAsian)
        val mostly = eastAsian > 0 && eastAsian * 2 >= letters.size
        return sure.filterNot { noise(it.text.trim(), mostly) }
    }

    private fun noise(text: String, eastAsian: Boolean): Boolean {
        val signs = text.count(Char::isLetterOrDigit)
        if (signs * 2 < text.length || signs == 0) return true
        if (!eastAsian || signs > FRAGMENT || text.any(::eastAsian) || text.none(Char::isLetter)) return false
        // A word on its own is fine, a lone letter or a mixture is not.
        return signs < 2 || !text.all { it.isLetter() || it.isWhitespace() }
    }

    private fun eastAsian(c: Char) = when (Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> true
        else -> false
    }

    /** The lines the elements of [screen] do not tell already, from top to bottom. Nothing that lies on a secret field. */
    fun missing(screen: ScreenSnapshot, lines: List<VisibleTextLine>): List<VisibleTextLine> {
        val secrets = ArrayList<List<Int>>()
        fun visit(n: UiTreeNode) { if (n.secret) secrets += n.bounds; n.children.forEach(::visit) }
        screen.elements.filter { it.secret }.mapTo(secrets) { it.bounds }
        screen.windows.forEach { w -> w.nodes.forEach(::visit) }
        val known = screen.elements.filter { !it.secret && it.name.isNotBlank() }
        val kept = ArrayList<VisibleTextLine>()
        for (line in lines.filter { box(it.bounds) != null }.sortedWith(compareBy({ it.bounds[1] }, { it.bounds[0] }))) {
            val key = key(line.text)
            // A long line may begin outside the field and end with what stands in it, so both shares count.
            if (key.isEmpty() || secrets.any { max(share(line.bounds, it), share(it, line.bounds)) >= ON_SECRET }) continue
            if (known.any { share(line.bounds, it.bounds) >= ON_KNOWN && same(key, key(it.name)) }) continue
            val twin = kept.indexOfFirst { share(line.bounds, it.bounds) >= ON_ANOTHER && same(key, key(it.text)) }
            if (twin < 0) kept += line else if (key.length > key(kept[twin].text).length) kept[twin] = line
        }
        return kept
    }

    fun json(lines: List<VisibleTextLine>): JsonArray = JsonArray(lines.map { l ->
        buildJsonObject {
            put("text", l.text)
            putJsonArray("bounds") { l.bounds.forEach { add(it) } }
            putJsonArray("center") { add((l.bounds[0] + l.bounds[2]) / 2); add((l.bounds[1] + l.bounds[3]) / 2) }
            put("source", "ocr")
        }
    })

    private fun key(text: String) = text.lowercase().filter(Char::isLetterOrDigit)

    private fun same(a: String, b: String) = a == b || min(a.length, b.length) >= SHORTEST_PART && (a in b || b in a)

    /** How much of [a] lies on [b]. */
    private fun share(a: List<Int>, b: List<Int>): Double {
        val area = box(a) ?: return 0.0
        if (box(b) == null) return 0.0
        val wide = (min(a[2], b[2]) - max(a[0], b[0])).toLong()
        val high = (min(a[3], b[3]) - max(a[1], b[1])).toLong()
        return if (wide <= 0 || high <= 0) 0.0 else (wide * high).toDouble() / area
    }

    /** The area of a box that is one. */
    private fun box(b: List<Int>): Long? = b.takeIf { it.size == 4 && it[2] > it[0] && it[3] > it[1] }?.let { (it[2] - it[0]).toLong() * (it[3] - it[1]) }
}
