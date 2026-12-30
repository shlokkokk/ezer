package com.shlok.ezer.ui.components

import com.shlok.ezer.diag.EzerLog
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import com.shlok.ezer.ui.theme.EzerShapes
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.unit.IntOffset
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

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

/** Where back leads: [to] is the page that shows already while the user still pulls, [go] is what back does. */
class PageBack<T>(val to: T, val go: () -> Unit)

/**
 * Shows the page for [targetState] and moves between pages. With [back], the back swipe pulls the page aside, and the page
 * before it shows below until the user lets go. Without it, the page handles back itself.
 */
@Composable
fun <T> NavSlide(
    targetState: T,
    depth: (T) -> Int,
    modifier: Modifier = Modifier,
    states: PageStates? = null,
    pageKey: (T) -> String = { it.toString() },
    back: PageBack<T>? = null,
    content: @Composable AnimatedContentScope.(T) -> Unit,
) {
    val reduce = EzerTheme.reduceMotion
    if (states != null) {
        val key = pageKey(targetState)
        val level = depth(targetState)
        SideEffect { states.enter(key, level) }
    }
    val shown = LocalPageShown.current
    val moving = remember { SeekableTransitionState(targetState) }
    val ground = remember { depth(targetState) }
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(targetState, reduce) {
        val began = System.nanoTime()
        val opens = moving.currentState != targetState
        if (reduce) moving.snapTo(targetState) else {
            // The first frame of a page with much on it can take longer than the whole move, which would then be over before
            // anyone sees it. So a page is built and drawn at its starting place first, and the move begins after that.
            if (opens && moving.targetState == moving.currentState) {
                moving.seekTo(0f, targetState)
                repeat(BUILT_FRAMES) { withFrameNanos {} }
            }
            moving.animateTo(targetState)
        }
        pulled = false
        EzerLog.d(PAGE_TAG) { "page ${pageName(targetState)}" + if (opens) ", there after ${(System.nanoTime() - began) / 1_000_000} ms" else "" }
    }
    val scope = rememberCoroutineScope()
    val target by rememberUpdatedState(targetState)
    val settling = remember { arrayOfNulls<Job>(1) }
    // Always here, below the back handlers of the page itself, so a page with something open closes that first.
    PredictiveBackHandler(enabled = shown && back != null) { swipe ->
        val goes = back
        settling[0]?.cancel()
        try {
            swipe.collect {
                if (reduce || goes == null) return@collect
                pulled = true
                moving.seekTo(it.progress.coerceIn(0f, 1f) * PULL_SHARE, goes.to)
            }
            goes?.go?.invoke()
        } finally {
            settling[0] = scope.launch {
                // A page can ask before it closes, so after back the same page may still be the one to show.
                withFrameNanos {}
                if (moving.currentState == target) moving.pushBack(target) else moving.animateTo(target)
                pulled = false
            }
        }
    }
    FlightLayer(modifier) { inner ->
        rememberTransition(moving, label = "nav-slide").AnimatedContent(
            modifier = inner,
            // The deeper page is always above. A place given per move would be the same for two pages after going back twice.
            // The first page has no place of its own, so all others are counted from it.
            transitionSpec = {
                // While the finger pulls, this is the page before. The parameter of the same name is still the open one.
                val to = depth(this.targetState)
                val forward = to >= depth(initialState)
                if (reduce) ContentTransform(fadeIn(snap()), fadeOut(snap()), sizeTransform = null)
                else (if (pulled) pageAside() else pageChange(forward)).apply { targetContentZIndex = (to - ground).toFloat() }
            },
            contentKey = { if (states != null) pageKey(it) else it },
        ) { page ->
            val current = if (states != null) pageKey(page) == pageKey(targetState) else page == targetState
            // The finger moves along the whole length of the change. Anything longer than the page itself would let it fade while still held.
            val arrival = transition.animateFloat({ if (reduce || pulled) snap() else EzerMotion.arrive() }, label = "arrival") { it.arrived }
            CompositionLocalProvider(LocalPageShown provides (shown && current), LocalPageArrival provides arrival.takeUnless { reduce || pulled }) {
                Box(if (pulled && page == moving.currentState) Modifier.heldPage() else Modifier, propagateMinConstraints = true) {
                    if (states != null) states.holder.SaveableStateProvider(pageKey(page)) { content(page) }
                    else content(page)
                }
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
    NavSlide(
        open, depth = { if (it == null) 0 else 1 }, states = rememberPageStates(), pageKey = { it?.toString().orEmpty() },
        back = if (open == null) null else PageBack(null, onClose),
    ) { at -> if (at == null) home() else page(at) }
}

/** The new page comes in a short way from the side it lives on, above the old one, which steps aside. Back is the same in reverse. */
private fun pageChange(forward: Boolean): ContentTransform {
    val slide = EzerMotion.standard<IntOffset>(false)
    val fade = EzerMotion.quick<Float>(false)
    // Every page fills the window, so there is no size to animate, and the old page can go as soon as it is gone.
    return if (forward) ContentTransform(
        slideInHorizontally(slide) { it / PAGE_STEP } + fadeIn(fade),
        slideOutHorizontally(slide) { -it / PAGE_STEP } + fadeOut(fade), sizeTransform = null,
    ) else ContentTransform(
        slideInHorizontally(slide) { -it / PAGE_STEP } + fadeIn(fade),
        slideOutHorizontally(slide) { it / PAGE_STEP } + fadeOut(fade), sizeTransform = null,
    )
}

/** The page under the finger gets edges of its own, so the one below is clearly another page. */
@Composable
private fun Modifier.heldPage(): Modifier =
    clip(EzerShapes.Sheet).background(EzerTheme.colors.bg).border(1.dp, EzerTheme.colors.hair, EzerShapes.Sheet)

/** The page was not left: what the finger pulled aside goes back the same way. */
private suspend fun <T> SeekableTransitionState<T>.pushBack(page: T) {
    if (targetState == page) return
    coroutineScope {
        animate(fraction, 0f, animationSpec = EzerMotion.standard(false)) { at, _ ->
            launch { if (at > 0f && targetState != page) seekTo(at) }
        }
    }
    snapTo(page)
}

/** The page under the finger moves aside in step with it, and only fades once it is let go. */
private fun pageAside(): ContentTransform {
    fun <T> even(): FiniteAnimationSpec<T> = tween(PULL_MS, easing = LinearEasing)
    return ContentTransform(
        slideInHorizontally(even()) { -it / PAGE_STEP } + fadeIn(even(), initialAlpha = 0.5f),
        slideOutHorizontally(even()) { it / 3 } + scaleOut(even(), targetScale = 0.85f) +
            fadeOut(tween(PULL_MS - FADE_AFTER_MS, FADE_AFTER_MS, LinearEasing)),
        sizeTransform = null,
    )
}

/** One frame to build and draw the page, one to know that it is done. */
private const val BUILT_FRAMES = 2
private const val PAGE_STEP = 7
private const val PULL_MS = 300

/** How much of the way a page goes while it is still held. */
private const val PULL_SHARE = 0.6f
private const val FADE_AFTER_MS = 190

private const val PAGE_TAG = "EzerPage"

/** Only the kind of page. What it was opened with can hold something of the user. */
private fun pageName(page: Any?): String = when (page) {
    null -> "back at the first one"
    is Enum<*> -> page.name
    is Pair<*, *> -> pageName(page.first)
    else -> page.javaClass.simpleName
}
