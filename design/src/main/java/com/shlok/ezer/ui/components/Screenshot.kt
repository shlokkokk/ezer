package com.shlok.ezer.ui.components

import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerMotion
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A saved picture of a screen on a page. It is shown whole and never higher than [maxShare] of the window, so the page does
 * not have to be scrolled to see it. A tap lets it grow from its place until it fills the screen.
 */
@Composable
fun Screenshot(image: ImageBitmap, description: String, modifier: Modifier = Modifier, maxShare: Float = 0.5f) {
    var open by remember { mutableStateOf(false) }
    var covered by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val highest = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * maxShare).toDp() }
    val ratio = (image.width.toFloat() / image.height).coerceAtLeast(ScreenshotFrame.LONG)
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(
            image, description,
            Modifier.heightIn(max = highest).aspectRatio(ratio, matchHeightConstraintsFirst = true)
                .onPlaced { place = it }
                // The large one starts right here. Only once it is drawn does this one go, or the place would be empty for a moment.
                .graphicsLayer { alpha = if (covered) 0f else 1f }
                .clip(EzerShapes.Tile).border(1.dp, EzerTheme.colors.hair, EzerShapes.Tile)
                .clickable(onClickLabel = S.design.shotOpen, role = Role.Button) { open = true }
                .testTag("screenshot"),
            alignment = Alignment.TopCenter, contentScale = ContentScale.FillWidth,
        )
    }
    if (open) WholeScreen(image, description, { place?.takeIf { it.isAttached }?.let { Rect(it.positionOnScreen(), Size(it.size.width.toFloat(), it.size.height.toFloat())) } }, { covered = true }) { covered = false; open = false }
}

@Composable
private fun WholeScreen(image: ImageBitmap, description: String, from: () -> Rect?, onShown: () -> Unit, onClosed: () -> Unit) {
    val reduce = EzerTheme.reduceMotion
    val scope = rememberCoroutineScope()
    val grown = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    fun close() {
        if (leaving) return
        leaving = true
        scope.launch {
            grown.animateTo(0f, EzerMotion.standard(reduce))
            onClosed()
        }
    }
    Dialog(::close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        PopupLeaves(still = true)
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            window?.setDimAmount(0f)
        }
        LaunchedEffect(Unit) {
            repeat(2) { withFrameNanos {} }
            onShown()
            grown.animateTo(1f, EzerMotion.standard(reduce))
        }
        var self by remember { mutableStateOf<LayoutCoordinates?>(null) }
        BoxWithConstraints(Modifier.fillMaxSize().onPlaced { self = it }.testTag("screenshot-whole")) {
            val screen = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val frame = remember(screen, image) { ScreenshotFrame(Size(image.width.toFloat(), image.height.toFloat()), screen) }
            val view = remember(frame) { ShotView(frame, { scope.launch(block = it) }) { close() } }
            val corner = with(LocalDensity.current) { 12.dp.toPx() }
            val path = remember { Path() }
            Canvas(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = description; role = Role.Image }
                    .handles(view, reduce),
            ) {
                val t = grown.value
                val away = view.pulled
                drawRect(Color.Black, alpha = (t * (1f - away)).coerceIn(0f, 1f))
                val full = view.rect()
                val origin = self?.takeIf { it.isAttached }?.positionOnScreen() ?: Offset.Zero
                val small = from()?.translate(-origin)
                    ?: Rect(full.center - Offset(full.width, full.height) * 0.45f, full.size * 0.9f)
                // The small one shows the top of a long picture. So the width decides, and what is below comes into view on the way.
                val width = lerp(small.width, full.width, t)
                val at = lerp(small.topLeft, full.topLeft, t)
                val seen = lerp(small, full, t)
                path.rewind()
                path.addRoundRect(RoundRect(seen, CornerRadius(corner * (1f - t + away).coerceIn(0f, 1f))))
                clipPath(path) {
                    drawImage(
                        image, dstOffset = IntOffset(at.x.roundToInt(), at.y.roundToInt()),
                        dstSize = IntSize(width.roundToInt().coerceAtLeast(1), (width * image.height / image.width).roundToInt().coerceAtLeast(1)),
                        alpha = if (from() == null) t.coerceIn(0f, 1f) else 1f, filterQuality = FilterQuality.High,
                    )
                }
            }
            Box(
                Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp)
                    .graphicsLayer { alpha = (grown.value * (1f - view.pulled * 3f)).coerceIn(0f, 1f) }
                    .size(EzerSize.Touch).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)).border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                    .clickable(role = Role.Button, onClickLabel = S.design.reportClose) { close() }
                    .testTag("screenshot-close"),
                contentAlignment = Alignment.Center,
            ) { Icon(EzerIcons.Close, S.design.reportClose, Modifier.size(20.dp), tint = Color.White) }
        }
    }
}

