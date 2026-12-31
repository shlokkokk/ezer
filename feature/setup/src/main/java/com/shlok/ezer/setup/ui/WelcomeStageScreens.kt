package com.shlok.ezer.setup.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.setup
import com.shlok.ezer.ui.theme.EzerColors
import java.time.DayOfWeek
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Width to height of a small screen. Everything on it is measured in hundredths of its width, so it looks the same in every size. */
internal const val SCREEN_SHAPE = 0.62f
private const val TALL = 100f / SCREEN_SHAPE

/** The words on the small screens. They belong to a picture: what a screen reader says is on the stage as a whole. */
internal class StageWords(val days: List<String>, val friday: String, val time: String, val table: String, val book: String, val booked: String, val ask: String, val yes: List<String>) {
    companion object {
        @Composable
        fun now(): StageWords {
            val locale = LocalConfiguration.current.locales[0]
            val texts = S.setup
            return remember(locale, texts) {
                StageWords(
                    DayOfWeek.entries.map { it.getDisplayName(java.time.format.TextStyle.NARROW_STANDALONE, locale) },
                    DayOfWeek.FRIDAY.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) },
                    S.setup.welcomeSceneTime, S.setup.welcomeSceneTable, S.setup.welcomeSceneBook, S.setup.welcomeSceneBooked,
                    S.setup.welcomeSceneInvite, listOf(S.setup.welcomeSceneYes, S.setup.welcomeSceneYesToo),
                )
            }
        }
    }
}

/** Draws in hundredths of the width of the screen. */
internal class StageBrush(private val on: DrawScope, val c: EzerColors, private val measurer: TextMeasurer, val words: StageWords, val side: Float) : DrawScope by on {
    val u = on.size.width / 100f
    val glass = if (c.isDark) lerp(c.surface, c.ink, 0.05f) else c.surface
    val raised = if (c.isDark) lerp(c.surface, c.ink, 0.13f) else c.surface
    val well = if (c.isDark) lerp(c.surface, c.ink, 0.1f) else c.fill

    fun inside(shape: Path, draw: () -> Unit) {
        drawContext.canvas.save()
        drawContext.canvas.clipPath(shape)
        draw()
        drawContext.canvas.restore()
    }

    fun grown(by: Float, around: Offset, draw: () -> Unit) {
        drawContext.canvas.save()
        drawContext.transform.scale(by, by, around)
        draw()
        drawContext.canvas.restore()
    }

    fun at(x: Float, y: Float) = Offset(x * u, y * u)

    fun box(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Brush, alpha: Float = 1f) = drawRoundRect(fill, at(x, y), Size(w * u, h * u), CornerRadius(r * u), alpha = alpha.coerceIn(0f, 1f))

    fun box(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Color, alpha: Float = 1f) = drawRoundRect(fill, at(x, y), Size(w * u, h * u), CornerRadius(r * u), alpha = alpha.coerceIn(0f, 1f))

    /** A soft shadow, made of thin layers. */
    fun shade(x: Float, y: Float, w: Float, h: Float, r: Float, alpha: Float = 1f) = repeat(5) { i ->
        val o = i * 1.1f
        box(x - o, y - o + 2f, w + 2 * o, h + 2 * o, r + o, Color.Black, alpha * if (c.isDark) 0.07f else 0.022f)
    }

