package com.shlok.ezer.core.engine.web.cdp

import com.shlok.ezer.core.screen.uistate.CdpKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed interface InputOutcome<out T> {
    data class Done<T>(val value: T) : InputOutcome<T>

    /** The page has certainly seen nothing of it. */
    data class NotSent(val error: Throwable) : InputOutcome<Nothing>

    /** Some of it may have reached the page, so doing it again could do it twice. */
    data class Uncertain(val error: Throwable) : InputOutcome<Nothing>
}

/** Where a point of the view is in the page, when the page is laid out wider or narrower than the view. */
object CdpGeometry {
    fun scale(viewWidth: Int, cssWidth: Double): Double = if (viewWidth > 0 && cssWidth > 0 && cssWidth.isFinite()) viewWidth / cssWidth else 1.0
    fun toCss(viewPx: Int, scale: Double): Double = viewPx / scale
}

/** Runs [block] with the mouse and keyboard of the page. However it ends, no button and no key stays down. */
suspend fun <T> CdpSession.input(timeoutMs: Long, pacing: InputPacing, block: suspend InputTrack.() -> T): InputOutcome<T> {
    val track = InputTrack(this, timeoutMs, pacing)
    return try {
        InputOutcome.Done(track.block())
    } catch (e: CancellationException) {
        track.release()
        throw e
    } catch (e: Exception) {
        track.release()
        if (track.mayHaveArrived) InputOutcome.Uncertain(e) else InputOutcome.NotSent(e)
    }
}

suspend fun <T> CdpSession.input(timeoutMs: Long, block: suspend InputTrack.() -> T): InputOutcome<T> = input(timeoutMs, InputPacing.Instant, block)

/** One gesture. Remembers what is held down and whether the page may have noticed anything yet. */
class InputTrack internal constructor(internal val session: CdpSession, private val timeoutMs: Long, internal val pacing: InputPacing) {
    internal var mayHaveArrived = false
        private set
    private var pressedAt: Pair<Double, Double>? = null
    private var dragging = false
    private val heldKeys = ArrayList<CdpKey>()

    /** Something the page can notice. */
    internal suspend fun effect(method: String, params: JsonObject): JsonObject {
        val before = mayHaveArrived
        if (!session.closed.value) mayHaveArrived = true
        try {
            return session.send(method, params, timeoutMs = timeoutMs)
        } catch (e: CdpException) {
            // Refused, so this one did nothing.
            mayHaveArrived = before
            throw e
        }
    }

    /** Something the page cannot notice. */
    internal suspend fun query(method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject = session.send(method, params, timeoutMs = timeoutMs)

    internal suspend fun pause(ms: Long) { if (ms > 0) delay(ms) }

    internal suspend fun mouse(type: String, x: Double, y: Double, button: String, buttons: Int, clicks: Int) {
        if (type == PRESSED) pressedAt = x to y
        effect(MOUSE, mouseParams(type, x, y, button, buttons, clicks))
        if (type == RELEASED) pressedAt = null
        session.pointer = x to y
    }

    internal suspend fun wheel(x: Double, y: Double, deltaY: Double) {
        val base = mouseParams("mouseWheel", x, y, "none", 0, 0)
        effect(MOUSE, JsonObject(base + buildJsonObject { put("deltaX", 0.0); put("deltaY", deltaY) }))
        session.pointer = x to y
    }

    internal suspend fun drag(type: String, x: Double, y: Double, data: JsonObject) {
        dragging = true
        effect("Input.dispatchDragEvent", buildJsonObject { put("type", type); put("x", scaled(x)); put("y", scaled(y)); put("data", data) })
        if (type == "drop") { dragging = false; pressedAt = null }
        session.pointer = x to y
    }

    internal suspend fun key(type: String, key: CdpKey, modifiers: Int, text: String?) {
        if (type != KEY_UP) heldKeys += key
        effect(KEY, keyParams(type, key, modifiers, text))
        if (type == KEY_UP) heldKeys.remove(key)
    }

    /** Lets go of everything. Also when nobody wants the gesture any more, and with little patience: the page may be stuck. */
    internal suspend fun release() = withContext(NonCancellable) {
        if (session.closed.value) return@withContext
        if (dragging) quietly("Input.cancelDragging", JsonObject(emptyMap()))
        pressedAt?.let { (x, y) -> quietly(MOUSE, mouseParams(RELEASED, x, y, "left", 0, 1)) }
        for (key in heldKeys.asReversed()) quietly(KEY, keyParams(KEY_UP, key, 0, null))
        dragging = false
        pressedAt = null
        heldKeys.clear()
    }

    internal suspend fun quietly(method: String, params: JsonObject) {
        try { session.send(method, params, timeoutMs = RELEASE_TIMEOUT_MS) } catch (e: Exception) { if (e is CancellationException) throw e }
    }

    internal fun scaled(css: Double): Double = css * session.inputScale

    private fun mouseParams(type: String, x: Double, y: Double, button: String, buttons: Int, clicks: Int) = buildJsonObject {
        put("type", type); put("x", scaled(x)); put("y", scaled(y)); put("button", button); put("buttons", buttons); put("clickCount", clicks); put("pointerType", "mouse")
    }

    private fun keyParams(type: String, key: CdpKey, modifiers: Int, text: String?) = buildJsonObject {
        put("type", type)
        if (modifiers != 0) put("modifiers", modifiers)
        put("key", if (text != null && text.length == 1 && text[0].isLetter()) text else key.key)
        put("code", key.code); put("windowsVirtualKeyCode", key.keyCode); put("nativeVirtualKeyCode", key.keyCode)
        if (text != null) { put("text", text); put("unmodifiedText", text) }
    }

    companion object {
        const val RELEASE_TIMEOUT_MS: Long = 1_000
        internal const val PRESSED = "mousePressed"
        internal const val RELEASED = "mouseReleased"
        internal const val KEY_UP = "keyUp"
        private const val MOUSE = "Input.dispatchMouseEvent"
        private const val KEY = "Input.dispatchKeyEvent"
    }
}
