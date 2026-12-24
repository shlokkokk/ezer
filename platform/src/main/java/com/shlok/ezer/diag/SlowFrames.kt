package com.shlok.ezer.diag

import android.app.Activity
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics

/** Test builds only: writes down every picture of an Ezer page that took long enough to be seen as a hitch. */
internal object SlowFrames {
    private const val TAG = "EzerFrames"
    private const val LIMIT_MS = 100L
    private const val NANOS = 1_000_000L
    private val handler by lazy { Handler(HandlerThread("ezer-frames").apply { start() }.looper) }

    fun watch(activity: Activity) {
        if (!EzerLog.detailed) return
        val page = activity.javaClass.simpleName
        runCatching {
            activity.window.addOnFrameMetricsAvailableListener({ _, metrics, _ ->
                val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION) / NANOS
                if (total >= LIMIT_MS) EzerLog.i(TAG, "$page took $total ms for one picture: ${parts(metrics)}")
            }, handler)
        }
    }

    private fun parts(m: FrameMetrics): String = listOf(
        "waited" to FrameMetrics.UNKNOWN_DELAY_DURATION, "input" to FrameMetrics.INPUT_HANDLING_DURATION, "animation" to FrameMetrics.ANIMATION_DURATION,
        "layout" to FrameMetrics.LAYOUT_MEASURE_DURATION, "draw" to FrameMetrics.DRAW_DURATION,
    ).joinToString { (name, id) -> "$name ${m.getMetric(id) / NANOS}" } + if (m.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L) ", its first" else ""
}
