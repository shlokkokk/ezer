package com.shlok.ezer.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import com.shlok.ezer.ui.theme.LocalFlatGroup
import com.shlok.ezer.ui.theme.LocalRowInset
import com.shlok.ezer.ui.theme.LocalPageMargin
import android.os.Build
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerColors
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.LocalSkinBackdrop
import com.shlok.ezer.ui.theme.rememberSkinBackdrop
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy

@Composable
fun PageBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val backdrop = rememberSkinBackdrop()
    Box(
        modifier.fillMaxSize().background(EzerTheme.colors.bg).then(
            if (backdrop == null) Modifier else Modifier
                .onGloballyPositioned { backdrop.pageOrigin = it.positionInRoot(); backdrop.pageSize = it.size }
                .drawBehind { backdrop.draw(this, backdrop.pageOrigin) },
        ),
    ) {
        val margin = EzerTheme.dims.margin
        CompositionLocalProvider(
            LocalSkinBackdrop provides backdrop,
            // Over a picture, rows stay on a card, or they could not be read.
            LocalPageMargin provides margin.takeIf { backdrop == null },
            LocalRowInset provides margin,
        ) { content() }
    }
}

fun Modifier.pageBackground(color: Color, fade: Brush? = null): Modifier = composed {
    val backdrop = LocalSkinBackdrop.current
    if (backdrop == null || color != EzerTheme.colors.bg) return@composed if (fade != null) background(fade) else background(color)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val placed = onGloballyPositioned { origin = it.positionInRoot() }
    if (fade == null) {
        placed.drawBehind { backdrop.draw(this, origin) }
    } else {
        placed.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBehind {
                backdrop.draw(this, origin)
                drawRect(fade, blendMode = BlendMode.DstIn)
            }
    }
}

fun Modifier.cardSurface(colors: EzerColors, shape: Shape = EzerShapes.Card): Modifier =
    background(colors.surface, shape).border(1.dp, colors.edge, shape)

fun Modifier.floatShadow(colors: EzerColors, shape: Shape): Modifier =
    shadow(6.dp, shape, clip = false, ambientColor = colors.floatShadow.copy(alpha = 0.3f), spotColor = colors.floatShadow.copy(alpha = 0.35f))

/** One separate thing on the page, with a thin outline. A list of settings is a [GroupCard]. */
@Composable
fun EzerCard(modifier: Modifier = Modifier, shape: Shape = EzerShapes.Card, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().cardSurface(EzerTheme.colors, shape).clip(shape)) { Contained { content() } }
}

/** Content that has its own edges: rows inside use the small inset and stay inside. */
@Composable
internal fun Contained(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalPageMargin provides null, LocalRowInset provides 16.dp, LocalFlatGroup provides false, content = content)

/**
 * Rows that belong together. On a page they have no box: the text starts at the page margin and a tap colours the
 * row up to the screen edge. In a sheet or card, or over a picture, they get an outline.
 */
@Composable
fun GroupCard(
    modifier: Modifier = Modifier,
    note: String? = null,
    noteColor: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) {
    val margin = LocalPageMargin.current
    val icons = remember { CardIcons() }
    val body: @Composable ColumnScope.() -> Unit = {
        CompositionLocalProvider(LocalCardIcons provides icons) { content() }
        if (!note.isNullOrBlank()) Text(
            note, Modifier.padding(start = EzerTheme.rowInset, end = EzerTheme.rowInset, top = 4.dp, bottom = 12.dp),
            style = EzerType.Caption, color = noteColor.takeOrElse { EzerTheme.colors.ink3 },
        )
    }
    if (margin == null) return EzerCard(modifier.padding(bottom = 8.dp), content = body)
    Column(modifier.fillMaxWidth().bleed(margin).padding(bottom = EzerTheme.dims.sectionGap / 2)) {
        CompositionLocalProvider(LocalPageMargin provides null, LocalRowInset provides margin, LocalFlatGroup provides true) { body() }
    }
}

/** Wider than its place by [by] on both sides. */
internal fun Modifier.bleed(by: Dp): Modifier = layout { measurable, constraints ->
    val extra = by.roundToPx()
    val p = measurable.measure(constraints.offset(horizontal = extra * 2))
    layout((p.width - extra * 2).coerceAtLeast(0), p.height) { p.place(-extra, 0) }
}

/** Decides for a whole group whether its icons help. Only some rows with one, or the same one again and again, do not. */
internal class CardIcons {
    val items = mutableStateMapOf<Any, Any?>()

    val hide: Boolean
        get() {
            val all = items.values.toList()
            if (all.size < 2) return false
            val shown = all.filterNotNull()
            return shown.isNotEmpty() && (shown.size < all.size || shown.groupingBy { it }.eachCount().values.any { it >= 3 })
        }
}

