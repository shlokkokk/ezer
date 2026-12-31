package com.shlok.ezer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme

/**
 * The box of a field one can write in. Its edge keeps it visible in every theme, where the fill alone is
 * nearly the colour of the page, and turns to the accent while [writing].
 */
@Composable
fun Modifier.fieldBox(writing: Boolean, bad: Boolean = false): Modifier {
    val c = EzerTheme.colors
    val motion = EzerMotion.switch<androidx.compose.ui.graphics.Color>(EzerTheme.reduceMotion)
    val fill by animateColorAsState(if (bad) c.badSoft else c.fill, motion, label = "field-fill")
    val edge by animateColorAsState(if (bad) c.bad else if (writing) c.accent else c.edge, motion, label = "field-edge")
    return background(fill, EzerShapes.Button).border(1.dp, edge, EzerShapes.Button)
}

/** The same for a box that stands around the field and watches it by itself. */
@Composable
fun Modifier.fieldBox(): Modifier {
    var writing by remember { mutableStateOf(false) }
    return onFocusChanged { writing = it.hasFocus }.fieldBox(writing)
}
