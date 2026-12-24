package com.shlok.ezer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import com.shlok.ezer.ui.theme.EzerRadius
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

/** Subtle tactile press scale for interactive controls, automatically disabled when reduceMotion is active. */
fun Modifier.pressScale(
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    targetScale: Float = 0.97f,
): Modifier = composed {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduce = EzerTheme.reduceMotion
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduce) targetScale else 1f,
        animationSpec = EzerMotion.quick(reduce),
        label = "press-scale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

enum class PillTone { Ok, Warn, Neutral, Accent }

@Composable
fun StatusPill(text: String, tone: PillTone = PillTone.Neutral, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    if (LocalPlainList.current) {
        Text(text, modifier, style = EzerType.Value, color = if (tone == PillTone.Warn) c.warn else c.ink3, maxLines = 1)
        return
    }
    val (bg, fg) = when (tone) {
        PillTone.Ok -> c.okSoft to c.ok
        PillTone.Warn -> c.warnSoft to c.warn
        PillTone.Accent -> c.accentSoft to c.accent
        PillTone.Neutral -> c.greySoft to c.ink2
    }
    Text(
        text, modifier.background(bg, EzerShapes.Pill).padding(horizontal = 9.dp, vertical = 3.dp),
        style = PillText, color = fg, maxLines = 1,
    )
}

private val PillText = EzerType.Hint.copy(fontWeight = FontWeight.SemiBold)

enum class ButtonKind { Primary, Secondary, Tonal, Text }

enum class ButtonSize(val height: Dp, val shape: RoundedCornerShape, val text: TextStyle, val padding: Dp) {
    Large(EzerSize.Button, EzerShapes.Button, EzerType.BodyStrong, 20.dp),
    Medium(42.dp, EzerShapes.Chip, EzerType.Body.copy(fontWeight = FontWeight.SemiBold), 14.dp),
    Small(32.dp, EzerShapes.Card, EzerType.Caption.copy(fontWeight = FontWeight.SemiBold), 14.dp),
}

@Composable
fun EzerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Primary,
    size: ButtonSize = ButtonSize.Large,
    enabled: Boolean = true,
    maxLines: Int = 1,
) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val shape = size.shape
    val interactionSource = remember { MutableInteractionSource() }
    val (targetBg, targetFg) = when (kind) {
        ButtonKind.Primary -> c.ink to c.surface
        ButtonKind.Secondary -> c.surface to c.ink
        ButtonKind.Tonal -> c.fill to c.ink
        ButtonKind.Text -> Color.Transparent to c.ink
    }
    val bg by animateColorAsState(targetBg, EzerMotion.switch(reduce), label = "btn-bg")
    val fg by animateColorAsState(targetFg, EzerMotion.switch(reduce), label = "btn-fg")
    Box(
        modifier
            .pressScale(enabled = enabled, interactionSource = interactionSource)
            .then(if (kind == ButtonKind.Secondary) Modifier.cardSurface(c, shape) else Modifier.background(bg, shape))
            .clip(shape)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .then(
                if (maxLines == 1) Modifier.height(size.height).padding(horizontal = size.padding)
                else Modifier.heightIn(min = size.height).padding(horizontal = size.padding, vertical = 4.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = size.text, color = fg, textAlign = TextAlign.Center, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SegmentedControl(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    tags: List<String>? = null,
) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    Row(modifier.fillMaxWidth().background(c.fill, SegmentOuter).padding(2.dp)) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            val interactionSource = remember { MutableInteractionSource() }
            val pillBg by animateColorAsState(if (on) c.surface else Color.Transparent, EzerMotion.switch(reduce), label = "seg-bg")
            val labelColor by animateColorAsState(if (on) c.ink else c.ink2, EzerMotion.switch(reduce), label = "seg-fg")
            Box(
                Modifier.weight(1f).height(32.dp)
                    .pressScale(interactionSource = interactionSource, targetScale = 0.98f)
                    .then(
                        if (on) Modifier.shadow(1.dp, SegmentInner, clip = false, ambientColor = c.cardShadow, spotColor = c.cardShadow)
                        else Modifier,
                    )
                    .background(pillBg, SegmentInner)
                    .clip(SegmentInner)
                    .selectable(on, interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Tab) { onSelect(i) }
                    .padding(horizontal = 4.dp)
                    .then(if (tags != null) Modifier.testTag(tags[i]) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = SegmentText, color = labelColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private val SegmentOuter = EzerShapes.Tile
private val SegmentInner = EzerShapes.Tile
private val SegmentText = EzerType.Caption.copy(fontWeight = FontWeight.Medium)

/** Mirrors horizontal navigation symbols in RTL while leaving non-directional artwork unchanged. */
@Composable
fun DirectionalIcon(icon: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, tint: Color) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val mirror = rtl && (icon == EzerIcons.Back || icon == EzerIcons.Forward || icon == EzerIcons.Chevron)
    Icon(icon, contentDescription, modifier.graphicsLayer { if (mirror) scaleX = -1f }, tint = tint)
}

@Composable
fun BarIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    glass: Boolean = false,
    enabled: Boolean = true,
    badge: Boolean = false,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    iconSize: Dp = EzerSize.Icon,
) {
    val c = EzerTheme.colors
    Box(
        modifier.size(EzerSize.IconButton)
            .then(if (glass) Modifier.floatShadow(c, CircleShape).background(c.surface, CircleShape) else Modifier)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        DirectionalIcon(icon, label, Modifier.size(iconSize).alpha(if (enabled) 1f else 0.35f), tint = tint.takeOrElse { c.ink })
        if (badge) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 7.dp).size(8.dp)
                    .background(c.bg, CircleShape).padding(1.dp).background(c.accent, CircleShape),
            )
        }
    }
}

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
) {
    val c = EzerTheme.colors
    Box(Modifier.fillMaxWidth().pageBackground(background).windowInsetsPadding(WindowInsets.statusBars)) {
        Row(
            Modifier.fillMaxWidth().height(EzerSize.TopBar).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (left != null) BarIconButton(left, leftLabel, onLeft, badge = leftBadge) else Spacer(Modifier.size(EzerSize.IconButton))
            Column(Modifier.weight(1f).padding(horizontal = 4.dp).then(titleModifier), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                Text(title, style = EzerType.Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle, style = EzerType.Hint, fontWeight = FontWeight.Medium,
                        color = if (subtitleColor == Color.Unspecified) c.ink3 else subtitleColor, maxLines = 1,
                    )
                }
            }
            if (right != null) Row(verticalAlignment = Alignment.CenterVertically, content = right)
            else Spacer(Modifier.size(EzerSize.IconButton))
        }
    }
}

