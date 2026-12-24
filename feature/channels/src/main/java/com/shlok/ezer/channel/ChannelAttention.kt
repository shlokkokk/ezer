package com.shlok.ezer.channel

import com.shlok.ezer.ui.components.PillTone

/**
 * Only the user can bring this channel back: it was set up, and its key no longer works, or it failed with [forGood].
 * A lost network comes back by itself.
 */
fun ChannelConnectionState.needsUser(setUp: Boolean, forGood: String? = null): Boolean = setUp &&
    (this == ChannelConnectionState.NeedsBinding || this is ChannelConnectionState.Failed && message == forGood)

/** One colour for the same state on every channel. */
fun ChannelConnectionState.tone(setUp: Boolean): PillTone = when {
    needsUser(setUp) || this is ChannelConnectionState.Failed -> PillTone.Warn
    this == ChannelConnectionState.Connected -> PillTone.Ok
    this == ChannelConnectionState.Connecting -> PillTone.Accent
    else -> PillTone.Neutral
}