    /** [x] is the left edge, the middle or the right edge, as [anchor] says from 0 to 1. [y] is the middle of the line. */
    fun write(text: String, x: Float, y: Float, size: Float, color: Color, bold: Boolean = false, anchor: Float = 0f, room: Float = 84f, alpha: Float = 1f) {
        val laid = measurer.measure(
            text, TextStyle(fontSize = (size * u).toSp(), fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal),
            TextOverflow.Ellipsis, softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = (room * u).toInt()),
        )
        drawText(laid, color, Offset(x * u - laid.size.width * anchor, y * u - laid.size.height / 2f), alpha.coerceIn(0f, 1f))
    }

    fun widthOf(text: String, size: Float, room: Float) = measurer.measure(
        text, TextStyle(fontSize = (size * u).toSp()), TextOverflow.Ellipsis, softWrap = false, maxLines = 1, constraints = Constraints(maxWidth = (room * u).toInt()),
    ).size.width / u

    fun tick(x: Float, y: Float, size: Float, color: Color, drawn: Float, width: Float = 0.2f) {
        if (drawn <= 0f) return
        val whole = Path().apply { moveTo((x - size * 0.5f) * u, y * u); lineTo((x - size * 0.12f) * u, (y + size * 0.36f) * u); lineTo((x + size * 0.5f) * u, (y - size * 0.36f) * u) }
        drawPath(whole.first(drawn), color, style = Stroke(size * width * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    fun Path.first(part: Float): Path = Path().also { piece -> PathMeasure().apply { setPath(this@first, false) }.let { it.getSegment(0f, it.length * part, piece, true) } }

    /** Where Ezer touches: a drop of light that comes, presses and goes. */
    fun touch(from: Offset, to: Offset, work: Float, start: Float, press: Float) {
        val come = work.within(start to press)
        val gone = work.within(press + 0.08f to press + 0.18f)
        if (come <= 0f || gone >= 1f) return
        val bend = sin(come * PI.toFloat()) * 9f * u
        val here = from + (to - from) * come + Offset(-bend * side, 0f)
        val ring = work.within(press to press + 0.2f)
        if (ring > 0f && ring < 1f) drawCircle(c.accent.copy(alpha = 0.55f * (1f - ring)), (5f + 16f * ring) * u, to, style = Stroke((1.8f - ring) * u))
        // The tail is where it was a moment ago.
        for (i in 6 downTo 1) {
            val before = work.within(start to press) - i * 0.045f
            if (before > 0f && come < 1f) drawCircle(c.accent.copy(alpha = 0.13f * (7 - i) / 6f), (4.6f - i * 0.45f) * u, from + (to - from) * before + Offset(-sin(before * PI.toFloat()) * 9f * u * side, 0f))
        }
        val a = work.within(start to start + 0.05f) * (1f - gone)
        val pressed = sin(work.within(press - 0.03f to press + 0.08f) * PI.toFloat())
        drawCircle(Brush.radialGradient(listOf(c.accent.copy(alpha = 0.6f * a), Color.Transparent), here, 14f * u), 14f * u, here)
        drawCircle(Brush.radialGradient(listOf(Color.White, lerp(Color.White, c.accent, 0.35f)), here - Offset(1.4f * u, 1.6f * u), 7f * u), (4.8f - 1.3f * pressed) * u, here, alpha = a)
    }
}

/** Comes a little too far and settles. */
private fun settle(x: Float): Float = if (x <= 0f) 0f else if (x >= 1f) 1f else 1f - exp(-6f * x) * kotlin.math.cos(9f * x)

/** The screen [which] at the point [work] of what is done on it; [done] is the seal at the end, [dim] how far it stands in the dark. */
internal fun stageScreen(b: StageBrush, which: Int, work: Float, done: Float, dim: Float) = with(b) {
    shade(1f, 2f, 98f, TALL - 2f, 15f)
    val body = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(15f * u))) }
    drawPath(body, Brush.verticalGradient(listOf(lerp(glass, Color.White, if (c.isDark) 0.05f else 0f), glass)))
    inside(body) {
        when (which) {
            0 -> calendar(work)
            1 -> table(work)
            else -> friends(work)
        }
        if (dim > 0f) drawRect((if (c.isDark) Color.Black else c.bg).copy(alpha = dim))
    }
    // The edge catches the light at two corners, as polished metal does.
    val shine = if (c.isDark) Color.White else c.ink
    drawPath(
        body,
        Brush.linearGradient(
            0f to shine.copy(alpha = if (c.isDark) 0.62f else 0.2f), 0.3f to shine.copy(alpha = 0.1f), 0.65f to shine.copy(alpha = 0.07f), 1f to shine.copy(alpha = if (c.isDark) 0.42f else 0.24f),
            start = Offset.Zero, end = Offset(size.width, size.height),
        ),
        style = Stroke(1.1f * u),
    )
    seal(done)
}

