package com.shlok.ezer.capsule.region

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.shlok.ezer.feature.capsule.R
import com.shlok.ezer.i18n.tr
import com.shlok.ezer.ui.theme.EzerIcons
import com.shlok.ezer.ui.theme.EzerSize
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType

internal object RegionCopy {
    val action: String get() = tr(R.string.region_capture_action)
    val cancel: String get() = tr(R.string.region_capture_cancel)
    val done: String get() = tr(R.string.region_capture_done)
    val redraw: String get() = tr(R.string.region_capture_redraw)
    val edit: String get() = tr(R.string.region_capture_edit)
    val mosaic: String get() = tr(R.string.region_capture_mosaic)
    val mark: String get() = tr(R.string.region_capture_mark)
    val box: String get() = tr(R.string.region_capture_box)
    val circle: String get() = tr(R.string.region_capture_circle)
    val arrow: String get() = tr(R.string.region_capture_arrow)
    val undo: String get() = tr(R.string.region_capture_undo)
    val text: String get() = tr(R.string.region_capture_text)
    val textHint: String get() = tr(R.string.region_capture_text_hint)
    val frozen: String get() = tr(R.string.region_capture_frozen)
}

@Composable
internal fun RegionCaptureOverlay(
    bitmap: Bitmap,
    insetTopPx: Int,
    insetBottomPx: Int,
    onCancel: () -> Unit,
    onConfirm: (RegionEdit) -> Unit,
    onRotated: () -> Unit,
    onIme: (Boolean) -> Unit,
) {
    val initial = remember(bitmap.width, bitmap.height) { RegionFlow.start(bitmap.width, bitmap.height) }
    var flow by remember(bitmap.width, bitmap.height) { mutableStateOf(initial) }
    val holder = remember(bitmap.width, bitmap.height) { DrawnFlow(initial) }
    val clock = remember(bitmap.width, bitmap.height) { HintClock() }
    var closed by remember { mutableStateOf(false) }
    val sizes = remember(bitmap.width, bitmap.height) { SizeHolder() }
    var base by remember { mutableStateOf<IntArray?>(null) }
    val density = LocalDensity.current
    val top = with(density) { insetTopPx.toDp() }
    val bottom = with(density) { insetBottomPx.toDp() }
    val textPx = with(density) { 18.sp.toPx() }.toInt().coerceAtLeast(1)
    val reduceMotion = EzerTheme.reduceMotion
    fun publish(next: RegionFlow) {
        val sized = next.withLabelPx(textPx)
        holder.flow = sized
        flow = sized
    }
    fun finish(block: () -> Unit) {
        if (closed) return
        closed = true
        block()
    }
    LaunchedEffect(flow.model.editing != null) { onIme(flow.model.editing != null) }
    LaunchedEffect(bitmap.width, bitmap.height, reduceMotion) {
        if (reduceMotion) {
            publish(holder.flow.skipHint())
            return@LaunchedEffect
        }
        var started = 0L
        while (holder.flow.stage == RegionStage.Hint) {
            val now = withFrameNanos { it }
            val width = sizes.width
            val height = sizes.height
            if (width <= 0 || height <= 0) continue
            if (started == 0L) started = now
            val ms = (now - started) / 1_000_000
            clock.elapsed = ms
            val current = holder.flow
            if (current.stage != RegionStage.Hint) break
            val next = current.afterHintClock(ms, width, height)
            if (holder.flow.stage != RegionStage.Hint) break
            if (next.stage != RegionStage.Hint) publish(next)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            finish(onCancel)
        }
    }
    Box(
        Modifier.fillMaxSize().testTag("region-overlay").onSizeChanged { size ->
            sizes.width = size.width
            sizes.height = size.height
            val prev = base
            if (prev == null) {
                if (size.width > 0 && size.height > 0) base = intArrayOf(size.width, size.height)
            } else if (aspectShift(prev[0], prev[1], size.width, size.height)) {
                finish(onRotated)
            }
        }.semantics { contentDescription = RegionCopy.frozen; role = Role.Image },
    ) {
        if (flow.stage == RegionStage.Editing) {
            CropEditor(
                bitmap = bitmap,
                image = remember(bitmap) { bitmap.asImageBitmap() },
                flow = flow,
                insetTop = top,
                insetBottom = bottom,
                onFlow = { if (!closed) publish(it) },
                onDone = {
                    val current = holder.flow.finishTyping()
                    val marks = current.exportMarks()
                    val crop = confirmedCrop(current.model) ?: return@CropEditor
                    if (regionDelivery(RegionEdit(crop, marks)) != RegionDelivery.Pending) return@CropEditor
                    finish { onConfirm(RegionEdit(crop, marks)) }
                },
            )
        } else {
            FrozenFrame(
                bitmap = bitmap,
                flow = flow,
                clock = clock,
                insetTopPx = insetTopPx,
                onFlow = { if (!closed) publish(it) },
            )
            CancelKey(
                Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = top + 8.dp),
                onClick = { finish(onCancel) },
            )
        }
        val showBar = flow.chrome == RegionChrome.Actions
        val enter = remember(reduceMotion) {
            if (reduceMotion) fadeIn(snap()) else slideInVertically(tween(280)) { it } + fadeIn(tween(180))
        }
        val exit = remember(reduceMotion) {
            if (reduceMotion) fadeOut(snap()) else slideOutVertically(tween(180)) { it }
        }
        AnimatedVisibility(
            visible = showBar,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = enter,
            exit = exit,
        ) {
            RegionBar(
                Modifier.padding(start = 8.dp, end = 8.dp, bottom = bottom + 18.dp),
                onRedraw = { publish(holder.flow.redraw()) },
                onEdit = { publish(holder.flow.edit()) },
                onDone = {
                    val current = holder.flow.finishTyping()
                    val marks = current.exportMarks()
                    val crop = confirmedCrop(current.model) ?: return@RegionBar
                    if (regionDelivery(RegionEdit(crop, marks)) != RegionDelivery.Pending) return@RegionBar
                    finish { onConfirm(RegionEdit(crop, marks)) }
                },
            )
        }
    }
}

