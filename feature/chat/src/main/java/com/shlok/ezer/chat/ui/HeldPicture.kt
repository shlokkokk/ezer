package com.shlok.ezer.chat.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/**
 * [frame], and for a moment the one before it when it goes away. Going from an app to a web page takes a moment without a
 * picture, which would flash as an empty window. [owner] says whose screen it is: the picture of one task never stays on for another.
 */
@Composable
internal fun rememberHeldPicture(frame: Bitmap?, owner: Any?): Bitmap? {
    var held by remember(owner) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(frame, owner) {
        if (frame == null) delay(PICTURE_HOLD_MS)
        held = frame
    }
    return frame ?: held
}

/** The last picture there was, for a window that is fading out. */
@Composable
internal fun rememberLastPicture(picture: Bitmap?, owner: Any?): Bitmap? {
    val last = remember(owner) { arrayOfNulls<Bitmap>(1) }
    if (picture != null) last[0] = picture
    return last[0]
}

internal const val PICTURE_HOLD_MS = 1_200L
