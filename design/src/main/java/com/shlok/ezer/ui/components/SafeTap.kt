package com.shlok.ezer.ui.components

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** How long a button that allows something has to be on screen before a tap counts. */
const val SAFE_TAP_MS = 300L

/**
 * For buttons that allow something. The question can appear under a finger that was about to tap something else, so a tap
 * that comes right after [question] appeared does nothing. The button does not look disabled, since nobody can react that fast.
 */
@Composable
fun rememberSafeTap(question: Any?, now: () -> Long = SystemClock::uptimeMillis, onTap: () -> Unit): () -> Unit {
    val since = remember(question) { now() }
    return { if (now() - since >= SAFE_TAP_MS) onTap() }
}
