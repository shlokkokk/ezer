package com.shlok.ezer.task

import android.graphics.Bitmap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

/**
 * Decides how long a picture of the hidden screen is kept back while the app on it has not drawn anything yet. Without this the
 * user sees a grey page for a moment: the screen starts empty, and every app first shows an empty page of its own.
 *
 * An app that stays empty is shown in the end, so the user can see that nothing happens.
 */
internal class BlankHold(private val atStartMs: Long = 2_500, private val laterMs: Long = 700) {
    private var emptySince: Long? = null
    private var limit = atStartMs

    /** How many milliseconds the picture has to wait. 0 means that it can be shown now. */
    fun waitFor(blank: Boolean, now: Long): Long {
        if (!blank) {
            emptySince = null
            limit = laterMs
            return 0
        }
        val since = emptySince ?: now.also { emptySince = it }
        return (since + limit - now).coerceAtLeast(0)
    }

    fun forget() { emptySince = null }
}

/** Leaves out pictures of a page that is still empty, see [BlankHold]. A null, for "no picture allowed", passes at once. */
internal fun <T : Any> Flow<T?>.onceDrawn(blank: (T) -> Boolean, now: () -> Long, hold: BlankHold = BlankHold()): Flow<T?> = channelFlow {
    collectLatest { frame ->
        if (frame == null) hold.forget() else delay(hold.waitFor(blank(frame), now()))
        send(frame)
    }
}

internal fun Bitmap.looksEmpty(): Boolean = !isRecycled && looksEmpty(width, height, ::getPixel)

/**
 * True when nothing is drawn around the middle: one flat colour, or the page an app shows while it starts, which is a flat
 * colour with an icon in the middle.
 */
internal fun looksEmpty(width: Int, height: Int, pixel: (Int, Int) -> Int): Boolean {
    if (width < GRID || height < GRID) return false
    val first = pixel(width / (GRID * 2), height / (GRID * 2))
    for (row in 0 until GRID) for (column in 0 until GRID) {
        if (row in MIDDLE && column in MIDDLE) continue
        val at = pixel((column * 2 + 1) * width / (GRID * 2), (row * 2 + 1) * height / (GRID * 2))
        if (!alike(first, at)) return false
    }
    return true
}

private fun alike(a: Int, b: Int): Boolean =
    (0..24 step 8).all { shift -> abs((a ushr shift and 0xFF) - (b ushr shift and 0xFF)) <= TOLERANCE }

private const val GRID = 24
private val MIDDLE = 7..16
private const val TOLERANCE = 6
