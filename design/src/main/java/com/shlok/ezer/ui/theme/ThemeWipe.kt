package com.shlok.ezer.ui.theme

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.Window
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shows [content] in [look]. When its [colours] change because of a tap, the new ones spread over the window from the finger:
 * a picture of the window in the old colours lies on top and is cut open. A change that nobody tapped for (the system goes
 * dark in the evening), reduced motion, or a picture that cannot be taken in time switches at once.
 */
@Composable
fun <T> ThemeWipe(
    look: T, colours: (T) -> Any, reduceMotion: Boolean, picture: suspend () -> ImageBitmap?,
    modifier: Modifier = Modifier, now: () -> Long = System::nanoTime, content: @Composable (T) -> Unit,
) {
    var wiped by remember { mutableStateOf(look) }
    var old by remember { mutableStateOf<ImageBitmap?>(null) }
    val spread = remember { Animatable(1f) }
    val touch = remember { LastTouch() }
    LaunchedEffect(look) {
        val fresh = now() - touch.at < FRESH_TOUCH_NS
        val before = if (colours(look) == colours(wiped) || reduceMotion || !fresh) null
        else withTimeoutOrNull(PICTURE_MS) { picture() }
        spread.snapTo(if (before == null) 1f else 0f)
        old = before
        wiped = look
        if (before == null) return@LaunchedEffect
        spread.animateTo(1f, spring(Spring.DampingRatioNoBouncy, stiffness = 60f, visibilityThreshold = 0.002f))
        old = null
    }
    Box(
        modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val down = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.changedToDownIgnoreConsumed() } ?: continue
                    touch.place = down.position
                    touch.at = now()
                }
            }
        },
    ) {
        // Everything that is not a colour is shown without waiting for the picture.
        content(if (colours(look) == colours(wiped)) look else wiped)
        old?.let { image ->
            val hole = remember { Path() }
            Canvas(Modifier.matchParentSize().testTag("theme-wipe")) {
                val from = touch.place
                val far = hypot(maxOf(from.x, size.width - from.x), maxOf(from.y, size.height - from.y))
                val radius = far * spread.value
                hole.rewind()
                hole.addOval(androidx.compose.ui.geometry.Rect(from, radius))
                clipPath(hole, ClipOp.Difference) { drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt())) }
            }
        }
    }
}

private class LastTouch {
    var place = Offset.Zero
    var at = Long.MIN_VALUE / 2
}

/** What the window shows now, or null when Android cannot give it. */
suspend fun pictureOf(window: Window): ImageBitmap? {
    val view = window.decorView
    if (view.width <= 0 || view.height <= 0 || !view.isAttachedToWindow) return null
    return suspendCancellableCoroutine { waiting ->
        try {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window, Rect(0, 0, view.width, view.height), bitmap, { result ->
                if (waiting.isActive) waiting.resume(bitmap.asImageBitmap().takeIf { result == PixelCopy.SUCCESS })
            }, Handler(Looper.getMainLooper()))
        } catch (_: IllegalArgumentException) {
            // The window has no surface at the moment.
            if (waiting.isActive) waiting.resume(null)
        } catch (_: OutOfMemoryError) {
            if (waiting.isActive) waiting.resume(null)
        }
    }
}

private const val FRESH_TOUCH_NS = 1_500_000_000L
private const val PICTURE_MS = 150L