/** The green seal of a finished screen, half on its lower edge. */
private fun StageBrush.seal(done: Float) {
    if (done <= 0f) return
    val at = at(50f, TALL - 4f)
    grown(settle(done), at) {
        drawCircle(Brush.radialGradient(listOf(c.ok.copy(alpha = 0.45f), Color.Transparent), at, 19f * u), 19f * u, at)
        drawCircle(glass, 11.5f * u, at)
        drawCircle(Brush.verticalGradient(listOf(lerp(c.ok, Color.White, 0.2f), c.ok), at.y - 10f * u, at.y + 10f * u), 9.6f * u, at)
    }
    tick(50f, TALL - 4f, 8.4f, if (c.isDark) c.bg else Color.White, done.within(0.4f to 1f))
}

private const val FRIDAY = 4
private const val WEEK = 2

private fun StageBrush.calendar(work: Float) {
    val found = work.within(0.42f to 0.6f)
    write(words.friday, 9f, 18f, 11f, c.ink, bold = true, room = 80f)
    words.days.forEachIndexed { i, day -> write(day, column(i), 34f, 5.6f, if (i == FRIDAY) c.accent else c.ink3, bold = true, anchor = 0.5f) }
    val spot = at(column(FRIDAY), row(WEEK))
    // The column of all Fridays lights up before one of them is taken.
    box(column(FRIDAY) - 6.4f, 39.5f, 12.8f, 63f, 6.4f, c.accent, 0.13f * work.within(0.12f to 0.28f))
    if (found > 0f) grown(settle(found), spot) {
        drawCircle(Brush.radialGradient(listOf(c.accent.copy(alpha = 0.6f), Color.Transparent), spot, 14f * u), 14f * u, spot)
        drawCircle(Brush.verticalGradient(listOf(lerp(c.accent, Color.White, 0.25f), c.accent), spot.y - 7f * u, spot.y + 7f * u), 7f * u, spot)
    }
    repeat(5) { week ->
        repeat(7) { day ->
            val number = week * 7 + day - 1
            if (number in 1..30) {
                val taken = week == WEEK && day == FRIDAY
                write("$number", column(day), row(week), 6f, if (taken) lerp(c.ink, c.onAccent, found) else if (day > FRIDAY) c.ink3 else c.ink, bold = taken, anchor = 0.5f)
                // Days with something in them already.
                if ((number * 7) % 5 == 0 && day != FRIDAY) drawCircle(listOf(c.warnSolid, c.accent, c.ok)[number % 3], 0.9f * u, at(column(day), row(week) + 5f))
            }
        }
    }
    val slot = work.within(0.62f to 0.82f)
    if (slot > 0f) {
        val y = 113f + (1f - settle(slot)) * 26f
        shade(8f, y, 84f, 25f, 8f, slot)
        box(8f, y, 84f, 25f, 8f, raised, slot)
        box(13f, y + 6f, 2.4f, 13f, 1.2f, c.accent, slot)
        write(words.time, 20f, y + 12.5f, 8.4f, c.ink, bold = true, room = 48f, alpha = slot)
        tick(82f, y + 12.5f, 7f, c.ok, work.within(0.76f to 0.9f))
    }
    touch(at(76f, 150f), spot, work, 0.08f, 0.42f)
}

private fun column(day: Int) = 12f + day * 12.7f

private fun row(week: Int) = 45.5f + week * 12.8f

