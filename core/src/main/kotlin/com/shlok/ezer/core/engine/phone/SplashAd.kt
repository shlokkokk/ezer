package com.shlok.ezer.core.engine.phone

import com.shlok.ezer.core.screen.uistate.SkipNode
import com.shlok.ezer.core.screen.uistate.SkipScan
import com.shlok.ezer.core.screen.uistate.VisibleTextLine

/** Tells the button that ends the ad an app opens with from everything else on that screen. */
object SplashAd {
    /** With fewer elements than this the app may have drawn its ad as one picture. */
    const val OCR_PAGE_ELEMENTS: Int = 10

    /** Where to tap, in pixels, and [how] it was found. */
    data class Target(val x: Int, val y: Int, val label: String, val how: String)

    /** "Skip 3", "5s | Skip ad" and "Close ad", but not "Skip intro": nothing may be left over. */
    fun isSkipText(raw: String): Boolean = raw.length <= LONGEST && raw.lowercase().replace(BETWEEN, "").let { SKIP.matches(it) || CLOSE.matches(it) }

    fun pick(scan: SkipScan, pkg: String): SkipNode? {
        // Over another app a tap would land on something nobody asked for.
        if (scan.packageName != pkg) return null
        return scan.nodes.firstOrNull { small(it.bounds) && if (it.text.isBlank()) namedSkip(it.id) else isSkipText(it.text) }
    }

    private fun namedSkip(id: String?): Boolean = id != null && NAME.containsMatchIn(id.substringAfterLast('/').lowercase())

    fun findInText(lines: List<VisibleTextLine>, width: Int, height: Int): Target? =
        lines.firstOrNull { small(it.bounds) && isSkipText(it.text) }?.let { (text, b) ->
            Target(pixel(b[0] + b[2], width), pixel(b[1] + b[3], height), text.trim(), "ocr")
        }

    private fun pixel(twice: Int, size: Int) = twice / 2 * (size - 1) / 999

    /** A page that is all "Skip" is no button. */
    private fun small(bounds: List<Int>): Boolean {
        if (bounds.size != 4) return false
        return bounds[2] - bounds[0] in 1..500 && bounds[3] - bounds[1] in 1..125
    }

    private const val LONGEST = 40
    private val BETWEEN = Regex("[^\\p{L}\\p{N}]+")
    private const val COUNT = "([0-9]{1,2}(s|sec)?)"
    private val SKIP = Regex("$COUNT?skip(ads?)?$COUNT?")
    private val CLOSE = Regex("$COUNT?closeads?$COUNT?|(?:$COUNT)close")
    private val NAME = Regex("skip|(splash|ad)_?close|close_?ad")
}
