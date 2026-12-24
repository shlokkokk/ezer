package com.shlok.ezer.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme

@Stable
class PageStates internal constructor(
    internal val holder: SaveableStateHolder,
    private val depths: HashMap<String, Int>,
    private val keep: (String) -> Boolean,
) {
    
    internal fun enter(key: String, depth: Int) {
        for (gone in stalePages(depths, key, depth, keep)) {
            depths -= gone
            holder.removeState(gone)
        }
        depths[key] = depth
    }

    internal companion object {
        
        fun stalePages(known: Map<String, Int>, key: String, depth: Int, keep: (String) -> Boolean): List<String> =
            known.filter { (k, d) -> k != key && d >= depth && !keep(k) }.keys.toList()

        val DepthsSaver: Saver<HashMap<String, Int>, ArrayList<String>> = Saver(
            save = { m -> ArrayList(m.map { (k, d) -> "$d:$k" }) },
            restore = { list -> HashMap(list.associate { it.substringAfter(':') to it.substringBefore(':').toInt() }) },
        )
    }
}

@Composable
fun rememberPageStates(keep: (String) -> Boolean = { false }): PageStates {
    val holder = rememberSaveableStateHolder()
    val depths = rememberSaveable(saver = PageStates.DepthsSaver) { HashMap() }
    return remember(holder, depths) { PageStates(holder, depths, keep) }
}

@Composable
fun <T> NavSlide(
    targetState: T,
    depth: (T) -> Int,
    modifier: Modifier = Modifier,
    states: PageStates? = null,
    pageKey: (T) -> String = { it.toString() },
    content: @Composable AnimatedContentScope.(T) -> Unit,
) {
    val reduce = EzerTheme.reduceMotion
    if (states != null) {
        val key = pageKey(targetState)
        val level = depth(targetState)
        SideEffect { states.enter(key, level) }
    }
    val shown = LocalPageShown.current
    FlightLayer(modifier) { inner ->
        AnimatedContent(
            targetState = targetState,
            modifier = inner,
            transitionSpec = {
                val forward = depth(targetState) >= depth(initialState)
                if (reduce) ContentTransform(fadeIn(snap()), fadeOut(snap()), sizeTransform = null)
                else pageChange(forward)
            },
            label = "nav-slide",
            contentKey = { if (states != null) pageKey(it) else it },
        ) { page ->
            val current = if (states != null) pageKey(page) == pageKey(targetState) else page == targetState
            val arrival = transition.animateFloat({ if (reduce) snap() else EzerMotion.arrive() }, label = "arrival") { it.arrived }
            CompositionLocalProvider(LocalPageShown provides (shown && current), LocalPageArrival provides arrival.takeUnless { reduce }) {
                if (states != null) states.holder.SaveableStateProvider(pageKey(page)) { content(page) }
                else content(page)
            }
        }
    }
}

/**
 * A page with pages of its own behind its rows. [open] is null for the page itself. Each keeps its scroll place, and back
 * returns to [home].
 */
@Composable
fun <T : Any> SubPages(open: T?, onClose: () -> Unit, page: @Composable (T) -> Unit, home: @Composable () -> Unit) {
    NavSlide(open, depth = { if (it == null) 0 else 1 }, states = rememberPageStates(), pageKey = { it?.toString().orEmpty() }) { at ->
        if (at == null) home() else {
            BackHandler(enabled = open == at, onBack = onClose)
            page(at)
        }
    }
}

/** The new page comes in a short way from the side it lives on, above the old one, which steps aside. Back is the same in reverse. */
private fun pageChange(forward: Boolean): ContentTransform {
    val slide = EzerMotion.standard<IntOffset>(false)
    val fade = EzerMotion.quick<Float>(false)
    // Every page fills the window, so there is no size to animate, and the old page can go as soon as it is gone.
    return if (forward) ContentTransform(
        slideInHorizontally(slide) { it / PAGE_STEP } + fadeIn(fade),
        slideOutHorizontally(slide) { -it / PAGE_STEP } + fadeOut(fade), targetContentZIndex = 1f, sizeTransform = null,
    ) else ContentTransform(
        slideInHorizontally(slide) { -it / PAGE_STEP } + fadeIn(fade),
        slideOutHorizontally(slide) { it / PAGE_STEP } + fadeOut(fade), targetContentZIndex = -1f, sizeTransform = null,
    )
}

private const val PAGE_STEP = 7
