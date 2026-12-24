package com.shlok.ezer.ui.components

import com.shlok.ezer.diag.EzerLog
import com.shlok.ezer.ui.theme.EzerMotion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.AnimatedContent
import android.content.Context
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.shlok.ezer.platform.findActivity
import com.shlok.ezer.ui.theme.EzerShapes
import com.shlok.ezer.ui.theme.EzerTheme
import com.shlok.ezer.ui.theme.EzerType
import kotlinx.coroutines.delay

/** A short message that goes away by itself. [long] is for text that takes longer to read, such as a reason. */
class Notice internal constructor(val id: Long, val text: String, val long: Boolean)

/** The messages of one activity, oldest first. Kept while the activity is rebuilt, so none is lost by turning the phone. */
class NoticeQueue : ViewModel() {
    private val waiting = mutableStateListOf<Notice>()
    private var nextId = 0L

    /** True while the activity draws an [EzerNoticeHost]. */
    internal var hosted = false

    val current: Notice? get() = waiting.firstOrNull()
    internal val crowded: Boolean get() = waiting.size > 1

    /** The same text again does not wait behind itself: it is shown for the full time once more. */
    fun show(text: String, long: Boolean = false) {
        waiting.removeAll { it.text == text }
        waiting += Notice(++nextId, text, long)
    }

    fun dismiss(id: Long) {
        waiting.removeAll { it.id == id }
    }

    /** Hands what is still waiting to the system, because the page is no longer in sight. */
    internal fun leaveTo(context: Context) {
        val left = waiting.toList()
        waiting.clear()
        left.forEach { context.toast(it.text, it.long) }
    }
}

private fun Context.toast(text: String, long: Boolean) =
    Toast.makeText(applicationContext, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()

/**
 * Tells the user something short, such as "Copied". Shown by the [EzerNoticeHost] of the activity. Where none is in sight
 * (a floating window, a dialog that stays on top, Ezer in the background, a page that closes at once) it becomes a system
 * toast, so the message always arrives. Main thread only, like a toast.
 */
fun Context.showNotice(text: String, long: Boolean = false) {
    EzerLog.d("EzerNotice") { "says: ${text.take(120)}" }
    val activity = (findActivity() as? ComponentActivity)?.takeIf { it.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
    val queue = activity?.let { ViewModelProvider(it)[NoticeQueue::class.java] }
    if (queue?.hosted == true) queue.show(text, long) else toast(text, long)
}

fun Context.showNotice(@StringRes text: Int, long: Boolean = false) = showNotice(getString(text), long)

/** Draws the notices of this activity above its page. Goes last into the root box of the activity, once. */
@Composable
fun BoxScope.EzerNoticeHost() {
    val activity = LocalContext.current.findActivity() as? ComponentActivity ?: return
    val queue = remember(activity) { ViewModelProvider(activity)[NoticeQueue::class.java] }
    DisposableEffect(activity, queue) {
        val whenHidden = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !activity.isChangingConfigurations) queue.leaveTo(activity)
        }
        queue.hosted = true
        activity.lifecycle.addObserver(whenHidden)
        onDispose {
            queue.hosted = false
            activity.lifecycle.removeObserver(whenHidden)
        }
    }
    // A dialog, sheet or menu has a window of its own that covers this one. Most close right after the tap that caused the notice.
    val focused = LocalWindowInfo.current.isWindowFocused
    val accessibility = LocalAccessibilityManager.current
    val waiting = queue.current
    LaunchedEffect(waiting?.id, focused, queue.crowded) {
        if (waiting == null) return@LaunchedEffect
        if (!focused) {
            delay(COVERED_MS)
            queue.leaveTo(activity)
            return@LaunchedEffect
        }
        val time = if (queue.crowded) CROWDED_MS else if (waiting.long) LONG_MS else SHORT_MS
        delay(accessibility?.calculateRecommendedTimeoutMillis(time, containsText = true) ?: time)
        queue.dismiss(waiting.id)
    }
    val reduce = EzerTheme.reduceMotion
    AnimatedContent(
        waiting.takeIf { focused },
        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(start = 24.dp, end = 24.dp, bottom = 88.dp),
        transitionSpec = {
            ContentTransform(
                fadeIn(EzerMotion.quick(reduce)) + scaleIn(EzerMotion.expressive(reduce), initialScale = 0.9f) +
                    slideInVertically(EzerMotion.expressive(reduce)) { it / 2 },
                fadeOut(EzerMotion.quick(reduce)) + slideOutVertically(EzerMotion.quick(reduce)) { it / 3 },
                sizeTransform = null,
            )
        },
        contentAlignment = Alignment.BottomCenter, contentKey = { it?.text }, label = "notice",
    ) { notice ->
        // One that is on its way out is not read again.
        val leaving = transition.targetState != EnterExitState.Visible
        if (notice != null) Box(if (leaving) Modifier.clearAndSetSemantics {} else Modifier) { NoticePill(notice.text) }
    }
}

@Composable
fun NoticePill(text: String, modifier: Modifier = Modifier) {
    val c = EzerTheme.colors
    Row(
        modifier.widthIn(max = 420.dp).background(c.ink, EzerShapes.Card).padding(horizontal = EzerTheme.rowInset, vertical = 11.dp)
            .testTag("notice").semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.Center,
    ) { Text(tapPaths(text, c.bg), style = EzerType.Label, color = c.bg) }
}

private const val SHORT_MS = 2_500L
private const val LONG_MS = 4_500L

/** For a notice others are waiting behind. */
private const val CROWDED_MS = 1_500L

/** How long a notice waits for a closing dialog or sheet before it becomes a toast. */
private const val COVERED_MS = 400L
