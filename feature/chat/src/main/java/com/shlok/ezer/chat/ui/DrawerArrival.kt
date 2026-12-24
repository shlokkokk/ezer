package com.shlok.ezer.chat.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.components.cascade

/** How much of the menu shows, from 0 to 1. Null when it does not slide. */
internal val LocalDrawerReveal = compositionLocalOf<(() -> Float)?> { null }

/** The rows of the menu come in one after the other. They hang on the menu itself, so a slow swipe moves them too. */
@Composable
internal fun Modifier.drawerArrives(): Modifier {
    val reveal = LocalDrawerReveal.current ?: return this
    val way = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else -1f
    val down = remember { floatArrayOf(0f) }
    return onPlaced {
        val all = it.findRootCoordinates()
        if (all.size.height > 0) down[0] = all.localPositionOf(it, Offset.Zero).y / all.size.height
    }.graphicsLayer {
        val away = cascade(reveal(), down[0])
        translationX = way * away * 40.dp.toPx()
        alpha = 1f - away
    }
}