private class DrawnFlow(initial: RegionFlow) {
    var flow by mutableStateOf(initial)
}

private class SizeHolder(var width: Int = 0, var height: Int = 0)

private class HintClock {
    var elapsed by mutableLongStateOf(0L)
}

@Stable
private class FrozenPhoto(val bitmap: Bitmap)

@Composable
private fun FrozenFrame(
    bitmap: Bitmap,
    flow: RegionFlow,
    clock: HintClock,
    insetTopPx: Int,
    onFlow: (RegionFlow) -> Unit,
) {
    val photo = remember(bitmap) { FrozenPhoto(bitmap) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        FrozenStill(photo)
        ShadeCanvas(bitmap = bitmap, flow = flow, clock = clock, insetTopPx = insetTopPx, onFlow = onFlow)
    }
}

@Composable
private fun FrozenStill(photo: FrozenPhoto) {
    val image = remember(photo.bitmap) { photo.bitmap.asImageBitmap() }
    Image(
        bitmap = image,
        contentDescription = null,
        modifier = Modifier.fillMaxSize().graphicsLayer(),
        contentScale = ContentScale.Fit,
    )
}

@Composable
private fun ShadeCanvas(
    bitmap: Bitmap,
    flow: RegionFlow,
    clock: HintClock,
    insetTopPx: Int,
    onFlow: (RegionFlow) -> Unit,
) {
    val elapsed = clock.elapsed
    val drawn = remember(bitmap.width, bitmap.height) { DrawnFlow(flow) }
    drawn.flow = flow
    val report = rememberUpdatedState(onFlow)
    Canvas(
        Modifier.fillMaxSize().pointerInput(bitmap.width, bitmap.height) {
            val handle = 28.dp.toPx()
            fun map() = FrameMap.of(size.width, size.height, bitmap.width, bitmap.height)
            awaitEachGesture {
                val down = awaitFirstDown()
                fun apply(next: RegionFlow) {
                    drawn.flow = next
                    report.value(next)
                }
                apply(drawn.flow.pointerDown(map(), down.position.x, down.position.y, handle))
                down.consume()
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        apply(drawn.flow.pointerUp(map()))
                        break
                    }
                    apply(drawn.flow.pointerMove(map(), change.position.x, change.position.y))
                    change.consume()
                }
            }
        },
    ) {
        if (bitmap.isRecycled) return@Canvas
        val map = FrameMap.of(size.width.toInt(), size.height.toInt(), bitmap.width, bitmap.height)
        val shown = drawn.flow
        val hint = shown.hintFrame(elapsed, size.width.toInt(), size.height.toInt())
        val selection = shown.model.selection
        val hole = if (selection != null && hint == null) map.viewRectOf(selection) else null
        val dim = Color(0xFF141414).copy(alpha = 0.48f)
        dimBands(size.width, size.height, insetTopPx.toFloat(), hole).forEach { band ->
            drawRect(dim, topLeft = Offset(band.l, band.t), size = Size(band.r - band.l, band.b - band.t))
        }
        shown.model.marks.forEach { drawMark(map, it) }
        shown.previewMosaic()?.let { drawMosaicStroke(map, it) }
        shown.previewBox()?.let { drawBoxMark(map, it) }
        shown.previewOval()?.let { drawOvalMark(map, it) }
        shown.previewSmear()?.let { drawSmear(map, it) }
        shown.previewArrow()?.let { drawArrow(map, it) }
        if (selection != null && hint == null) drawSelection(map.viewRectOf(selection), handles = true, alpha = 1f)
        if (hint != null) {
            drawSelection(
                ViewRect(hint.left, hint.top, hint.right, hint.bottom),
                handles = false,
                alpha = hint.opacity,
            )
            drawCircle(Color.White.copy(alpha = 0.32f * hint.opacity), 16.dp.toPx(), Offset(hint.fingerX, hint.fingerY))
            drawCircle(Color.White, 11.dp.toPx(), Offset(hint.fingerX, hint.fingerY), alpha = hint.opacity)
        }
    }
}