/** Where the picture is and what fingers do with it. */
@Stable
private class ShotView(private val frame: ScreenshotFrame, private val launch: (suspend kotlinx.coroutines.CoroutineScope.() -> Unit) -> Job, private val onClose: () -> Unit) {
    private var at by mutableStateOf(frame.keep(Offset.Zero, 1f))
    var zoom by mutableFloatStateOf(1f)
        private set
    /** How far down the whole picture is pulled to put it away. */
    private var pull by mutableFloatStateOf(0f)
    private var side by mutableFloatStateOf(0f)
    private var moving: Job? = null

    val pulled: Float get() = (pull / (frame.screen.height * 0.6f)).coerceIn(0f, 1f)

    fun rect(): Rect {
        val whole = frame.rect(at, zoom)
        if (pull <= 0f) return whole
        val size = whole.size * (1f - pulled * 0.35f)
        return Rect(Offset(whole.center.x - size.width / 2 + side, whole.top + pull), size)
    }

    fun hold() { moving?.cancel() }

    fun put() = onClose()

    fun move(around: Offset, by: Offset, zoomBy: Float) {
        if (zoomBy == 1f && (pull > 0f || (by.y > 0f && frame.atTop(at, zoom)))) {
            pull = (pull + by.y).coerceAtLeast(0f)
            side += by.x
            return
        }
        val next = (zoom * zoomBy).coerceIn(1f, ScreenshotFrame.MOST_ZOOM)
        at = frame.keep(frame.zoomed(at, zoom, next, around) + by, next)
        zoom = next
    }

    fun release(speed: Offset, far: Float, fast: Float, reduce: Boolean) {
        if (pull > 0f) {
            if (pull > far || speed.y > fast) return onClose()
            moving = launch {
                val start = Offset(side, pull)
                Animatable(1f).animateTo(0f, EzerMotion.standard(reduce)) { side = start.x * value; pull = start.y * value }
            }
        } else if (!reduce) moving = launch {
            AnimationState(Offset.VectorConverter, at, speed).animateDecay(exponentialDecay()) {
                val kept = frame.keep(value, zoom)
                at = kept
                if (kept != value && (kept.x != value.x && kept.y != value.y)) cancelAnimation()
            }
        }
    }

    /** Closer to where was tapped, or back to the whole picture. */
    fun step(around: Offset, reduce: Boolean) {
        val from = zoom
        val to = if (zoom > 1.05f) 1f else 2.5f
        hold()
        moving = launch {
            Animatable(from).animateTo(to, EzerMotion.standard(reduce)) {
                at = frame.zoomed(at, zoom, value, around)
                zoom = value
            }
        }
    }
}

@Composable
private fun Modifier.handles(view: ShotView, reduce: Boolean): Modifier {
    val far = with(LocalDensity.current) { 110.dp.toPx() }
    val fast = with(LocalDensity.current) { 900.dp.toPx() }
    return pointerInput(view) {
        detectTapGestures(onDoubleTap = { view.step(it, reduce) }, onTap = { if (view.zoom <= 1.05f) view.put() })
    }.pointerInput(view) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            view.hold()
            val speed = VelocityTracker()
            var way = Offset.Zero
            var moves = false
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.none { it.pressed }) break
                val by = event.calculatePan()
                way += by
                if (!moves) moves = way.getDistance() > viewConfiguration.touchSlop || event.changes.count { it.pressed } > 1
                if (!moves) continue
                // The way, not the place of a finger: lifting one of two would look like a jump.
                speed.addPosition(event.changes.first().uptimeMillis, way)
                view.move(event.calculateCentroid(), by, event.calculateZoom())
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
            if (moves) speed.calculateVelocity().let { view.release(Offset(it.x, it.y), far, fast, reduce) }
        }
    }
}
