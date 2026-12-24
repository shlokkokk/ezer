package com.shlok.ezer.ui.components

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The name of a tapped row flies up and grows into the title of the page it opens, and flies back when the page closes.
 * A row and a title belong together when they say the same words, so no page has to register anything: where the
 * words differ, the page simply slides in. Drawn over both pages, so neither page's own movement tears it.
 */
@Stable
internal class PageFlight(private val scope: CoroutineScope) {
    /** One of the two texts: where it is now and how it was set. */
    class Spot {
        var at: LayoutCoordinates? = null
        var text: TextLayoutResult? = null
        val flies: Boolean get() = at?.isAttached == true && text?.lineCount == 1
    }

    private class Leg(val title: String, val from: Rect, val fromText: TextLayoutResult, val to: Spot)
    private class Start(val title: String, val fromRow: Boolean, val from: Rect, val text: TextLayoutResult)

    var layer: LayoutCoordinates? = null
    private val openedFrom = HashMap<String, Any>()
    private var ready: Start? = null
    private var leg by mutableStateOf<Leg?>(null)
    private val progress = Animatable(1f)
    private var job: Job? = null
    private var waiting: Job? = null

    /** The row [row] was tapped. */
    fun tapped(title: String, row: Any, spot: Spot) {
        openedFrom[title] = row
        ready(title, spot, fromRow = true)
    }

    /** The page with this title starts to close, or is covered by another one. */
    fun leaves(title: String, spot: Spot) {
        if (title in openedFrom) ready(title, spot, fromRow = false)
    }

    private fun ready(title: String, spot: Spot, fromRow: Boolean) {
        val text = spot.text ?: return
        ready = if (spot.flies) Start(title, fromRow, rect(spot) ?: return, text) else null
        waiting?.cancel()
        // Counted in frames, not in time: a page that is slow to build takes one long frame and still gets its flight.
        waiting = scope.launch {
            repeat(FRESH_FRAMES) { withFrameNanos {} }
            ready = null
        }
    }

    /** The other text of the pair is in place: go. A row waits for a title and a title for a row, never for its own kind. */
    fun arrives(title: String, spot: Spot, isRow: Boolean) {
        val start = ready?.takeIf { it.title == title && it.fromRow != isRow } ?: return
        if (!spot.flies) return
        ready = null
        waiting?.cancel()
        // Turned around half way: continue from where the text is, not from where it wanted to be.
        val from = leg?.takeIf { it.title == title }?.let(::shown) ?: start.from
        leg = Leg(title, from, start.text, spot)
        job?.cancel()
        job = scope.launch {
            progress.snapTo(0f)
            progress.animateTo(1f, EzerMotion.standard(false))
            leg = null
        }
    }

    fun isFrom(title: String, row: Any): Boolean = openedFrom[title] == row

    fun flying(title: String): Boolean = leg?.title == title

    private fun rect(spot: Spot): Rect? {
        val at = spot.at?.takeIf { it.isAttached } ?: return null
        val text = spot.text ?: return null
        val on = layer?.takeIf { it.isAttached } ?: return null
        // A sheet or a popup is a window of its own. Compose throws when asked where something in it lies in the page.
        if (on.findRootCoordinates() !== at.findRootCoordinates()) return null
        val left = text.getLineLeft(0)
        val start = on.localPositionOf(at, Offset(left, 0f))
        val end = on.localPositionOf(at, Offset(text.getLineRight(0), text.size.height.toFloat()))
        return Rect(start, end)
    }

    private fun shown(leg: Leg): Rect = lerp(leg.from, rect(leg.to) ?: leg.from, progress.value)

    fun ContentDrawScope.drawFlight() {
        val leg = leg ?: return
        val to = leg.to.text ?: return
        val place = shown(leg)
        val p = progress.value
        // The two texts differ in weight, so one fades into the other on the way.
        val mix = (p * 1.6f).coerceIn(0f, 1f)
        for ((text, alpha) in listOf(leg.fromText to 1f - mix, to to mix)) {
            val width = text.getLineRight(0) - text.getLineLeft(0)
            if (alpha <= 0f || width <= 0f) continue
            val size = place.width / width
            translate(place.left - text.getLineLeft(0) * size, place.top) {
                scale(size, size, Offset.Zero) { drawText(text, alpha = alpha) }
            }
        }
    }

    private companion object {
        /** A tap whose page has another title must not start a flight much later. */
        const val FRESH_FRAMES = 20
    }
}

internal val LocalPageFlight = compositionLocalOf<PageFlight?> { null }

/** True while this page, and every page around it, is the one being shown or opened. */
val LocalPageShown = compositionLocalOf { true }

/** From 0 to 1 while the page arrives. Read it only while drawing. */
internal val LocalPageArrival = compositionLocalOf<State<Float>?> { null }

/** The outermost [NavSlide] holds the flight, so a row inside settings can also open a page outside it. */
@Composable
internal fun FlightLayer(modifier: Modifier, content: @Composable (Modifier) -> Unit) {
    if (LocalPageFlight.current != null) return content(modifier)
    val scope = rememberCoroutineScope()
    val flight = remember { PageFlight(scope) }
    Box(modifier.onPlaced { flight.layer = it }.drawWithContent { drawContent(); with(flight) { drawFlight() } }) {
        CompositionLocalProvider(LocalPageFlight provides flight.takeUnless { EzerTheme.reduceMotion }) { content(Modifier) }
    }
}

/** For the name of a row that opens a page. */
@Composable
internal fun Modifier.fliesFromRow(title: String, row: Any, spot: PageFlight.Spot): Modifier {
    val flight = LocalPageFlight.current ?: return this
    val shown = LocalPageShown.current
    return onPlaced {
        spot.at = it
        if (shown && flight.isFrom(title, row)) flight.arrives(title, spot, isRow = true)
    }.graphicsLayer { alpha = if (flight.flying(title) && flight.isFrom(title, row)) 0f else 1f }
}

/** For the large title of a page. */
@Composable
internal fun Modifier.fliesToTitle(title: String, spot: PageFlight.Spot): Modifier {
    val flight = LocalPageFlight.current ?: return this
    val shown = LocalPageShown.current
    val was = remember { booleanArrayOf(shown) }
    SideEffect {
        if (was[0] && !shown) flight.leaves(title, spot)
        was[0] = shown
    }
    return onPlaced {
        spot.at = it
        if (shown) flight.arrives(title, spot, isRow = false)
    }.graphicsLayer { alpha = if (flight.flying(title)) 0f else 1f }
}

/** 1 while the page is or becomes visible, 0 while it leaves. */
internal val EnterExitState.arrived: Float get() = if (this == EnterExitState.Visible) 1f else 0f

/** How far a row that lies [down] (0 top, 1 bottom) still is from its place. The title goes first, rows further down later. */
fun cascade(arrival: Float, down: Float): Float {
    val start = down.coerceIn(0f, 1f) * 0.35f + 0.2f
    val left = 1f - ((arrival - start) / (1f - start)).coerceIn(0f, 1f)
    return left * left
}
