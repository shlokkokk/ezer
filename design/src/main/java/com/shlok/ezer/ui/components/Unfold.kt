package com.shlok.ezer.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme

/** What a tap on a row shows below it. It opens from under the row, and what is below makes room for it. */
@Composable
fun Unfold(open: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val reduce = EzerTheme.reduceMotion
    AnimatedVisibility(
        open, modifier,
        enter = if (reduce) EnterTransition.None
            else expandVertically(EzerMotion.standard(false), Alignment.Top) + fadeIn(EzerMotion.standard(false)),
        exit = if (reduce) ExitTransition.None
            else shrinkVertically(EzerMotion.standard(false), Alignment.Top) + fadeOut(EzerMotion.quick(false)),
    ) { Column(Modifier.fillMaxWidth(), content = content) }
}

/** For an arrow that points ahead while its row is closed, and down while it is open. */
@Composable
fun Modifier.turnsWhen(open: Boolean): Modifier {
    val down = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -90f else 90f
    val angle by animateFloatAsState(if (open) down else 0f, EzerMotion.expressive(EzerTheme.reduceMotion), label = "turn")
    return graphicsLayer { rotationZ = angle }
}
