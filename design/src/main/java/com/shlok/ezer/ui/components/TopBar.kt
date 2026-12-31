package com.shlok.ezer.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

/** Empty space around the picture in a [BarIconButton]. The bar moves out by it, so the picture sits on the page edge. */
private val IconAir = (EzerSize.Touch - 24.dp) / 2

/**
 * The bar of a page. Its title starts next to the back button, never in the middle: it lines up with everything below.
 * A page with a large title passes [collapse], and the title appears here once the large one has scrolled away.
 */
@Composable
fun TopBar(
    title: String,
    left: ImageVector? = null,
    onLeft: () -> Unit = {},
    leftLabel: String = "",

    leftBadge: Boolean = false,
    right: (@Composable RowScope.() -> Unit)? = null,
    subtitle: String? = null,
    subtitleColor: Color = Color.Unspecified,
    background: Color = EzerTheme.colors.bg,
    titleModifier: Modifier = Modifier,
    collapse: TitleCollapse? = null,
) {
    val c = EzerTheme.colors
    val dims = EzerTheme.dims
    Box(
        Modifier.fillMaxWidth().pageBackground(background)
            .drawBehind {
                val seen = collapse?.shown() ?: 0f
                if (seen > 0f) drawLine(
                    c.hair.copy(alpha = c.hair.alpha * seen), Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx(),
                )
            }
            .windowInsetsPadding(WindowInsets.statusBars),
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(
            Modifier.then(if (collapse != null) Modifier.widthIn(max = dims.contentMax + dims.margin * 2) else Modifier)
                .fillMaxWidth().heightIn(min = EzerSize.TopBar)
                .padding(start = if (left != null) dims.margin - IconAir else dims.margin, end = if (right != null) dims.margin - IconAir else dims.margin),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (left != null) BarIconButton(left, leftLabel, onLeft, badge = leftBadge)
            Column(
                Modifier.weight(1f)
                    .then(if (collapse != null) Modifier.clearAndSetSemantics {} else Modifier.semantics { heading() })
                    .graphicsLayer {
                        val seen = collapse?.shown() ?: 1f
                        alpha = seen
                        translationY = (1f - seen) * 6.dp.toPx()
                    }
                    .then(titleModifier),
                verticalArrangement = Arrangement.Center,
            ) {
                // With large text a page name needs a second line; nothing else on a low window says where the user is.
                val lines = if (subtitle.isNullOrEmpty() && LocalDensity.current.fontScale > 1.3f) 2 else 1
                val spot = remember(title) { PageFlight.Spot() }
                Text(
                    title, if (collapse == null) Modifier.fliesToTitle(title, spot) else Modifier, onTextLayout = { spot.text = it },
                    style = EzerType.Title, color = c.ink, maxLines = lines, overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle, style = EzerType.Hint, fontWeight = FontWeight.Medium,
                        color = if (subtitleColor == Color.Unspecified) c.ink3 else subtitleColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (right != null) Row(verticalAlignment = Alignment.CenterVertically, content = right)
        }
    }
}

/** How much of the large title is gone. Read only while drawing, so scrolling does not rebuild the page. */
@Stable
class TitleCollapse internal constructor(private val scrolled: () -> Int) {
    internal var height by mutableIntStateOf(0)

    /** 0 while the large title can be read, 1 when it is gone. */
    fun shown(): Float = titleShown(scrolled(), height)
}

internal fun titleShown(scrolled: Int, height: Int): Float =
    if (height <= 0) 0f else ((scrolled - height * 0.45f) / (height * 0.35f)).coerceIn(0f, 1f)

/** Null in a low window: the title is in the bar from the start. */
@Composable
internal fun rememberTitleCollapse(scroll: ScrollState): TitleCollapse? {
    val collapse = remember(scroll) { TitleCollapse { scroll.value } }
    return collapse.takeIf { EzerTheme.dims.largeTitle }
}

@Composable
internal fun rememberTitleCollapse(list: LazyListState): TitleCollapse? {
    val collapse = remember(list) { TitleCollapse { if (list.firstVisibleItemIndex > 0) Int.MAX_VALUE else list.firstVisibleItemScrollOffset } }
    return collapse.takeIf { EzerTheme.dims.largeTitle }
}

/** The large title, first in the scrolling content. */
@Composable
internal fun PageTitle(title: String, collapse: TitleCollapse?) {
    if (collapse == null) return
    val dims = EzerTheme.dims
    val spot = remember(title) { PageFlight.Spot() }
    Text(
        title, onTextLayout = { spot.text = it }, modifier =
        Modifier.onSizeChanged { collapse.height = it.height }.padding(top = 4.dp, bottom = 16.dp).fliesToTitle(title, spot).semantics { heading() },
        style = EzerType.LargeTitle.copy(fontSize = dims.pageTitle), color = EzerTheme.colors.ink,
    )
}

/** The scrolling part of a page: as wide as the window up to a readable width, then centred. */
@Composable
internal fun PageColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val dims = EzerTheme.dims
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = dims.contentMax + dims.margin * 2).fillMaxWidth().padding(horizontal = dims.margin), content = content)
    }
}

/** Side padding that keeps list items as wide as a [PageColumn]. */
@Composable
fun pageSides(available: Dp): Dp {
    val dims = EzerTheme.dims
    return maxOf(dims.margin, (available - dims.contentMax) / 2)
}
