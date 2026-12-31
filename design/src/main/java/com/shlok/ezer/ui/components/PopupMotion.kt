package com.shlok.ezer.ui.components

import androidx.compose.runtime.DisposableEffect
import com.shlok.ezer.diag.EzerLog
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.shlok.ezer.design.R
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme

/** A small window grows out of the page and settles, passing its size a little on the way. */
@Composable
fun Modifier.popsIn(): Modifier {
    val reduce = EzerTheme.reduceMotion
    val size = remember { Animatable(if (reduce) 1f else 0f) }
    val shown = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) { size.animateTo(1f, EzerMotion.expressive(reduce)) }
    LaunchedEffect(Unit) { shown.animateTo(1f, EzerMotion.quick(reduce)) }
    return graphicsLayer {
        scaleX = 0.9f + 0.1f * size.value
        scaleY = scaleX
        translationY = 16.dp.toPx() * (1f - size.value)
        alpha = shown.value
    }
}

/**
 * The content of a dialog that covers the whole screen: it rises from below and goes back down there, so that it is clear
 * the page under it is still where it was.
 */
@Composable
fun FullPage(content: @Composable () -> Unit) {
    PopupLeaves(sheet = true)
    val reduce = EzerTheme.reduceMotion
    val risen = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) { risen.animateTo(1f, EzerMotion.standard(reduce)) }
    Box(Modifier.fillMaxSize().graphicsLayer { translationY = size.height * (1f - risen.value) }) { content() }
}

/**
 * Lets a dialog or sheet leave smoothly. A page closes one by not drawing it any more, which leaves nothing to animate, so
 * the window itself does it. Goes inside the content of the dialog. With [still] the content does all of it.
 */
@Composable
fun PopupLeaves(sheet: Boolean = false, still: Boolean = false) {
    val reduce = EzerTheme.reduceMotion
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    SideEffect {
        window.setWindowAnimations(if (reduce || still) 0 else if (sheet) R.style.EzerSheetWindow else R.style.EzerDialogWindow)
    }
    if (EzerLog.detailed) DisposableEffect(window) {
        TapRecorder.watch(window)
        EzerLog.d(TapRecorder.TAG) { if (sheet) "a sheet opens" else "a popup opens" }
        onDispose { EzerLog.d(TapRecorder.TAG) { if (sheet) "the sheet closes" else "the popup closes" } }
    }
}

/** The one look of a menu that opens from a button. */
@Composable
fun EzerMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 4.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = EzerTheme.colors
    DropdownMenu(
        expanded, onDismissRequest, modifier.border(0.5.dp, c.edge, EzerShapes.Card).recordsTaps(), offset = offset,
        shape = EzerShapes.Card, containerColor = c.surface, tonalElevation = 0.dp, shadowElevation = 8.dp, content = content,
    )
}
