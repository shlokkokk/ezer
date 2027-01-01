package com.shlok.ezer.wake

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.shlok.ezer.core.voice.VoiceLesson
import com.shlok.ezer.platform.TouchFeedback.Moment
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voice
import com.shlok.ezer.ui.components.DrawnCheck
import com.shlok.ezer.ui.components.sinksWhenPressed
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.rememberHaptics
import com.shlok.ezer.voice.wake.LessonHint
import com.shlok.ezer.voice.wake.LessonStep
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Teaching and trying in one: a tap starts it, and from then on the user only speaks. The shape in the middle moves with the
 * voice, each of the three arcs around it stands for one time, and they close to a ring when the phrase was heard again.
 * [step] is null while no lesson runs, [known] says that there was one.
 */
@Composable
internal fun WakeStage(phrase: String, known: Boolean, on: Boolean, step: LessonStep?, level: () -> Float, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    val still = EzerTheme.reduceMotion
    val haptics = rememberHaptics()
    val say = step as? LessonStep.Say
    val works = step == LessonStep.Works || step == null && known
    val trouble = step == LessonStep.NoMic || step == LessonStep.Nobody
    val learned = if (works) VoiceLesson.TAKES else say?.learned ?: 0

    val pulse = remember { Animatable(0f) }
    LaunchedEffect(learned, step == LessonStep.Works) {
        if (step == null || step == LessonStep.Starting || learned == 0) return@LaunchedEffect
        haptics.perform(if (step == LessonStep.Works) Moment.Done else Moment.Slot)
        if (!still) { pulse.snapTo(1f); pulse.animateTo(0f, EzerMotion.standard(false)) }
    }
    LaunchedEffect(trouble) { if (trouble) haptics.perform(Moment.Rejected) }

    var time by remember { mutableFloatStateOf(0f) }
    var loud by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(say != null, still) {
        if (say == null) { loud = 0f; return@LaunchedEffect }
        var last = 0L
        while (true) withFrameNanos { at ->
            val dt = if (last == 0L) 0f else ((at - last) / 1e9f).coerceAtMost(0.05f)
            last = at
            val goal = level()
            // Up with the voice at once, down softly.
            loud += (goal - loud) * (1f - kotlin.math.exp(-dt * if (goal > loud) 22f else 7f))
            if (!still) time += dt
        }
    }
    val rest by animateFloatAsState(if (say != null) 0f else 1f, EzerMotion.standard(still), label = "rest")
    val closed by animateFloatAsState(if (works) 1f else 0f, EzerMotion.standard(still), label = "closed")
    val marks = List(VoiceLesson.TAKES) { i -> key(i) { animateFloatAsState(if (i < learned) 1f else 0f, EzerMotion.standard(still), label = "mark") } }
    val core by animateColorAsState(if (trouble) c.greySoft else if (step == LessonStep.Starting) c.accent.copy(alpha = 0.55f) else c.accent, EzerMotion.quick(still), label = "core")

    val touch = remember { MutableInteractionSource() }
    val listens = say != null || step == LessonStep.Starting
    Column(
        modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset).clip(EzerShapes.Card)
            .clickable(touch, indication = null, onClickLabel = if (listens) S.voice.wakeStop else S.voice.wakeTeach, role = Role.Button, onClick = onTap)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.padding(vertical = 12.dp).testTag("wake-stage"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // A third of the page, and never so large on a tablet that it stops looking like something to tap.
        Box(Modifier.widthIn(max = 176.dp).fillMaxWidth(0.5f).aspectRatio(1f).sinksWhenPressed(touch), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val radius = min(size.width, size.height) / 2
                ring(radius - 3.dp.toPx(), closed, marks.map { it.value }, c.greySoft, c.accent)
                val voice = loud * (1f - rest)
                val swell = 1f + 0.10f * pulse.value
                shape(radius * (0.66f + 0.20f * voice) * swell, voice, time, c.accentSoft)
                shape(radius * (0.50f + 0.13f * voice) * swell, voice * 0.8f, time + 2f, core)
            }
            val tint = if (trouble) c.ink2 else c.onAccent
            if (works) DrawnCheck(tint, Modifier.size(44.dp), draws = step == LessonStep.Works)
            else Icon(if (trouble) EzerIcons.MicOff else EzerIcons.Mic, null, Modifier.size(32.dp), tint = tint)
        }
        Text(title(phrase, known, step), Modifier.padding(top = 14.dp), style = EzerType.Title, color = c.ink, textAlign = TextAlign.Center)
        // Room for two lines at any time, so the page below does not jump while the user speaks.
        Text(
            detail(phrase, known, on, step), Modifier.padding(top = 4.dp).widthIn(max = 320.dp), minLines = 2,
            style = EzerType.Caption, color = if (say?.hint != null) c.ink2 else c.ink3, textAlign = TextAlign.Center,
        )
    }
}

