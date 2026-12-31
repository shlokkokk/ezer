package com.shlok.ezer.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/**
 * Where a picture lies on the whole screen. It is shown whole if that leaves it readable; a very long one (a web page from
 * top to bottom) fills the width instead and scrolls.
 */
internal class ScreenshotFrame(image: Size, val screen: Size) {
    val base: Size = run {
        val ratio = image.width / image.height
        val whole = minOf(screen.width, screen.height * ratio)
        val width = if (ratio < LONG) minOf(screen.width, screen.height * READABLE) else whole
        Size(width, width / ratio)
    }

    fun rect(at: Offset, zoom: Float): Rect = Rect(at, base * zoom)

    /** In the middle where there is room, otherwise without a gap at either edge. */
    fun keep(at: Offset, zoom: Float): Offset = Offset(
        keep(at.x, base.width * zoom, screen.width), keep(at.y, base.height * zoom, screen.height),
    )

    /** The place after zooming, so that what lies under [around] stays there. */
    fun zoomed(at: Offset, from: Float, to: Float, around: Offset): Offset = keep(around - (around - at) * (to / from), to)

    /** Pulling down closes the picture only from its upper edge, so a long one can be read back up. */
    fun atTop(at: Offset, zoom: Float): Boolean = zoom <= 1f && (base.height <= screen.height || at.y >= 0f)

    private fun keep(at: Float, size: Float, room: Float): Float =
        if (size <= room) (room - size) / 2 else at.coerceIn(room - size, 0f)

    companion object {
        /** Taller than any phone's screen. */
        const val LONG = 0.4f
        private const val READABLE = 0.6f
        const val MOST_ZOOM = 5f
    }
}
