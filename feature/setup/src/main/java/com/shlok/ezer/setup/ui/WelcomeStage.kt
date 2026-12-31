package com.shlok.ezer.setup.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.setup
import com.shlok.ezer.ui.theme.EzerRadius
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlin.math.abs
import kotlinx.coroutines.delay

private const val PLAY_MS = 12_000
private const val REST_MS = 3_500L
private const val ROUNDS = 2
private const val SCREENS = 3

/** When what happens, as parts of the whole. */
private object Beat {
    val typed = 0f to 0.13f
    val rise = 0.09f to 0.18f
    val work = listOf(0.19f to 0.37f, 0.41f to 0.61f, 0.65f to 0.87f)
    val turn = listOf(0.36f to 0.43f, 0.6f to 0.67f)
    val back = 0.87f to 0.95f
    val done = 0.92f to 1f
}

/**
 * One request that takes three apps, played: it types itself, then three small screens float in space and the view turns from one
 * to the next while the work is done on it. At the end it steps back and all three are done. Without motion only the end is shown.
 */
@Composable
internal fun WelcomeStage(modifier: Modifier = Modifier) {
    val still = EzerTheme.reduceMotion
    val play = remember { Animatable(if (still) 1f else 0f) }
    val veil = remember { Animatable(1f) }
    var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(still, again) {
        if (still) { play.snapTo(1f); veil.snapTo(1f); return@LaunchedEffect }
        repeat(ROUNDS) { round ->
            if (round > 0 || again > 0) veil.animateTo(0f, tween(260))
            play.snapTo(0f)
            veil.snapTo(1f)
            play.animateTo(1f, tween(PLAY_MS, easing = LinearEasing))
            if (round < ROUNDS - 1) delay(REST_MS)
        }
    }
    val request = S.setup.welcomeAsk
    val steps = listOf(S.setup.welcomeDoesCalendar, S.setup.welcomeDoesTable, S.setup.welcomeDoesFriends, S.setup.welcomeDone)
    Column(
        modifier.fillMaxWidth().testTag("welcome-stage").pointerInput(Unit) { detectTapGestures { again++ } }
            .graphicsLayer { alpha = veil.value }
            .clearAndSetSemantics { contentDescription = request + ". " + steps.last() },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Request(request, Modifier.align(Alignment.End).padding(start = 40.dp, end = 24.dp)) { play.value.within(Beat.typed) }
        Deck(Modifier.weight(1f).fillMaxWidth()) { play.value }
        Steps(steps, Modifier.fillMaxWidth().padding(horizontal = 24.dp)) { play.value }
    }
}

@Composable
private fun Request(text: String, modifier: Modifier, typed: () -> Float) {
    val c = EzerTheme.colors
    val shown by remember(text) { derivedStateOf { (text.length * typed()).toInt() } }
    Text(
        // All of it is laid out from the start, so the bubble does not grow while it is typed.
        buildAnnotatedString {
            append(text.substring(0, shown))
            withStyle(SpanStyle(color = Color.Transparent)) { append(text.substring(shown)) }
        },
        modifier.background(c.userBubble, RoundedCornerShape(EzerRadius.Bubble, EzerRadius.Bubble, EzerRadius.BubbleTail, EzerRadius.Bubble))
            .padding(horizontal = 16.dp, vertical = 11.dp),
        style = EzerType.Body, color = c.ink,
    )
}

/** What happens now, in words. */
@Composable
private fun Steps(steps: List<String>, modifier: Modifier, play: () -> Float) {
    val c = EzerTheme.colors
    val now by remember { derivedStateOf { if (play() < Beat.rise.first) -1 else if (play() >= Beat.done.first) SCREENS else Beat.turn.count { play() > it.first + 0.03f } } }
    AnimatedContent(
        now, modifier,
        transitionSpec = { (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 2 }) togetherWith (fadeOut(tween(160)) + slideOutVertically(tween(260)) { -it / 2 }) },
        label = "step",
    ) { step ->
        // The room of the longest one is kept, so that nothing below moves.
        Box(Modifier.fillMaxWidth(), Alignment.Center) {
            steps.forEachIndexed { i, text ->
                Text(
                    text, Modifier.graphicsLayer { alpha = if (i == step) 1f else 0f }, textAlign = TextAlign.Center,
                    style = if (i == SCREENS) EzerType.Label else EzerType.Hint, color = if (i == SCREENS) c.ink else c.ink2,
                )
            }
        }
    }
}

/** Three screens in space. [play] is read only while drawing and placing, so a frame composes nothing. */
@Composable
private fun Deck(modifier: Modifier, play: () -> Float) {
    val c = EzerTheme.colors
    val words = StageWords.now()
    val measurer = rememberTextMeasurer(cacheSize = 96)
    val side = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    BoxWithConstraints(
        modifier.drawBehind {
            // The light the screens stand in.
            val glow = play().within(Beat.rise)
            val reach = size.width * 0.62f
            drawRect(Brush.radialGradient(listOf(c.accent.copy(alpha = (if (c.isDark) 0.3f else 0.17f) * glow), Color.Transparent), center, reach), Offset(0f, -reach), size.copy(height = size.height + 2 * reach))
        },
        Alignment.Center,
    ) {
        val tall = minOf(maxHeight, maxWidth * 0.46f / SCREEN_SHAPE)
        val wide = tall * SCREEN_SHAPE
        repeat(SCREENS) { i ->
            fun away(): Float {
                val p = play()
                val at = Beat.turn.sumOf { p.within(it).toDouble() }.toFloat()
                return i - (at + (1f - at) * p.within(Beat.back))
            }
            Canvas(
                Modifier.size(wide, tall)
                    .layout { screen, limits ->
                        val it = screen.measure(limits)
                        layout(it.width, it.height) { it.place(0, 0, zIndex = -abs(away())) }
                    }
                    .graphicsLayer {
                        val p = play()
                        val away = away()
                        val back = p.within(Beat.back)
                        val far = abs(away).coerceAtMost(2f)
                        val rise = (p.within(Beat.rise.first + i * 0.012f to Beat.rise.second + i * 0.012f))
                        cameraDistance = 9f
                        translationX = side * away * size.width * (0.86f - 0.22f * back)
                        translationY = (1f - rise) * size.height * 0.22f + far * size.height * 0.015f
                        rotationY = -side * away.coerceIn(-1f, 1f) * (34f - 8f * back)
                        rotationX = (1f - rise) * 28f
                        val scale = (1f - (0.15f + 0.04f * back) * far) * (0.86f + 0.14f * rise) * (1f - 0.09f * back)
                        scaleX = scale
                        scaleY = scale
                        alpha = rise * (1f - (far - 1f).coerceIn(0f, 1f))
                    },
            ) {
                val p = play()
                val dim = (abs(away()).coerceAtMost(1f)) * (1f - p.within(Beat.back)) * 0.45f
                stageScreen(StageBrush(this, c, measurer, words, side), i, p.within(Beat.work[i], eased = false), p.within(Beat.done.first + i * 0.018f to Beat.done.second - 0.036f + i * 0.018f), dim)
            }
        }
    }
}

/** How far this moment is between the two ends of [beat]. */
internal fun Float.within(beat: Pair<Float, Float>, eased: Boolean = true): Float {
    val x = ((this - beat.first) / (beat.second - beat.first)).coerceIn(0f, 1f)
    return if (eased) x * x * (3f - 2f * x) else x
}
