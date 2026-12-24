package com.shlok.ezer.chat.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.shlok.ezer.platform.TouchFeedback.Moment
import com.shlok.ezer.ui.theme.EzerHaptics
import com.shlok.ezer.ui.theme.rememberHaptics

internal val LocalMenuSlide = staticCompositionLocalOf<MenuSlide?> { null }

/**
 * Holding something opens its menu, and the same finger can go on to an entry and let go there. Letting go without having
 * moved leaves the menu open for a normal tap.
 */
@Stable
internal class MenuSlide {
    private class Entry(val place: () -> LayoutCoordinates?, val run: () -> Unit)

    private val entries = LinkedHashMap<String, Entry>()

    /** The entry under the finger. */
    var over by mutableStateOf<String?>(null)
        private set

    val open: Boolean get() = entries.isNotEmpty()

    fun put(key: String, place: () -> LayoutCoordinates?, run: () -> Unit) { entries[key] = Entry(place, run) }

    fun remove(key: String) {
        entries -= key
        if (over == key) over = null
    }

    /** Moves the finger to [at] in the window, or away with null. True when it came to another entry. */
    fun moveTo(at: Offset?): Boolean {
        val next = at?.let { entries.entries.firstOrNull { (_, e) -> e.place()?.takeIf { it.isAttached }?.boundsInWindow()?.contains(at) == true }?.key }
        if (next == over) return false
        over = next
        return next != null
    }

    fun letGo() {
        val chosen = over?.let(entries::get)
        over = null
        chosen?.run?.invoke()
    }
}

/** Goes around both the things that are held and their menus. */
@Composable
internal fun MenuSlideHost(modifier: Modifier, content: @Composable BoxWithConstraintsScope.() -> Unit) {
    val slide = remember { MenuSlide() }
    BoxWithConstraints(modifier.slidesToChoose(slide)) {
        CompositionLocalProvider(LocalMenuSlide provides slide) { content() }
    }
}

internal fun Modifier.slidesToChoose(slide: MenuSlide): Modifier = composed {
    val haptics: EzerHaptics = rememberHaptics()
    val origin = remember { arrayOfNulls<LayoutCoordinates>(1) }
    onGloballyPositioned { origin[0] = it }.pointerInput(slide) {
        awaitPointerEventScope {
            while (true) {
                val down = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.changedToDownIgnoreConsumed() } ?: continue
                // A finger that comes down on an open menu is a normal tap.
                if (slide.open) continue
                var start: Offset? = null
                var moved = false
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    if (change == null) { slide.moveTo(null); break }
                    if (slide.open) {
                        val from = start ?: change.position.also { start = it }
                        if ((change.position - from).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (moved && slide.moveTo(origin[0]?.takeIf { it.isAttached }?.localToWindow(change.position))) haptics.perform(Moment.Slot)
                        // The list under the menu must not scroll along.
                        change.consume()
                    } else if (start != null) break
                    if (change.changedToUpIgnoreConsumed()) {
                        if (moved) slide.letGo()
                        break
                    }
                }
            }
        }
    }
}

@Composable
internal fun Modifier.slideEntry(key: String, onClick: () -> Unit): Modifier {
    val slide = LocalMenuSlide.current ?: return this
    val run by rememberUpdatedState(onClick)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(slide, key) {
        slide.put(key, { place[0] }) { run() }
        onDispose { slide.remove(key) }
    }
    return onGloballyPositioned { place[0] = it }
}