@Composable
private fun CancelKey(modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(34.dp).testTag("region-cancel").clip(CircleShape).background(Color.White.copy(alpha = 0.86f))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = RegionCopy.cancel },
        contentAlignment = Alignment.Center,
    ) {
        Icon(EzerIcons.Close, null, Modifier.size(EzerSize.TileIcon), tint = Color(0xFF222222))
    }
}

@Composable
private fun RegionBar(
    modifier: Modifier,
    onRedraw: () -> Unit,
    onEdit: () -> Unit,
    onDone: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.Bottom,
    ) {
        RoundTool(RegionCopy.redraw, "region-redraw", EzerIcons.Refresh, on = false, primary = false, onClick = onRedraw)
        RoundTool(RegionCopy.edit, "region-edit", EzerIcons.Edit, on = false, primary = false, onClick = onEdit)
        RoundTool(RegionCopy.done, "region-done", EzerIcons.Check, on = false, primary = true, onClick = onDone)
    }
}

@Composable
private fun CropEditor(
    bitmap: Bitmap,
    image: ImageBitmap,
    flow: RegionFlow,
    insetTop: androidx.compose.ui.unit.Dp,
    insetBottom: androidx.compose.ui.unit.Dp,
    onFlow: (RegionFlow) -> Unit,
    onDone: () -> Unit,
) {
    val crop = flow.model.selection
    val drawn = remember(bitmap.width, bitmap.height) { DrawnFlow(flow) }
    drawn.flow = flow
    val plate = remember(bitmap) { MosaicPlate() }
    DisposableEffect(plate) { onDispose { plate.dispose() } }
    val report = rememberUpdatedState(onFlow)
    Box(Modifier.fillMaxSize().background(Color(0xFF161616)).testTag("region-editor")) {
        if (crop != null) {
            Canvas(
                Modifier.fillMaxSize().pointerInput(bitmap.width, bitmap.height, crop) {
                    val handle = 28.dp.toPx()
                    val padX = 24.dp.toPx()
                    val padTop = 72.dp.toPx()
                    val padBottom = 108.dp.toPx()
                    fun map(): FrameMap {
                        val dst = fitCrop(
                            size.width.toFloat(), size.height.toFloat(), crop.width, crop.height,
                            padX, padTop, padX, padBottom,
                        ) ?: return FrameMap.of(size.width, size.height, bitmap.width, bitmap.height)
                        return cropFrame(size.width, size.height, bitmap.width, bitmap.height, crop, dst)
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun apply(next: RegionFlow) {
                            drawn.flow = next
                            report.value(next)
                        }
                        apply(drawn.flow.pointerDown(map(), down.position.x, down.position.y, handle))
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                apply(drawn.flow.pointerUp(map()))
                                break
                            }
                            apply(drawn.flow.pointerMove(map(), change.position.x, change.position.y))
                            change.consume()
                        }
                    }
                },
            ) {
                if (bitmap.isRecycled) return@Canvas
                val padX = 24.dp.toPx()
                val padTop = 72.dp.toPx()
                val padBottom = 108.dp.toPx()
                val dst = fitCrop(size.width, size.height, crop.width, crop.height, padX, padTop, padX, padBottom) ?: return@Canvas
                val map = cropFrame(size.width.toInt(), size.height.toInt(), bitmap.width, bitmap.height, crop, dst)
                drawImage(
                    image,
                    srcOffset = IntOffset(crop.l, crop.t),
                    srcSize = IntSize(crop.width, crop.height),
                    dstOffset = IntOffset(dst.l.toInt(), dst.t.toInt()),
                    dstSize = IntSize(dst.width.toInt().coerceAtLeast(1), dst.height.toInt().coerceAtLeast(1)),
                )
                val shown = drawn.flow
                plate.draw(this, bitmap, dst, map, shown.model.marks, shown.previewMosaic())
                shown.model.marks.forEachIndexed { index, mark ->
                    if (mark !is RegionMark.Mosaic) drawEditorMark(map, mark, index, shown)
                }
                shown.previewBox()?.let { drawBoxMark(map, it) }
                shown.previewOval()?.let { drawOvalMark(map, it) }
                shown.previewArrow()?.let { drawArrow(map, it) }
                drawShapeHandles(map, shown)
            }
            val editing = flow.model.editing
            val label = editing?.let { flow.model.marks.getOrNull(it) as? RegionMark.Label }
            if (label != null) {
                InPlaceLabel(
                    bitmap = bitmap,
                    crop = crop,
                    label = label,
                    onText = { value ->
                        val next = drawn.flow.typeText(value)
                        drawn.flow = next
                        onFlow(next)
                    },
                    onDone = { onFlow(drawn.flow.finishTyping()) },
                )
            }
        }
        Text(
            RegionCopy.cancel,
            Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = insetTop + 4.dp)
                .testTag("region-editor-cancel")
                .clickable(role = Role.Button) { onFlow(drawn.flow.discardEdit()) }
                .semantics { contentDescription = RegionCopy.cancel }
                .padding(12.dp),
            color = Color.White,
            fontSize = 16.sp,
        )
        Column(Modifier.align(Alignment.BottomCenter).padding(start = 8.dp, end = 8.dp, bottom = insetBottom + 12.dp)) {
            if (flow.tool == RegionTool.Mosaic) {
                Slider(
                    value = flow.brush,
                    onValueChange = { onFlow(drawn.flow.setBrush(it)) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("region-brush"),
                )
            }
            EditorBar(
                Modifier,
                flow = flow,
                onToggleMark = { onFlow(drawn.flow.toggleMarkMenu()) },
                onTool = { onFlow(drawn.flow.pick(it)) },
                onUndo = { onFlow(drawn.flow.undo()) },
            onDone = onDone,
            )
        }
    }
}

