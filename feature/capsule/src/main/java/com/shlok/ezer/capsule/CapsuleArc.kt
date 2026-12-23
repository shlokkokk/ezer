package com.shlok.ezer.capsule

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.node.RootForTest
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityManager
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.shlok.ezer.capsule.region.pressOrHold
import com.shlok.ezer.capsule.region.RegionCopy
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shlok.ezer.feature.capsule.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.animationsOff
import kotlin.math.ceil

@Composable
internal fun CapsuleController.ArcOverlay() {
    if (!arcOpen) return
    val frame = arcFrame ?: return
    val view = LocalView.current
    EzerTheme(appearance = com.shlok.ezer.settings.rememberAppearance(), reduceMotion = animationsOff(context)) {
        ArcContent(
            arcItems, frame, closing = arcClosing, onItem = ::onArcItem, onItemLong = ::onArcItemLong,
            onClose = { closeArc() }, onClosed = ::arcClosed, onShown = { focusFirstArcEntry(view) },
        )
    }
}

@Composable
internal fun ArcContent(
    items: List<ArcItem>, frame: ArcFrame, onItem: (ArcItem) -> Unit, onClose: () -> Unit,
    closing: Boolean = false, onClosed: () -> Unit = {}, onShown: () -> Unit = {},
    onItemLong: ((ArcItem) -> Unit)? = null,
) {
    if (items.isEmpty() || items.size != frame.spots.size) return
    val still = EzerTheme.reduceMotion
    val shown = remember { Animatable(if (still) 1f else 0f) }
    val total = ARC_IN_MS + ARC_STAGGER_MS * (items.size - 1).coerceAtLeast(0)
    val pick by rememberUpdatedState(onItem)
    val longPick by rememberUpdatedState(onItemLong)
    val done by rememberUpdatedState(onClosed)
    val shut by rememberUpdatedState(closing)
    val dismiss by rememberUpdatedState(onClose)
    val ready by rememberUpdatedState(onShown)
    LaunchedEffect(closing) {
        if (!closing) {
            runOverlayOpen(still) { shown.animateTo(1f, tween((total * (1f - shown.value)).toInt(), easing = LinearEasing)) }
            shown.snapTo(1f)
            withFrameNanos { }
            ready()
        } else {
            runOverlayClose(still) {
                shown.animateTo(0f, tween((ARC_OUT_MS * shown.value).toInt(), easing = LinearEasing))
                withFrameNanos { }
            }
            shown.snapTo(0f)
            done()
        }
    }
    val tap = { item: ArcItem -> if (!shut) pick(item) }
    val density = LocalDensity.current.density
    val pad = with(LocalDensity.current) { CapsuleShadowRoom.roundToPx() }
    val right = frame.side == DockSide.Right
    val close = CustomAccessibilityAction(CardCopy.COLLAPSE) { dismiss(); true }
    val maxDockWidthDp = with(LocalDensity.current) {
        (frame.reach - pad * 2).coerceAtLeast(180 * density.toInt()).toDp().coerceAtMost(276.dp)
    }
    val minDockWidthDp = minOf(212.dp, maxDockWidthDp)
    val statuses = items.filter { it is ArcItem.Status || it is ArcItem.Result }
    val slots = items.filterIsInstance<ArcItem.Slot>()
    val settingsItem = items.firstOrNull { it is ArcItem.Settings }
    val hideItem = items.firstOrNull { it is ArcItem.Hide }
    var orderCounter = 0

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Layout(
            content = {
                val c = EzerTheme.colors
                Column(
                    modifier = Modifier
                        .widthIn(min = minDockWidthDp, max = maxDockWidthDp)
                        .graphicsLayer {
                            val p = EzerMotion.Decelerate.transform(shown.value.coerceIn(0f, 1f))
                            val slidePx = 10.dp.toPx() * (1f - p)
                            translationX = if (right) slidePx else -slidePx
                            val scale = ARC_FROM_SCALE + (1f - ARC_FROM_SCALE) * p
                            scaleX = scale
                            scaleY = scale
                            alpha = (p * 1.6f).coerceAtMost(1f)
                            transformOrigin = TransformOrigin(if (right) 1f else 0f, 0.5f)
                        }
                        .glass(c, RoundedCornerShape(22.dp), need = false)
                        .pointerInput(Unit) { detectTapGestures { /* absorb taps on dock surface */ } }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        statuses.forEach { item ->
                            val idx = orderCounter++
                            DockStatusRow(
                                item = item,
                                order = idx,
                                close = close,
                                onClick = { tap(item) },
                            )
                        }
                        slots.forEach { item ->
                            val idx = orderCounter++
                            DockSlotRow(
                                item = item,
                                order = idx,
                                close = close,
                                onClick = { tap(item) },
                                onRegion = longPick?.takeIf { item.isAskScreen() }?.let { handler ->
                                    { if (!shut) handler(item) }
                                },
                            )
                        }
                    }
                    if (settingsItem != null || hideItem != null) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 2.dp),
                            color = c.hair,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            settingsItem?.let { item ->
                                val idx = orderCounter++
                                DockFooterButton(
                                    item = item,
                                    order = idx,
                                    close = close,
                                    onClick = { tap(item) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            hideItem?.let { item ->
                                val idx = orderCounter++
                                DockFooterButton(
                                    item = item,
                                    order = idx,
                                    close = close,
                                    onClick = { tap(item) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            },
            modifier = Modifier.testTag("capsule-arc")
                .semantics { isTraversalGroup = true }
                .pointerInput(Unit) { detectTapGestures { dismiss() } },
        ) { measurables, _ ->
            val maxMeasurableW = (frame.reach - pad * 2).coerceAtLeast((180 * density).toInt())
            val dock = measurables.first().measure(Constraints(maxWidth = maxMeasurableW))
            val dockWidth = dock.width
            val dockHeight = dock.height
            val width = maxOf(dockWidth + pad * 2, frame.cover.x)
            val spanTop = minOf(frame.spots.minOf { it.y } - dockHeight / 2, frame.from.y - dockHeight / 2)
            val maxBottom = maxOf(frame.spots.maxOf { it.y } + pad, frame.cover.y, dockHeight + pad * 2)
            val height = maxOf(dockHeight + pad * 2, frame.cover.y, maxBottom)
            val y = (frame.from.y - dockHeight / 2).coerceIn(pad, (height - dockHeight - pad).coerceAtLeast(pad))
            val x = if (right) width - dockWidth - pad else pad
            val _unusedTop = spanTop
            layout(width, height) {
                dock.place(x, y)
            }
        }
    }
}

@Composable
private fun DockStatusRow(
    item: ArcItem,
    order: Int,
    close: CustomAccessibilityAction,
    onClick: () -> Unit,
) {
    val c = EzerTheme.colors
    val text = arcLabel(item)
    val tone = ArcTone.of(item)
    val bg = if (tone == ArcTone.Done) c.okSoft else c.accentSoft
    val fg = if (tone == ArcTone.Done) c.ok else c.accent
    val click = rememberUpdatedState(onClick)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable { click.value() }
            .clearAndSetSemantics {
                contentDescription = text
                role = Role.Button
                onClick { click.value(); true }
                customActions = listOf(close)
                traversalIndex = order.toFloat()
            }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(fg.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(arcIcon(item), null, Modifier.size(17.dp), tint = fg)
        }
        Text(
            text = text,
            style = ArcText,
            color = fg,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DockSlotRow(
    item: ArcItem.Slot,
    order: Int,
    close: CustomAccessibilityAction,
    onClick: () -> Unit,
    onRegion: (() -> Unit)?,
) {
    val c = EzerTheme.colors
    val text = arcLabel(item)
    val primary = item.slot.entry == LaunchEntry.AskScreen
    val iconBg = if (primary) c.accent else c.neutralSoft
    val iconFg = if (primary) c.onAccent else c.ink
    val rowBg = if (primary) c.accentSoft else c.fill
    val click = rememberUpdatedState(onClick)
    val longClick = rememberUpdatedState(onRegion)
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(rowBg)
            .clearAndSetSemantics {
                contentDescription = text
                role = Role.Button
                onClick { click.value(); true }
                if (onRegion != null) onLongClick(label = RegionCopy.action) { longClick.value?.invoke(); true }
                customActions = listOf(close)
                traversalIndex = order.toFloat()
            }
            .then(
                if (onRegion != null) Modifier.pressOrHold(view, onClick = { click.value() }, onLongPress = { longClick.value?.invoke() })
                else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = { click.value() })
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(arcIcon(item), null, Modifier.size(18.dp), tint = iconFg)
        }
        Text(
            text = text,
            style = ArcText,
            color = c.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DockFooterButton(
    item: ArcItem,
    order: Int,
    close: CustomAccessibilityAction,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = EzerTheme.colors
    val text = arcLabel(item)
    val click = rememberUpdatedState(onClick)
    Row(
        modifier = modifier
            .clip(EzerShapes.Pill)
            .background(c.fill)
            .clickable { click.value() }
            .clearAndSetSemantics {
                contentDescription = text
                role = Role.Button
                onClick { click.value(); true }
                customActions = listOf(close)
                traversalIndex = order.toFloat()
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(arcIcon(item), null, Modifier.size(15.dp), tint = c.inkSoft)
        Text(
            text = text,
            style = ArcFooterText,
            color = c.inkSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private enum class ArcTone {
    Primary, Status, Done, Plain, Quiet;

    companion object {
        fun of(item: ArcItem): ArcTone = when (item) {
            is ArcItem.Status -> if (item.kind == CapsuleKind.Done) Done else Status
            is ArcItem.Result -> of(item.status)
            is ArcItem.Slot -> if (item.slot.entry == LaunchEntry.AskScreen) Primary else Plain
            ArcItem.Settings, ArcItem.Hide -> Quiet
        }
    }
}

internal fun arcLabel(item: ArcItem): String = when (item) {
    is ArcItem.Status -> CapsuleLauncher.statusLabel(item)
    is ArcItem.Result -> CapsuleLauncher.statusLabel(item.status)
    is ArcItem.Slot -> item.label
    ArcItem.Settings -> tr(R.string.capsule_arc_settings)
    ArcItem.Hide -> tr(R.string.capsule_arc_hide)
}

private fun arcIcon(item: ArcItem): ImageVector = when (item) {
    is ArcItem.Status -> when (item.kind) {
        CapsuleKind.Done -> EzerIcons.Check
        CapsuleKind.Failed -> EzerIcons.Exclaim
        CapsuleKind.Cancelled -> EzerIcons.Stop
        CapsuleKind.KeptPage -> EzerIcons.Globe
        CapsuleKind.Notice -> EzerIcons.Bell
        else -> EzerIcons.Clock
    }
    is ArcItem.Result -> arcIcon(item.status)
    is ArcItem.Slot -> launchIcon(item.slot.entry)
    ArcItem.Settings -> EzerIcons.Gear
    ArcItem.Hide -> EzerIcons.EyeOff
}

internal fun launchIcon(entry: LaunchEntry): ImageVector = when (entry) {
    LaunchEntry.AskScreen -> EzerIcons.Camera
    LaunchEntry.Talk -> EzerIcons.Mic
    LaunchEntry.Type -> EzerIcons.Keyboard
    LaunchEntry.Favorites -> EzerIcons.Star
    LaunchEntry.NewChat -> EzerIcons.New
    LaunchEntry.VoiceCall -> EzerIcons.Wave
    LaunchEntry.Teach -> EzerIcons.Hand
    LaunchEntry.OpenEzer -> EzerIcons.External
    LaunchEntry.Saved -> EzerIcons.Bookmark
    LaunchEntry.MiniApp -> EzerIcons.Apps
}

private val ArcText = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
private val ArcFooterText = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)

private const val ARC_IN_MS = 220
private const val ARC_OUT_MS = 160
private const val ARC_STAGGER_MS = 18
private const val ARC_FROM_SCALE = 0.86f

internal fun focusFirstArcEntry(view: View): Boolean {
    val a11y = view.context.getSystemService(AccessibilityManager::class.java) ?: return false
    if (!a11y.isEnabled || !a11y.isTouchExplorationEnabled) return false
    val first = firstArcEntry(view) ?: return false
    return view.accessibilityNodeProvider?.performAction(first.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) == true
}

internal fun firstArcEntry(view: View): SemanticsNode? {
    fun find(node: SemanticsNode): SemanticsNode? {
        val c = node.config
        if (c.getOrNull(SemanticsProperties.Role) == Role.Button && c.getOrNull(SemanticsProperties.TraversalIndex) == 0f) return node
        return node.children.firstNotNullOfOrNull(::find)
    }
    return (view as? RootForTest)?.semanticsOwner?.unmergedRootSemanticsNode?.let(::find)
}
