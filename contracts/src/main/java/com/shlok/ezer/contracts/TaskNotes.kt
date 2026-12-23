package com.shlok.ezer.contracts

import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.RunProvenance

enum class SteerState { Pending, Received, Joined, Next, Cancelled, Withdrawn }

val SteerState.unconsumed: Boolean get() = this == SteerState.Pending || this == SteerState.Received

data class SteerNote(
    val id: String,
    val text: String,
    val state: SteerState,
    val interrupted: String? = null,
    val finished: String? = null,
    val remote: Boolean = false,
)

enum class QueuedSource { Explicit, Fallback }

data class QueuedFollowUp(
    val id: String,
    val conversationId: String,
    val text: String,
    val createdAt: Long = 0L,
    val source: QueuedSource = QueuedSource.Explicit,
    val claimed: Boolean = false,
    val provenance: RunProvenance = RunProvenance(),
    val channelPeer: ChannelPeer? = null,
    val channelMessageId: String? = null,
)
