package com.shlok.ezer.ui.components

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
        CompositionLocalProvider(LocalSkinBackdrop provides backdrop) { content() }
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
    (if (colors.cardShadow.alpha > 0f) {
        shadow(6.dp, shape, clip = false, ambientColor = colors.cardShadow.copy(alpha = 0.45f), spotColor = colors.cardShadow.copy(alpha = 0.16f))
    } else this)
        .background(colors.surface, shape)
        .border(0.5.dp, colors.edge, shape)

fun Modifier.floatShadow(colors: EzerColors, shape: Shape): Modifier =
    shadow(14.dp, shape, clip = false, ambientColor = colors.floatShadow.copy(alpha = 0.3f), spotColor = colors.floatShadow.copy(alpha = 0.35f))

@Composable
fun EzerCard(modifier: Modifier = Modifier, shape: Shape = if (LocalPlainList.current) PlainCardShape else EzerShapes.Card, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().cardSurface(EzerTheme.colors, shape).clip(shape), content = content)
}

@Composable
fun GroupCard(
    modifier: Modifier = Modifier,
    note: String? = null,
    noteColor: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalPlainList.current) {
        EzerCard(modifier.padding(bottom = 8.dp)) {
            content()
            if (!note.isNullOrBlank()) AttachedCardNote(note, noteColor)
        }
        return
    }
    val notes = remember { CardNotes() }
    EzerCard(modifier.padding(bottom = 8.dp)) {
        CompositionLocalProvider(LocalCardNotes provides notes) {
            content()
        }
        ComposedAfterRows {
            val rowNote = notes.footnote()?.takeIf { it.isNotBlank() }
            val cardNote = note?.takeIf { it.isNotBlank() }
            when {
                rowNote != null && cardNote != null && rowNote != cardNote -> {
                    AttachedCardNote(rowNote)
                    AttachedCardNote(cardNote, noteColor)
                }
                cardNote != null -> AttachedCardNote(cardNote, noteColor)
                rowNote != null -> AttachedCardNote(rowNote)
            }
        }
    }
}

@Composable
private fun ComposedAfterRows(content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.layout.SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val p = subcompose(Unit) { Column(Modifier.fillMaxWidth(), content = content) }.single().measure(constraints)
        layout(p.width, p.height) { p.place(0, 0) }
    }
}

@Composable
private fun AttachedCardNote(note: String, color: Color = Color.Unspecified) {
    val c = EzerTheme.colors
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
    Box(
        Modifier.fillMaxWidth()
            .background(c.fill)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(note, style = EzerType.Hint, color = color.takeOrElse { c.ink3 })
    }
}

class CardNotes {
    internal class Note(val title: String, val text: String, val selected: Boolean?)
    internal val items = androidx.compose.runtime.mutableStateMapOf<Any, Note>()
    
    internal val icons = androidx.compose.runtime.mutableStateMapOf<Any, Any?>()

    
    internal val hideIcons: Boolean
        get() {
            val all = icons.values.toList()
            if (all.size < 2) return false
            val shown = all.filterNotNull()
            return shown.isNotEmpty() && (shown.size < all.size || shown.groupingBy { it }.eachCount().values.any { it >= 3 })
        }

    
    internal fun footnote(): String? {
        val all = items.values.toList()
        if (all.isEmpty()) return null
        all.firstOrNull { it.selected == true }?.let { return it.text }
        if (all.any { it.selected != null }) return null
        if (all.size == 1) return all[0].text
        return all.joinToString("\n") { "${it.title}:${it.text}" }
    }
}

val LocalCardNotes = androidx.compose.runtime.staticCompositionLocalOf<CardNotes?> { null }

@Composable
internal fun rememberCardNote(title: String, note: String?, selected: Boolean? = null): Boolean {
    val sink = LocalCardNotes.current ?: return false
    if (note.isNullOrEmpty()) return true
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(sink, key) { onDispose { sink.items.remove(key) } }
    androidx.compose.runtime.SideEffect { sink.items[key] = CardNotes.Note(title, note, selected) }
    return true
}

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
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val (bg, fg) = tone.colors(c)
            if (LocalPlainList.current) {
                val tint = if (tone == TileTone.Neutral || tone == TileTone.Ok) c.ink else fg
                Icon(icon, null, Modifier.size(22.dp), tint = tint)
            } else Box(Modifier.size(36.dp).background(bg, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(20.dp), tint = fg)
            }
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
        modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 12.dp),
        style = EzerType.Caption,
        color = EzerTheme.colors.ink3,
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
    val shape = if (LocalPlainList.current) PlainCardShape else EzerShapes.Card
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

val LocalPlainList = androidx.compose.runtime.staticCompositionLocalOf { false }

val PlainCardShape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)

@Composable
fun PlainListTheme(content: @Composable () -> Unit) {
    val base = EzerTheme.colors
    val colors = androidx.compose.runtime.remember(base) { base.forPlainList() }
    androidx.compose.runtime.CompositionLocalProvider(
        com.shlok.ezer.ui.theme.LocalEzerColors provides colors,
        LocalPlainList provides true,
        content = content,
    )
}

@Composable
internal fun rememberCardIcon(icon: androidx.compose.ui.graphics.vector.ImageVector?): () -> Boolean {
    val sink = LocalCardNotes.current ?: return AlwaysShowIcon
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(sink, key) { onDispose { sink.icons.remove(key) } }
    androidx.compose.runtime.SideEffect { sink.icons[key] = icon }
    return remember(sink) { { !sink.hideIcons } }
}

internal val AlwaysShowIcon: () -> Boolean = { true }
