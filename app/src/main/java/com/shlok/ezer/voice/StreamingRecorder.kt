package com.shlok.ezer.voice

import kotlinx.coroutines.channels.ReceiveChannel

/** A bounded stream: capture must fail rather than silently drop audio when the network stalls. */
interface StreamingRecorder : Recorder {
    val chunks: ReceiveChannel<ShortArray>
}