private fun StageBrush.table(work: Float) {
    val land = lerp(glass, c.ok, if (c.isDark) 0.05f else 0.06f)
    val road = if (c.isDark) lerp(glass, c.ink, 0.16f) else Color.White
    drawRect(land)
    // A park, a river and the streets.
    drawPath(Path().apply { moveTo(-4f * u, 58f * u); cubicTo(18f * u, 48f * u, 34f * u, 64f * u, 30f * u, 84f * u); lineTo(-4f * u, 96f * u); close() }, lerp(glass, c.ok, if (c.isDark) 0.24f else 0.22f))
    drawPath(Path().apply { moveTo(70f * u, -4f * u); cubicTo(62f * u, 20f * u, 96f * u, 30f * u, 84f * u, 56f * u); cubicTo(78f * u, 72f * u, 96f * u, 84f * u, 108f * u, 90f * u) }, lerp(glass, c.accent, if (c.isDark) 0.34f else 0.3f), style = Stroke(11f * u, cap = StrokeCap.Round))
    fun street(width: Float, vararg p: Float) = drawPath(Path().apply { moveTo(p[0] * u, p[1] * u); for (i in 2 until p.size step 2) lineTo(p[i] * u, p[i + 1] * u) }, road, style = Stroke(width * u, join = StrokeJoin.Round))
    street(5f, -4f, 44f, 104f, 28f)
    street(5f, 38f, -4f, 61f, 168f)
    street(3f, -4f, 20f, 60f, 10f, 104f, 14f)
    street(3f, 14f, -4f, 28f, 168f)
    street(3f, -4f, 72f, 104f, 56f)
    street(3f, 66f, -4f, 79f, 168f)
    street(5f, -4f, 108f, 104f, 92f)
    street(3f, -4f, 138f, 104f, 122f)
    val route = Path().apply { moveTo(18.5f * u, 88f * u); lineTo(20.5f * u, 68.3f * u); lineTo(47f * u, 64.3f * u); lineTo(43.8f * u, 36.6f * u); lineTo(69f * u, 33.4f * u) }.first(work.within(0.02f to 0.26f))
    drawPath(route, c.accent.copy(alpha = 0.25f), style = Stroke(6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(route, c.accent, style = Stroke(2.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    if (work > 0f) drawCircle(Color.White, 3.6f * u, at(18.5f, 88f)).also { drawCircle(c.accent, 2.3f * u, at(18.5f, 88f)) }
    pin(69f, 33.4f, work.within(0.24f to 0.42f))

    val up = settle(work.within(0.3f to 0.5f))
    val y = 160f - 66f * up
    shade(0f, y, 100f, 80f, 12f)
    box(0f, y, 100f, 90f, 12f, raised)
    write(words.table, 9f, y + 14f, 9.4f, c.ink, bold = true, room = 82f)
    write(words.friday + ", " + words.time, 9f, y + 26.5f, 6.6f, c.ink2, room = 82f)
    val pressed = work.within(0.72f to 0.86f)
    val spot = at(50f, y + 43f)
    grown(1f - 0.06f * sin(work.within(0.68f to 0.8f) * PI.toFloat()), spot) {
        val tone = lerp(c.accent, c.ok, pressed)
        box(9f, y + 35f, 82f, 16f, 8f, Brush.verticalGradient(listOf(lerp(tone, Color.White, 0.18f), tone), (y + 35f) * u, (y + 51f) * u))
        write(words.book, 50f, y + 43f, 7.4f, c.onAccent, bold = true, anchor = 0.5f, room = 70f, alpha = 1f - work.within(0.72f to 0.78f))
        write(words.booked, 50f, y + 43f, 7.4f, if (c.isDark) c.bg else Color.White, bold = true, anchor = 0.5f, room = 70f, alpha = work.within(0.78f to 0.86f))
    }
    touch(at(84f, 60f), spot, work, 0.46f, 0.7f)
}

/** Falls from above, bounces, and throws a small shadow. */
private fun StageBrush.pin(x: Float, y: Float, fall: Float) {
    if (fall <= 0f) return
    val high = (1f - settle(fall)) * 26f
    drawOval(Color.Black.copy(alpha = 0.28f * fall), at(x - 4f, y - 1.4f), Size(8f * u, 2.8f * u))
    val top = y - 13f - high
    val drop = Path().apply {
        moveTo(x * u, (y - high) * u)
        cubicTo((x - 3f) * u, (top + 8f) * u, (x - 8f) * u, (top + 5f) * u, (x - 8f) * u, top * u)
        cubicTo((x - 8f) * u, (top - 10.6f) * u, (x + 8f) * u, (top - 10.6f) * u, (x + 8f) * u, top * u)
        cubicTo((x + 8f) * u, (top + 5f) * u, (x + 3f) * u, (top + 8f) * u, x * u, (y - high) * u)
    }
    drawPath(drop, Brush.verticalGradient(listOf(lerp(c.bad, Color.White, 0.2f), c.bad), (top - 8f) * u, y * u), alpha = fall.within(0f to 0.3f))
    drawCircle(Color.White, 3f * u, at(x, top), alpha = fall.within(0f to 0.3f))
}

private fun StageBrush.friends(work: Float) {
    drawRect(Brush.verticalGradient(listOf(lerp(if (c.isDark) c.bg else glass, c.accent, 0.03f), lerp(if (c.isDark) c.bg else glass, c.accent, if (c.isDark) 0.18f else 0.12f))))
    // Who is in the chat.
    box(0f, 0f, 100f, 34f, 0f, raised.copy(alpha = 0.92f))
    val people = listOf(c.accent, c.warnSolid, c.ok)
    people.forEachIndexed { i, tone -> face(21f + i * 14f, 19f, 9f, tone, raised) }
    drawCircle(c.ink3, 1.3f * u, at(76f, 19f)); drawCircle(c.ink3, 1.3f * u, at(81f, 19f)); drawCircle(c.ink3, 1.3f * u, at(86f, 19f))

    val typed = work.within(0.04f to 0.24f, eased = false)
    val sent = work.within(0.36f to 0.5f)
    val ask = words.ask
    // The field below, until it is sent.
    box(7f, 139f, 86f, 15f, 7.5f, raised)
    if (sent <= 0f) write(ask.take((ask.length * typed).toInt()), 13f, 146.5f, 6.2f, c.ink, room = 60f)
    drawCircle(c.accent, 5.6f * u, at(84.5f, 146.5f))
    drawPath(Path().apply { moveTo(82.6f * u, 146.5f * u); lineTo(84.5f * u, 144.2f * u); lineTo(86.4f * u, 146.5f * u); moveTo(84.5f * u, 144.4f * u); lineTo(84.5f * u, 149.2f * u) }, c.onAccent, style = Stroke(1.2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    if (sent > 0f) {
        val w = widthOf(ask, 6.6f, 66f) + 14f
        val y = 46f + (1f - settle(sent)) * 88f
        box(93f - w, y, w, 26f, 9f, Brush.verticalGradient(listOf(lerp(c.accent, Color.White, 0.16f), c.accent), y * u, (y + 26f) * u), sent)
        write(ask, 100f - w, y + 9.6f, 6.6f, c.onAccent, room = 66f, alpha = sent)
        write(words.time, 100f - w, y + 19f, 5.2f, c.onAccent.copy(alpha = 0.8f), room = 40f, alpha = sent)
        tick(85f, y + 19f, 4.4f, c.onAccent, work.within(0.5f to 0.56f))
        tick(87.6f, y + 19f, 4.4f, c.onAccent, work.within(0.54f to 0.6f))
    }
    words.yes.forEachIndexed { i, answer ->
        val from = 0.56f + i * 0.17f
        val come = work.within(from to from + 0.08f)
        val said = work.within(from + 0.12f to from + 0.2f)
        if (come > 0f) {
            val y = 83f + i * 24f
            face(14f, y + 9f, 6f, people[1 + i], glass, come)
            val w = 20f + (widthOf(answer, 6.6f, 56f) + 13f - 20f) * said
            box(23f, y, w, 18f, 9f, raised, come)
            repeat(3) { drawCircle(c.ink3, 1.4f * u, at(28.5f + it * 4.5f, y + 9f - 1.6f * sin((work * 26f - it * 0.9f)).coerceAtLeast(0f)), alpha = come * (1f - said)) }
            write(answer, 29.5f, y + 9f, 6.6f, c.ink, room = 56f, alpha = said)
        }
    }
    touch(at(60f, 100f), at(84.5f, 146.5f), work, 0.2f, 0.36f)
}

/** A person, without being anybody. */
private fun StageBrush.face(x: Float, y: Float, r: Float, tone: Color, edge: Color, alpha: Float = 1f) {
    val round = Path().apply { addOval(Rect(at(x, y), r * u)) }
    drawCircle(edge, (r + 1.3f) * u, at(x, y), alpha = alpha)
    drawPath(round, Brush.verticalGradient(listOf(lerp(tone, Color.White, 0.35f), tone), (y - r) * u, (y + r) * u), alpha = alpha)
    inside(round) {
        val light = Color.White.copy(alpha = 0.92f).compositeOver(tone)
        drawCircle(light, r * 0.34f * u, at(x, y - r * 0.2f), alpha = alpha)
        drawCircle(light, r * 0.62f * u, at(x, y + r * 0.92f), alpha = alpha)
    }
}
