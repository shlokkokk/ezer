package com.shlok.ezer.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import com.shlok.ezer.ui.theme.LocalFlatGroup
import com.shlok.ezer.ui.theme.LocalRowInset
import com.shlok.ezer.ui.theme.LocalPageMargin
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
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
import com.shlok.ezer.ui.theme.SkinBackdrop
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
    shadow(14.dp, shape, clip = false, ambientColor = colors.floatShadow.copy(alpha = 0.3f), spotColor = colors.floatShadow.copy(alpha = 0.35f))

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
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = EzerType.BodyStrong, color = c.ink)
                if (!subtitle.isNullOrEmpty()) Text(subtitle, style = EzerType.Caption, color = c.ink3)
            }
            trailing()
        }
    }
}

@Composable
fun PageIntro(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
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

val GlassBlurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberGlassBackdrop(): GlassBackdrop? {
    if (!GlassBlurSupported) return null
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

fun Modifier.glassSource(backdrop: GlassBackdrop?): Modifier =
    if (backdrop == null) this
    else onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            drawLayer(backdrop.layer)
        }

/** Draws what is behind a glass surface that starts at [at] in the window. */
fun DrawScope.drawGlassBackdrop(backdrop: GlassBackdrop, at: Offset) {
    val delta = backdrop.origin - at
    translate(delta.x, delta.y) { drawLayer(backdrop.layer) }
}

private val GlassBlur = BlurEffect(30f, 30f, TileMode.Clamp)

@Composable
fun GlassBar(
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop? = null,
    shape: Shape = EzerShapes.Composer,
    content: @Composable RowScope.() -> Unit,
) {
    val c = EzerTheme.colors
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier.floatShadow(c, shape).clip(shape)
            .then(if (backdrop != null) Modifier.onGloballyPositioned { origin = it.positionInRoot() } else Modifier),
    ) {
        if (backdrop != null) {
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer { renderEffect = GlassBlur; clip = true }
                    .drawBehind {
                        val d = backdrop.origin - origin
                        translate(d.x, d.y) { drawLayer(backdrop.layer) }
                    },
            )
        }
        Row(
            Modifier.fillMaxWidth().background(if (backdrop != null) c.glass else c.surface)
                .border(0.5.dp, c.glassEdge, shape)
                .heightIn(min = EzerSize.Composer).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop? = null,
    shape: Shape = EzerShapes.Pill,
    content: @Composable BoxScope.() -> Unit,
) {
    val c = EzerTheme.colors
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier.floatShadow(c, shape).clip(shape)
            .then(if (backdrop != null) Modifier.onGloballyPositioned { origin = it.positionInRoot() } else Modifier),
    ) {
        if (backdrop != null) {
            Box(
                Modifier.matchParentSize().graphicsLayer { renderEffect = GlassBlur; clip = true }
                    .drawBehind {
                        val d = backdrop.origin - origin
                        translate(d.x, d.y) { drawLayer(backdrop.layer) }
                    },
            )
        }
        Box(
            Modifier.background(if (backdrop != null) c.glass else c.surface)
                .border(0.5.dp, c.glassEdge, shape),
            content = content,
        )
    }
}