@Composable
private fun EditorBar(
    modifier: Modifier,
    flow: RegionFlow,
    onToggleMark: () -> Unit,
    onTool: (RegionTool) -> Unit,
    onUndo: () -> Unit,
    onDone: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.Bottom,
    ) {
        RoundTool(RegionCopy.mosaic, "region-mosaic", EzerIcons.Apps, on = flow.tool == RegionTool.Mosaic, primary = false) {
            onTool(RegionTool.Mosaic)
        }
        MarkTool(flow, onToggleMark, onTool)
        RoundTool(RegionCopy.text, "region-text", EzerIcons.Letter, on = flow.tool == RegionTool.Text, primary = false) {
            onTool(RegionTool.Text)
        }
        RoundTool(
            RegionCopy.undo, "region-undo", EzerIcons.Undo,
            on = false, primary = false, enabled = flow.canUndo, onClick = onUndo,
        )
        RoundTool(RegionCopy.done, "region-done", EzerIcons.Check, on = false, primary = true, onClick = onDone)
    }
}

@Composable
private fun MarkTool(flow: RegionFlow, onToggle: () -> Unit, onTool: (RegionTool) -> Unit) {
    val active = flow.markMenu || flow.tool in editorMarkTools
    Box(Modifier.width(64.dp).zIndex(if (flow.markMenu) 2f else 0f), contentAlignment = Alignment.BottomCenter) {
        if (flow.markMenu) {
            Column(
                Modifier.align(Alignment.BottomCenter).offset(y = (-78).dp).requiredWidth(210.dp).zIndex(2f),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier.clip(RoundedCornerShape(18.dp)).background(Color(0xF01C1C1C))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PopItem(RegionCopy.box, "region-mark-box", EzerIcons.Frame) { onTool(RegionTool.Box) }
                    PopItem(RegionCopy.circle, "region-mark-circle", EzerIcons.Ring) { onTool(RegionTool.Oval) }
                    PopItem(RegionCopy.arrow, "region-mark-arrow", EzerIcons.Arrow) { onTool(RegionTool.Arrow) }
                }
                Box(
                    Modifier.size(10.dp).offset(y = (-6).dp).graphicsLayer { rotationZ = 45f }.background(Color(0xF01C1C1C)),
                )
            }
        }
        RoundTool(RegionCopy.mark, "region-mark", EzerIcons.Mark, on = active, primary = false, onClick = onToggle)
    }
}

