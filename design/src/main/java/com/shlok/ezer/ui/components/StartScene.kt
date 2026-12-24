package com.shlok.ezer.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.shlok.ezer.design.R
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The size Android gives a splash icon, so the mark stays where it is when this takes over from it. */
private val MarkSize = 288.dp * 0.56f
private val ScreenWidth = 92.dp
private val ScreenHeight = 164.dp
private val Lean = 30.dp
private const val ROWS = 3

/**
 * The start of the app. The first time ever it tells what Ezer does: a second screen comes out from behind the mark,
 * works through its list by itself, and goes back. Every later start only hands the mark over to the page, which takes
 * no longer than the page needs anyway. A tap ends it, and from then on touches reach the page below.
 */
@Composable
fun StartScene(first: Boolean, name: String, tagline: String, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val finished by rememberUpdatedState(onFinished)
    var leaving by remember { mutableStateOf(!first) }
    val screen = remember { Animatable(0f) }
    val done = remember { List(ROWS) { Animatable(0f) } }
    val words = remember { Animatable(0f) }
    val leave = remember { Animatable(0f) }

    LaunchedEffect(leaving) {
        if (leaving) {
            // The page below has been drawn once by now, so there is something to hand over to.
            withFrameNanos { }
            leave.animateTo(1f, tween(if (first) 300 else 220, easing = EzerMotion.Decelerate))
            finished()
            return@LaunchedEffect
        }
        coroutineScope {
            launch { screen.animateTo(1f, EzerMotion.expressive(false)) }
            launch { delay(180); words.animateTo(1f, EzerMotion.standard(false)) }
            done.forEachIndexed { i, row -> launch { delay(420L + 190L * i); row.animateTo(1f, EzerMotion.expressive(false)) } }
        }
        delay(160)
        screen.animateTo(0f, tween(200, easing = EzerMotion.Decelerate))
        leaving = true
    }

    Box(
        modifier.fillMaxSize().testTag("splash").clearAndSetSemantics { }
            .graphicsLayer { alpha = 1f - leave.value }
            .background(c.bg)
            .then(if (leaving) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { leaving = true } }),
        contentAlignment = Alignment.Center,
    ) {
        if (first) HiddenScreen({ screen.value }, { done[it].value })
        Image(
            painterResource(R.drawable.ezer_launcher_foreground), contentDescription = null,
            Modifier.size(MarkSize).graphicsLayer {
                // It makes room for the screen, so that both together stay in the middle.
                translationX = -Lean.toPx() * screen.value
                // It comes towards the eye while it fades, as if the app opened through it.
                val grow = 1f + 0.18f * leave.value
                scaleX = grow
                scaleY = grow
            },
        )
        if (first) Column(
            Modifier.offset(y = ScreenHeight / 2 + 44.dp).padding(horizontal = 32.dp)
                .graphicsLayer { alpha = words.value; translationY = (1f - words.value) * 12.dp.toPx() },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(name, style = EzerType.Title, color = c.ink)
            Text(tagline, Modifier.padding(top = 4.dp), style = EzerType.Body, color = c.ink3)
        }
    }
}

/** The screen the user does not see: it leans out from behind the mark and its rows get done one after the other. */
@Composable
private fun HiddenScreen(out: () -> Float, done: (Int) -> Float) {
    val c = EzerTheme.colors
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.size(ScreenWidth, ScreenHeight)
            .graphicsLayer {
                val p = out()
                alpha = (p * 2f).coerceIn(0f, 1f)
                translationX = (78.dp - Lean).toPx() * p
                rotationZ = 9f * p
                scaleX = 0.72f + 0.28f * p
                scaleY = 0.72f + 0.28f * p
            }
            .background(c.surface, shape).border(1.dp, c.edge, shape)
            .padding(start = 34.dp, end = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        repeat(ROWS) { i ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(9.dp).background(c.neutralSoft, CircleShape)) {
                    Box(
                        Modifier.fillMaxSize().graphicsLayer { scaleX = done(i); scaleY = done(i) }
                            .background(c.accent, CircleShape),
                    )
                }
                Box(Modifier.weight(1f).height(5.dp).background(c.neutralSoft, CircleShape)) {
                    Box(
                        Modifier.fillMaxWidth().height(5.dp).graphicsLayer {
                            scaleX = done(i).coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }.background(c.ink3, CircleShape),
                    )
                }
            }
        }
    }
}
