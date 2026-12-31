package com.shlok.ezer.core.engine.web.cdp

import com.shlok.ezer.core.engine.web.number
import com.shlok.ezer.core.engine.web.obj
import com.shlok.ezer.core.screen.uistate.CdpKeys
import com.shlok.ezer.core.screen.uistate.KeyCombo
import com.shlok.ezer.core.screen.uistate.KeyModifier
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicReference

// All points are in the page's own pixels.

suspend fun InputTrack.viewportCssWidth(): Double {
    val metrics = query("Page.getLayoutMetrics")
    return metrics.obj("cssVisualViewport")?.width() ?: metrics.obj("cssLayoutViewport")?.width() ?: throw CdpException(0, "no viewport size", "Page.getLayoutMetrics")
}

private fun JsonObject.width() = number("clientWidth")?.takeIf { it > 0 }

suspend fun InputTrack.mouseMove(x: Double, y: Double) {
    val path = pacing.path(session.pointer ?: pacing.origin(x, y), x to y)
    path.forEachIndexed { i, (px, py) ->
        if (i > 0) pause(pacing.moveStep())
        mouse("mouseMoved", px, py, "none", 0, 0)
    }
}

suspend fun InputTrack.mouseClick(x: Double, y: Double) {
    mouseMove(x, y)
    pause(pacing.dwell())
    press(x, y, 1)
}

private suspend fun InputTrack.press(x: Double, y: Double, count: Int) {
    mouse(InputTrack.PRESSED, x, y, "left", 1, count)
    pause(pacing.press())
    mouse(InputTrack.RELEASED, x, y, "left", 0, count)
}

suspend fun InputTrack.mouseDoubleClick(x: Double, y: Double, gapMs: Long = DOUBLE_CLICK_GAP_MS) {
    mouseMove(x, y)
    pause(pacing.dwell())
    press(x, y, 1)
    pause(gapMs)
    press(x, y, 2)
}

suspend fun InputTrack.mouseWheel(x: Double, y: Double, deltaY: Double) {
    mouseMove(x, y)
    wheelInPlace(x, y, deltaY)
}

/** Where the mouse is already. To move it first would open or close what reacts to hovering. The point only counts for a mouse that has not moved yet. */
suspend fun InputTrack.wheelInPlace(x: Double, y: Double, deltaY: Double) {
    val (atX, atY) = session.pointer ?: (x to y)
    pacing.notches(deltaY).forEachIndexed { i, notch ->
        if (i > 0) pause(pacing.wheelGap())
        wheel(atX, atY, notch)
    }
}

/** True when the page started a real drag and drop, which the browser hands over to be finished here. */
suspend fun InputTrack.mouseDrag(fromX: Double, fromY: Double, toX: Double, toY: Double, steps: Int, stepDelayMs: Long = DRAG_STEP_MS): Boolean = coroutineScope {
    val taken = AtomicReference<JsonObject?>()
    // Unconfined: noted before the answer to the move that caused it arrives.
    val watch = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
        session.events.filter { it.method == "Input.dragIntercepted" }.collect { e -> e.params.obj("data")?.let { taken.compareAndSet(null, it) } }
    }
    val intercepts = try { query(INTERCEPT, enabled(true)); true } catch (_: CdpException) { false }
    try {
        mouseMove(fromX, fromY)
        pause(pacing.dwell())
        mouse(InputTrack.PRESSED, fromX, fromY, "left", 1, 1)
        pause(pacing.press())
        for (i in 1..steps.coerceAtLeast(1)) {
            pause(stepDelayMs)
            if (taken.get() != null) break
            val part = i.toDouble() / steps.coerceAtLeast(1)
            mouse("mouseMoved", fromX + (toX - fromX) * part, fromY + (toY - fromY) * part, "left", 1, 0)
        }
        if (intercepts) pause(stepDelayMs)
        val data = taken.get()
        if (data == null) mouse(InputTrack.RELEASED, toX, toY, "left", 0, 1)
        else for (type in listOf("dragEnter", "dragOver", "drop")) drag(type, toX, toY, data)
        data != null
    } finally {
        watch.cancel()
        if (intercepts) withContext(NonCancellable) { quietly(INTERCEPT, enabled(false)) }
    }
}

private fun enabled(on: Boolean) = buildJsonObject { put("enabled", on) }

suspend fun InputTrack.pressCombo(combo: KeyCombo) {
    var bits = 0
    for (m in combo.modifiers) {
        bits = bits or m.bit
        key("rawKeyDown", m.key, bits, null)
        pause(pacing.modifierGap())
    }
    val text = combo.text
    // With Shift a key has another name: "A", not "a".
    val pressed = if (text != null && text != combo.key.text) combo.key.copy(key = text) else combo.key
    // Only a key with text writes something.
    key(if (text == null) "rawKeyDown" else "keyDown", pressed, bits, text)
    pause(pacing.keyHold())
    key(InputTrack.KEY_UP, pressed, bits, null)
    for (m in combo.modifiers.asReversed()) {
        pause(pacing.modifierGap())
        bits = bits and m.bit.inv()
        key(InputTrack.KEY_UP, m.key, bits, null)
    }
}

suspend fun InputTrack.insertText(text: String) { effect("Input.insertText", buildJsonObject { put("text", text) }) }

/** Short text goes in key by key where that is possible, as a person would type it. */
suspend fun InputTrack.typeText(text: String) {
    if (!pacing.paced || text.length > pacing.limits.maxKeyedChars) return insertText(text)
    TypingRuns.split(text).forEachIndexed { r, run ->
        if (r > 0) pause(pacing.keyGap())
        if (!run.keyed) insertText(run.text)
        else run.text.forEachIndexed { i, c ->
            if (i > 0) pause(pacing.keyGap())
            pressCombo(KeyCombo(if (c in 'A'..'Z') listOf(KeyModifier.Shift) else emptyList(), CdpKeys.named(c.toString())!!))
        }
    }
}

private const val INTERCEPT = "Input.setInterceptDrags"
private const val DOUBLE_CLICK_GAP_MS = 120L
private const val DRAG_STEP_MS = 16L
