package com.shlok.ezer.wake

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.voice
import com.shlok.ezer.ui.components.LocalOwnerCheck
import com.shlok.ezer.ui.components.Question
import com.shlok.ezer.ui.components.RadioRow
import com.shlok.ezer.ui.components.rememberAsk
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.LocalReduceMotion
import com.shlok.ezer.ui.theme.EzerMotion
import kotlin.math.PI
import kotlin.math.sin

/** What the phrase does on the locked phone, each step more than the one before. */
internal enum class WhileLocked { Rest, Wait, Unlock }

/** Whether Ezer could unlock: [NoLock] needs none, [NotReady] has no screen lock saved to do it with. */
internal enum class CanUnlock { Yes, NoLock, NotReady }

/** One choice of three, so nobody can allow unlocking without listening. The picture above plays what the choice does. */
@Composable
internal fun WakeLocked(now: WhileLocked, can: CanUnlock, onPick: (WhileLocked) -> Unit) {
    val ask = rememberAsk()
    val owner = LocalOwnerCheck.current
    Text(
        S.voice.wakeLockedTitle, Modifier.padding(horizontal = EzerTheme.rowInset).padding(top = 20.dp).semantics { heading() },
        style = EzerType.Label, color = EzerTheme.colors.ink2,
    )
    LockScene(now, Modifier.fillMaxWidth().height(148.dp).padding(vertical = 14.dp))
    RadioRow(S.voice.wakeLockedRest, now == WhileLocked.Rest, { onPick(WhileLocked.Rest) }, first = true, modifier = Modifier.testTag("wake-locked-rest"))
    RadioRow(
        S.voice.wakeLockedWait, now == WhileLocked.Wait, { onPick(WhileLocked.Wait) }, modifier = Modifier.testTag("wake-locked-wait"),
        subtitle = if (can == CanUnlock.NoLock) S.voice.wakeLockedNoLock else S.voice.wakeLockedWaitSub,
    )
    if (can != CanUnlock.NoLock) RadioRow(
        S.voice.wakeUnlock, now == WhileLocked.Unlock,
        {
            if (now != WhileLocked.Unlock) ask(Question(S.voice.wakeUnlockQuestion, S.voice.wakeUnlockBody, S.voice.wakeUnlockYes, tag = "wake-unlock-yes")) {
                owner.ask(S.voice.wakeUnlockQuestion, always = true) { onPick(WhileLocked.Unlock) }
            }
        },
        subtitle = if (can == CanUnlock.NotReady) S.voice.wakeUnlockMissing else S.voice.wakeUnlockSub,
        enabled = can == CanUnlock.Yes, modifier = Modifier.testTag("wake-locked-unlock"),
    )
}

/** A locked phone between two sound waves. The waves wake up, the words arrive and wait, and at last the lock opens. */
@Composable
private fun LockScene(now: WhileLocked, modifier: Modifier) {
    val c = EzerTheme.colors
    val still = LocalReduceMotion.current
    val hears by animateFloatAsState(if (now == WhileLocked.Rest) 0f else 1f, EzerMotion.expressive(still), label = "hears")
    val open by animateFloatAsState(if (now == WhileLocked.Unlock) 1f else 0f, EzerMotion.expressive(still), label = "open")
    val lock by animateColorAsState(if (now == WhileLocked.Rest) c.ink3 else c.accent, EzerMotion.standard(still), label = "lock")
    val wave = remember { Animatable(0f) }
    LaunchedEffect(now, still) {
        wave.snapTo(0f)
        if (!still && now != WhileLocked.Rest) wave.animateTo(1f, tween(WAVE_MS, easing = LinearEasing))
    }
    Canvas(modifier) {
        val phone = Size(74.dp.toPx(), size.height)
        val left = (size.width - phone.width) / 2
        val round = CornerRadius(16.dp.toPx())
        drawRoundRect(c.fill, Offset(left, 0f), phone, round)
        drawRoundRect(lerp(c.edge, c.accent, hears * 0.6f), Offset(left, 0f), phone, round, style = Stroke(1.5.dp.toPx()))
        waves(left - 14.dp.toPx(), -1, hears, wave.value, lerp(c.ink3, c.accent, hears))
        waves(left + phone.width + 14.dp.toPx(), 1, hears, wave.value, lerp(c.ink3, c.accent, hears))
        padlock(Offset(size.width / 2, size.height * 0.40f), open, lock, c.surface)
        words(Offset(size.width / 2, size.height * 0.76f), hears, open, c.accentSoft, c.accent, c.onAccent)
    }
}

/** Bars that get lower away from the phone. [turn] runs a wave through them once. */
private fun DrawScope.waves(start: Float, side: Int, hears: Float, turn: Float, color: Color) {
    val step = 9.dp.toPx()
    for (i in 0 until BARS) {
        val far = 1f - i / (BARS + 1f)
        // Swells and settles, so what stays is an even wave.
        val swing = 1f + 0.45f * sin(PI * turn).toFloat() * sin(2 * PI * (turn * 3 - i / 4f)).toFloat()
        val half = 2.dp.toPx() + 17.dp.toPx() * far * hears * swing
        val x = start + side * i * step
        drawLine(color.copy(alpha = color.alpha * (0.35f + 0.65f * far)), Offset(x, center.y - half), Offset(x, center.y + half), 3.dp.toPx(), StrokeCap.Round)
    }
}

private fun DrawScope.padlock(at: Offset, open: Float, color: Color, hole: Color) {
    val body = Size(30.dp.toPx(), 23.dp.toPx())
    val top = at.y - 2.dp.toPx()
    val r = 8.dp.toPx()
    val leg = 6.dp.toPx()
    // The shackle turns on its left leg, like a real one.
    rotate(-32f * open, Offset(at.x - r, top)) {
        val lift = 3.dp.toPx() * open
        drawPath(Path().apply {
            moveTo(at.x - r, top + 2.dp.toPx())
            lineTo(at.x - r, top - leg - lift)
            arcTo(androidx.compose.ui.geometry.Rect(at.x - r, top - leg - lift - r, at.x + r, top - leg - lift + r), 180f, 180f, false)
            lineTo(at.x + r, top - lift)
        }, color, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round))
    }
    drawRoundRect(color, Offset(at.x - body.width / 2, top), body, CornerRadius(6.dp.toPx()))
    drawCircle(hole, 3.dp.toPx(), Offset(at.x, top + body.height / 2))
}

/** The words as a bubble: outlined while they wait, filled when they are on their way. */
private fun DrawScope.words(at: Offset, here: Float, sent: Float, soft: Color, full: Color, onFull: Color) {
    if (here == 0f) return
    val box = Size(46.dp.toPx() * here, 20.dp.toPx())
    val fill = lerp(soft, full, sent)
    drawRoundRect(fill, Offset(at.x - box.width / 2, at.y - box.height / 2), box, CornerRadius(box.height / 2), alpha = here)
    val dots = lerp(full, onFull, sent)
    for (i in -1..1) drawCircle(dots, 2.2.dp.toPx(), Offset(at.x + i * 9.dp.toPx() * here, at.y), alpha = here)
}

private const val BARS = 6
private const val WAVE_MS = 1_800
