package com.shlok.ezer.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme

enum class Route { Chat, Settings, Memory, Skills, Plans, Browser, Files, Run, Source, PhoneSetup, Models, Usage, SpeechModel, VoiceModel, ImageModel, Welcome, ModelSetup, About, License, UpdateMirrors, Teach, Calls, Report, Playback, Persona, VoiceCatalog, RealtimeVoice, VoiceServices, CallMode, CallThink, VoiceCall, VideoModel, VoicePacks, MiniApps }

internal fun com.shlok.ezer.core.self.SelfScreen.route(): Route = when (this) {
    com.shlok.ezer.core.self.SelfScreen.Chat -> Route.Chat
    com.shlok.ezer.core.self.SelfScreen.Settings -> Route.Settings
    com.shlok.ezer.core.self.SelfScreen.Memory -> Route.Memory
    com.shlok.ezer.core.self.SelfScreen.Plans -> Route.Plans
    com.shlok.ezer.core.self.SelfScreen.Browser -> Route.Browser
    com.shlok.ezer.core.self.SelfScreen.Models -> Route.Models
    com.shlok.ezer.core.self.SelfScreen.Usage -> Route.Usage
    com.shlok.ezer.core.self.SelfScreen.About -> Route.About
}

enum class PageStyle {
    
    PlainList,
    
    Own,
}

val Route.style: PageStyle
    get() = when (this) {
        Route.Settings, Route.Models, Route.Usage, Route.SpeechModel, Route.VoiceModel, Route.ImageModel, Route.VideoModel,
        Route.VoicePacks, Route.VoiceServices, Route.VoiceCatalog, Route.RealtimeVoice, Route.CallMode, Route.CallThink,
        Route.Persona, Route.About, Route.License, Route.UpdateMirrors, Route.Browser, Route.Files, Route.Memory, Route.Skills,
        Route.Plans, Route.MiniApps, Route.PhoneSetup, Route.Teach, Route.Calls,
        -> PageStyle.PlainList
        Route.Chat, Route.Welcome, Route.ModelSetup, Route.VoiceCall, Route.Run, Route.Source,
        Route.Report, Route.Playback,
        -> PageStyle.Own
    }

@Composable
fun RouteStyle(style: PageStyle, content: @Composable () -> Unit) {
    when (style) {
        PageStyle.PlainList -> com.shlok.ezer.ui.components.PlainListTheme(content)
        PageStyle.Own -> content()
    }
}

@Stable
class NavStack(initial: List<Route> = listOf(Route.Chat), fromDrawer: Boolean = false) {
    var stack: List<Route> by mutableStateOf(normalize(initial))
        private set

    
    private var fromDrawer = fromDrawer && stack.size > 1

    
    var reopenDrawer: Boolean by mutableStateOf(false)
        private set

    
    var resetSerial: Int by mutableStateOf(0)
        private set

    val current: Route get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    
    fun push(route: Route) {
        if (route == Route.Chat) return reset()
        if (current != route) stack = stack + route
    }

    
    fun pushFromDrawer(route: Route) {
        fromDrawer = true
        push(route)
    }

    fun back(): Boolean {
        if (!canGoBack) return false
        stack = stack.dropLast(1)
        if (!canGoBack && fromDrawer) {
            fromDrawer = false
            reopenDrawer = true
        }
        return true
    }

    
    fun bringToTop(route: Route) {
        if (route == Route.Chat) return reset()
        val at = stack.indexOf(route)
        stack = if (at < 0) stack + route else stack.take(at + 1)
    }

    
    fun leave(route: Route) {
        if (route == Route.Chat || route !in stack) return
        if (current == route) back() else stack = stack - route
    }

    fun drawerReopened() {
        reopenDrawer = false
    }

    
    fun show(route: Route) {
        fromDrawer = false
        stack = normalize(listOf(route))
    }

    
    fun reset() {
        fromDrawer = false
        reopenDrawer = false
        stack = listOf(Route.Chat)
        resetSerial++
    }

    companion object {
        private const val DRAWER_MARK = "fromDrawer"

        private fun normalize(list: List<Route>): List<Route> =
            listOf(Route.Chat) + list.filter { it != Route.Chat }

        val Saver: Saver<NavStack, ArrayList<String>> = Saver(
            save = { ArrayList(it.stack.map(Route::name) + listOfNotNull(DRAWER_MARK.takeIf { _ -> it.fromDrawer })) },
            restore = { names ->
                NavStack(names.mapNotNull { n -> Route.entries.firstOrNull { it.name == n } }, fromDrawer = DRAWER_MARK in names)
            },
        )
    }
}

@Composable
fun rememberNavStack(first: Route = Route.Chat): NavStack =
    rememberSaveable(saver = NavStack.Saver) { NavStack(listOf(first)) }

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
    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        transitionSpec = {
            if (reduce) {
                fadeIn(snap()) togetherWith fadeOut(snap())
            } else {
                val slide = tween<IntOffset>(EzerMotion.PAGE_MS, easing = EzerMotion.Decelerate)
                val forward = depth(targetState) >= depth(initialState)
                val spec = if (forward) {
                    (slideInHorizontally(slide) { it } + fadeIn(tween(140, easing = EzerMotion.Decelerate))) togetherWith
                        (slideOutHorizontally(slide) { -it / EzerMotion.NAV_PARALLAX } + fadeOut(tween(200, easing = EzerMotion.Decelerate)))
                } else {
                    (slideInHorizontally(slide) { -it / EzerMotion.NAV_PARALLAX } + fadeIn(tween(180, easing = EzerMotion.Decelerate))) togetherWith
                        (slideOutHorizontally(slide) { it } + fadeOut(tween(EzerMotion.PAGE_MS, easing = EzerMotion.Decelerate)))
                }
                spec.apply { targetContentZIndex = if (forward) 1f else -1f }
            }
        },
        label = "nav-slide",
        contentKey = { if (states != null) pageKey(it) else it },
    ) { page ->
        if (states != null) states.holder.SaveableStateProvider(pageKey(page)) { content(page) }
        else content(page)
    }
}