internal val LocalCardIcons = staticCompositionLocalOf<CardIcons?> { null }

@Composable
internal fun rememberCardIcon(icon: ImageVector?): () -> Boolean {
    val sink = LocalCardIcons.current ?: return AlwaysShowIcon
    val key = remember { Any() }
    DisposableEffect(sink, key) { onDispose { sink.items.remove(key) } }
    SideEffect { sink.items[key] = icon }
    return remember(sink) { { !sink.hide } }
}

internal val AlwaysShowIcon: () -> Boolean = { true }

@Composable
fun StateCard(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tone: TileTone = TileTone.Neutral,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = EzerTheme.colors
    EzerCard(modifier.padding(bottom = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = EzerTheme.rowInset, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val fg = tone.colors(c).second
            Icon(icon, null, Modifier.size(24.dp), tint = if (tone == TileTone.Neutral || tone == TileTone.Ok) c.ink2 else fg)
            TextWithAction(
                Modifier.weight(1f),
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(title, style = EzerType.BodyStrong, color = c.ink)
                        if (!subtitle.isNullOrEmpty()) Text(subtitle, style = EzerType.Caption, color = c.ink3)
                    }
                },
                action = { Row(verticalAlignment = Alignment.CenterVertically, content = trailing) },
            )
        }
    }
}

/** The action sits beside the text, or below it when large text would leave the words less than half of the width. */
@Composable
private fun TextWithAction(modifier: Modifier, text: @Composable () -> Unit, action: @Composable () -> Unit) {
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    Layout(listOf(text, action), modifier) { (texts, actions), limits ->
        val loose = limits.copy(minWidth = 0, minHeight = 0)
        val button = actions.first().measure(loose)
        val gap = if (button.width > 0) 12.dp.roundToPx() else 0
        val beside = limits.maxWidth - button.width - gap
        val below = large && button.width > 0 && beside < limits.maxWidth / 2
        val words = texts.first().measure(loose.copy(maxWidth = if (below) limits.maxWidth else beside.coerceAtLeast(0)))
        val height = if (below) words.height + gap + button.height else maxOf(words.height, button.height)
        layout(limits.maxWidth, height) {
            if (below) {
                words.placeRelative(0, 0)
                button.placeRelative(0, words.height + gap)
            } else {
                words.placeRelative(0, (height - words.height) / 2)
                button.placeRelative(limits.maxWidth - button.width, (height - button.height) / 2)
            }
        }
    }
}

@Composable
fun PageIntro(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        tapPaths(text),
        modifier.fillMaxWidth().padding(bottom = 16.dp),
        style = EzerType.Body,
        color = EzerTheme.colors.ink2,
    )
}

@Composable
fun NoticeBanner(
    text: String,
    modifier: Modifier = Modifier,
    tone: TileTone = TileTone.Bad,
    icon: ImageVector = if (tone == TileTone.Ok) EzerIcons.Check else EzerIcons.Exclaim,
) {
    val (bg, fg) = tone.colors(EzerTheme.colors)
    val shape = EzerShapes.Card
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.padding(top = 1.dp).size(16.dp), tint = fg)
        Text(text, Modifier.weight(1f), style = EzerType.Caption, color = fg)
    }
}

/** Blurring what lies behind needs Android 12. Only the message menu does it, to bring one message to the front. */
private val GlassBlurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** Whether to blur when [open] turns true. Blur is costly to draw, so the battery saver does without it and gets a darker page instead. */
@Composable
fun rememberGlassBlur(open: Boolean): Boolean {
    val context = LocalContext.current
    return remember(open) {
        GlassBlurSupported && context.getSystemService(PowerManager::class.java)?.isPowerSaveMode != true
    }
}

/** The outlined box around a text field with buttons, such as the message box. It never lets the text behind it through. */
@Composable
fun FieldBar(modifier: Modifier = Modifier, shape: Shape = EzerShapes.Composer, content: @Composable RowScope.() -> Unit) {
    val c = EzerTheme.colors
    Row(
        modifier.clip(shape).background(c.surface).border(1.dp, c.edge, shape).heightIn(min = EzerSize.Composer).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

/** Something small that lies over the content. The light shadow is what tells it apart, so nothing on the page has one. */
@Composable
fun FloatingSurface(modifier: Modifier = Modifier, shape: Shape = EzerShapes.Pill, content: @Composable BoxScope.() -> Unit) {
    val c = EzerTheme.colors
    Box(modifier.floatShadow(c, shape).clip(shape).background(c.surface).border(1.dp, c.edge, shape), content = content)
}