private fun title(phrase: String, known: Boolean, step: LessonStep?): String = when (step) {
    null -> if (known) S.voice.wakeKnown else S.voice.wakeTeach
    LessonStep.Starting -> S.voice.wakeStarting
    is LessonStep.Say -> S.voice.wakeSay(phrase = phrase)
    LessonStep.Works -> S.voice.wakeWorks
    LessonStep.NoMic -> S.voice.wakeMicBusy
    LessonStep.Nobody -> S.voice.wakeNobody
}

private fun detail(phrase: String, known: Boolean, on: Boolean, step: LessonStep?): String = when (step) {
    null -> if (known) S.voice.wakeKnownSub else S.voice.wakeTeachSub(phrase = phrase)
    LessonStep.Starting -> ""
    is LessonStep.Say -> when (step.hint) {
        LessonHint.Louder -> S.voice.wakeHintLouder
        LessonHint.Noise -> S.voice.wakeHintNoise
        LessonHint.TooShort -> S.voice.wakeHintShort
        LessonHint.TooLong -> S.voice.wakeHintLong
        LessonHint.Different -> S.voice.wakeHintDifferent
        null -> when (step.learned) {
            0 -> S.voice.wakeSayFirst
            VoiceLesson.TAKES -> S.voice.wakeSayCheck
            else -> S.voice.wakeSayNext(times = step.learned, of = VoiceLesson.TAKES)
        }
    }
    LessonStep.Works -> if (on) S.voice.wakeWorksSub(phrase = phrase) else S.voice.wakeWorksOff
    LessonStep.NoMic -> S.voice.wakeMicBusySub
    LessonStep.Nobody -> S.voice.wakeNobodySub
}

/** Arcs with a gap between them. With [closed] at 1 the gaps are gone. */
private fun DrawScope.ring(radius: Float, closed: Float, marks: List<Float>, empty: Color, full: Color) {
    val stroke = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
    val turn = 360f / marks.size
    val gap = 22f * (1f - closed)
    val at = Offset(center.x - radius, center.y - radius)
    val box = Size(radius * 2, radius * 2)
    marks.forEachIndexed { i, mark ->
        val start = -90f + i * turn + gap / 2
        if (mark < 1f) drawArc(empty, start, turn - gap, false, at, box, style = stroke)
        if (mark > 0f) drawArc(full, start, (turn - gap) * mark, false, at, box, style = stroke)
    }
}

/** A circle whose edge is moved by the voice. Silent it is a plain circle. */
private fun DrawScope.shape(radius: Float, voice: Float, time: Float, color: Color) {
    if (voice < 0.01f) { drawCircle(color, radius); return }
    val path = Path()
    for (i in 0 until POINTS) {
        val a = (2 * PI * i / POINTS).toFloat()
        val wave = 0.5f * sin(2 * a + time * 2.1f) + 0.3f * sin(3 * a - time * 2.9f) + 0.2f * sin(5 * a + time * 4.3f)
        val r = radius * (1f + 0.16f * voice * wave)
        val x = center.x + r * cos(a)
        val y = center.y + r * sin(a)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
}

private const val POINTS = 96