@Composable
fun SelectChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    small: Boolean = false,
    enabled: Boolean = true,
) {
    val c = EzerTheme.colors
    val reduce = EzerTheme.reduceMotion
    val shape = if (small) SmallChipShape else EzerShapes.Pill
    val interactionSource = remember { MutableInteractionSource() }
    val targetBg = when {
        selected && !enabled -> c.ink.copy(alpha = 0.38f)
        selected -> c.ink
        small -> c.fill
        else -> c.surface
    }
    val targetFg = when {
        selected -> c.bg
        !enabled -> c.ink.copy(alpha = 0.38f)
        else -> c.ink
    }
    val bg by animateColorAsState(targetBg, EzerMotion.switch(reduce), label = "chip-bg")
    val fg by animateColorAsState(targetFg, EzerMotion.switch(reduce), label = "chip-fg")
    Box(
        modifier
            .pressScale(enabled = enabled, interactionSource = interactionSource)
            .then(
                when {
                    selected && !enabled -> Modifier.background(bg, shape)
                    selected -> Modifier.background(bg, shape)
                    small -> Modifier.background(bg, shape)
                    else -> Modifier.cardSurface(c, shape)
                },
            )
            .clip(shape)
            .selectable(selected, interactionSource = interactionSource, indication = LocalIndication.current, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .height(if (small) 28.dp else 34.dp)
            .padding(horizontal = if (small) 10.dp else 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = if (small) SmallChipText else ChipText, maxLines = 1, softWrap = false,
            color = fg,
        )
    }
}

private val SmallChipShape = EzerShapes.Tile
private val ChipText = EzerType.Body.copy(fontWeight = FontWeight.Medium)
private val SmallChipText = EzerType.Hint.copy(fontWeight = FontWeight.Medium)

enum class TagTone { Neutral, Accent }

@Composable
fun CapabilityTag(text: String, tone: TagTone = TagTone.Neutral) {
    val c = EzerTheme.colors
    val (bg, fg) = if (tone == TagTone.Accent) c.accentSoft to c.accent else c.greySoft to c.ink2
    Text(text, Modifier.background(bg, TagShape).padding(horizontal = 7.dp, vertical = 2.dp), style = TagText, color = fg, maxLines = 1)
}

private val TagShape = EzerShapes.Tile
private val TagText = EzerType.Micro.copy(fontWeight = FontWeight.SemiBold)

@Composable
fun ProgressDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        repeat(count) { i ->
            Box(Modifier.size(if (i == current) 18.dp else 6.dp, 6.dp).background(if (i == current) c.accent else c.hair, CircleShape))
        }
    }
}
