package com.shlok.ezer.task

import android.app.Notification
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import com.shlok.ezer.core.agent.ProgressCount
import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

/** More steps than this are too thin to tell apart, so the bar is drawn in one piece. */
private const val MAX_PIECES = 12

/**
 * A bar with a real count. Android 16 draws one piece per step, older versions one plain bar. [longText] needs the big text
 * style, which cannot be combined with the pieces, so then the plain bar is used too.
 */
internal fun Notification.Builder.showCount(count: ProgressCount?, longText: Boolean): Notification.Builder {
    // One piece is no progress: its line would stay empty until the task is over.
    if (count == null || count.total < 2) return this
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && !longText) return setStyle(pieces(count))
    return setProgress(count.total, count.done, false)
}

@RequiresApi(Build.VERSION_CODES.BAKLAVA)
private fun pieces(count: ProgressCount): Notification.ProgressStyle {
    val style = Notification.ProgressStyle().setStyledByProgress(true).setProgress(count.done)
    if (count.total <= MAX_PIECES) repeat(count.total) { style.addProgressSegment(Notification.ProgressStyle.Segment(1)) }
    else style.addProgressSegment(Notification.ProgressStyle.Segment(count.total))
    return style
}

/**
 * What the lock screen shows instead when the user hides private content there: [title] and nothing of the task itself.
 * [actions] are for buttons that are safe for anyone who holds the phone, such as stopping.
 */
internal fun Notification.Builder.privateWhenLocked(
    context: Context, channel: String, title: String, count: ProgressCount? = null, actions: List<Notification.Action> = emptyList(),
): Notification.Builder {
    val locked = Notification.Builder(context, channel)
        .setSmallIcon(DesignR.drawable.ic_notification)
        .setContentTitle(title)
        .setContentText(S.taskEngine.lockedHint)
        .showCount(count, longText = false)
    actions.forEach(locked::addAction)
    return setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(locked.build())
}
