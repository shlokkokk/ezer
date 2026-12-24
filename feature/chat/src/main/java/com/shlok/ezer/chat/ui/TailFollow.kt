package com.shlok.ezer.chat.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** How far from the end still counts as being there. More than this and the reader has moved up on purpose. */
internal val TailReach = 40.dp

/** How much of the last row is below what can be seen above the message field, or null while the last row is not on screen. */
internal fun LazyListState.tailGap(): Int? {
    val layout = layoutInfo
    val tail = layout.visibleItemsInfo.lastOrNull()?.takeIf { it.index == layout.totalItemsCount - 1 } ?: return null
    return tail.offset + tail.size - (layout.viewportEndOffset - layout.afterContentPadding)
}

internal fun LazyListState.nearTail(thresholdPx: Int): Boolean = tailGap()?.let { it <= thresholdPx } == true

/** Keeps the end of an answer in view while it grows, by any amount at once. */
internal class TailStick(private val list: LazyListState) {
    /** True while this moves the list, so that is not taken for the reader's finger. */
    var moving by mutableStateOf(false)
        private set

    suspend fun hold() {
        snapshotFlow { if (list.isScrollInProgress) 0 else list.tailGap() ?: Int.MAX_VALUE }.collect { gap ->
            if (gap <= 0) return@collect
            moving = true
            try {
                if (gap == Int.MAX_VALUE) list.scrollToItem(list.layoutInfo.totalItemsCount - 1, FAR)
                else list.scrollBy(gap.toFloat())
            } catch (e: CancellationException) {
                // A finger on the list takes over. Only leaving the page or no longer following ends this.
                currentCoroutineContext().ensureActive()
            } finally {
                moving = false
            }
        }
    }
}

private const val FAR = 1_000_000
