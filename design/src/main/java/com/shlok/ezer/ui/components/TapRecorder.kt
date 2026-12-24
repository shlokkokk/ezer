package com.shlok.ezer.ui.components

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import com.shlok.ezer.diag.EzerLog
import kotlin.math.hypot

/** Test builds only: writes down every touch in Ezer with the name of what was under the finger. Never what stands in a text field. */
object TapRecorder : Application.ActivityLifecycleCallbacks {
    const val TAG = "EzerTouch"
    private const val LABEL_MAX = 60
    private const val LONG_MS = 450L
    private const val MOVE_DP = 16

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = watch(activity.window)
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    fun watch(window: Window) {
        val before = window.callback ?: return
        if (EzerLog.detailed && before !is Watched) window.callback = Watched(before, window)
    }

    private class Watched(private val before: Window.Callback, private val window: Window) : Window.Callback by before {
        private val touches = Touches { window.decorView }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            touches.on(event)
            return before.dispatchTouchEvent(event)
        }

        // These have a body in the interface, and Kotlin does not hand such calls on by itself.
        override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) =
            before.onProvideKeyboardShortcuts(data, menu, deviceId)

        override fun onPointerCaptureChanged(hasCapture: Boolean) = before.onPointerCaptureChanged(hasCapture)
    }

    /** One finger on one window. [root] is asked only when the finger goes up. */
    class Touches(private val root: () -> View) {
        private var x = 0f
        private var y = 0f
        private var target = ""

        fun on(event: MotionEvent) {
            if (!EzerLog.detailed) return
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = event.x
                    y = event.y
                    // Asked before the touch does anything: afterwards the page can be another one.
                    target = under(root(), Offset(x, y))
                }
                MotionEvent.ACTION_UP -> note(root(), target, Offset(x, y), Offset(event.x, event.y), event.eventTime - event.downTime)
            }
        }
    }

    internal fun note(root: View, target: String, from: Offset, to: Offset, ms: Long) {
        val moved = hypot(to.x - from.x, to.y - from.y) > MOVE_DP * root.resources.displayMetrics.density
        val what = if (moved) "swiped to ${to.x.toInt()},${to.y.toInt()} in $ms ms, from" else if (ms >= LONG_MS) "held for $ms ms:" else "tapped"
        EzerLog.d(TAG) { "$what $target at ${from.x.toInt()},${from.y.toInt()}" }
    }

    internal fun under(root: View, at: Offset): String = if (secret(root)) "a protected page" else runCatching {
        roots(root).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
            .filter { it.boundsInWindow.contains(at) && it.canBeUsed() }
            .minByOrNull { it.size.width.toLong() * it.size.height }?.let(::name) ?: "nothing that reacts"
    }.getOrElse { "something unknown (${it.javaClass.simpleName})" }

    private fun roots(view: View): List<RootForTest> = buildList {
        if (view is RootForTest) add(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) addAll(roots(view.getChildAt(i)))
    }

    /** Pages that forbid pictures of them are not described either. */
    private fun secret(root: View): Boolean =
        ((root.rootView.layoutParams as? WindowManager.LayoutParams)?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE != 0

    private fun SemanticsNode.canBeUsed(): Boolean =
        SemanticsActions.OnClick in config || SemanticsActions.SetText in config || SemanticsActions.OnLongClick in config || SemanticsActions.SetProgress in config

    /** One sign alone is a key of a number pad, and what is typed there can be a code. */
    internal fun shown(words: String): String = when (words.trim().length) {
        0 -> ""
        1 -> " (one sign)"
        else -> " \"${words.trim().take(LABEL_MAX)}\""
    }

    private fun name(node: SemanticsNode): String {
        val c = node.config
        if (SemanticsProperties.Password in c) return "a password field"
        val field = SemanticsActions.SetText in c
        val words = if (field) null else (c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } ?: c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "))
        val tag = c.getOrNull(SemanticsProperties.TestTag)?.let { " [$it]" }.orEmpty()
        val state = c.getOrNull(SemanticsProperties.ToggleableState)?.let { ", it was $it" }.orEmpty()
        val off = if (SemanticsProperties.Disabled in c) ", switched off" else ""
        val kind = if (field) "a text field" else c.getOrNull(SemanticsProperties.Role)?.toString() ?: "item"
        return "$kind${words?.let(::shown).orEmpty()}$tag$state$off"
    }
}

/** For a menu, which has no window that could be watched. */
internal fun Modifier.recordsTaps(): Modifier = if (!EzerLog.detailed) this else composed {
    val view = LocalView.current
    val place = androidx.compose.runtime.remember { arrayOfNulls<LayoutCoordinates>(1) }
    onGloballyPositioned { place[0] = it }.pointerInput(view) {
        awaitPointerEventScope {
            var from = Offset.Zero
            var since = 0L
            var target = ""
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.first()
                val at = change.position + (place[0]?.takeIf { it.isAttached }?.positionInWindow() ?: Offset.Zero)
                when (event.type) {
                    PointerEventType.Press -> { from = at; since = change.uptimeMillis; target = TapRecorder.under(view, at) }
                    PointerEventType.Release -> TapRecorder.note(view, target, from, at, change.uptimeMillis - since)
                }
            }
        }
    }
}