@Composable
private fun PopItem(label: String, tag: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column(
        Modifier.width(58.dp).testTag(tag).clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(EzerSize.TileIcon), tint = Color.White)
        }
        Text(label, style = EzerType.Caption, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun RoundTool(
    label: String,
    tag: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    on: Boolean,
    primary: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val filled = primary || on
    Column(
        Modifier.width(64.dp).heightIn(min = 48.dp).testTag(tag)
            .graphicsLayer { alpha = if (enabled) 1f else 0.28f }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label; selected = on },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .background(if (filled) Color.White else Color.White.copy(alpha = 0.16f))
                .border(1.dp, if (filled) Color.White else Color.White.copy(alpha = 0.28f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(EzerSize.Icon), tint = if (filled) Color(0xFF111111) else Color.White)
        }
        Text(label, color = Color.White, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun InPlaceLabel(
    bitmap: Bitmap,
    crop: PxRect,
    label: RegionMark.Label,
    onText: (String) -> Unit,
    onDone: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val density = LocalDensity.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val padX = with(density) { 24.dp.toPx() }
        val padTop = with(density) { 72.dp.toPx() }
        val padBottom = with(density) { 108.dp.toPx() }
        val viewW = with(density) { maxWidth.toPx() }
        val viewH = with(density) { maxHeight.toPx() }
        val dst = fitCrop(viewW, viewH, crop.width, crop.height, padX, padTop, padX, padBottom)
            ?: return@BoxWithConstraints
        val map = cropFrame(viewW.toInt(), viewH.toInt(), bitmap.width, bitmap.height, crop, dst)
        val view = map.viewRectOf(label.bounds)
        val inset = with(density) { 16.dp.toPx() }
        val minSide = with(density) { 24.dp.toPx() }
        val left = (view.l + inset).coerceAtLeast(0f)
        val top = (view.t + inset).coerceAtLeast(0f)
        val fieldW = (view.width - inset * 2f).coerceAtLeast(minSide)
        val fieldH = (view.height - inset * 2f).coerceAtLeast(minSide)
        BasicTextField(
            value = label.text,
            onValueChange = onText,
            modifier = Modifier
                .offset(x = with(density) { left.toDp() }, y = with(density) { top.toDp() })
                .size(width = with(density) { fieldW.toDp() }, height = with(density) { fieldH.toDp() })
                .testTag("region-text-field")
                .focusRequester(focus)
                .semantics { contentDescription = RegionCopy.textHint },
            textStyle = TextStyle(color = Color.Transparent, fontSize = 16.sp),
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
        )
    }
}
