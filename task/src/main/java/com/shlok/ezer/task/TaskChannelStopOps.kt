package com.shlok.ezer.task

import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.Outbox
import kotlinx.coroutines.CancellationException
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.taskEngine

internal fun TaskService.stopChannelThread(channelId: String, threadId: String) {
    for (run in center.runs()) {
        val peer = run.channelPeer ?: continue
        if (peer.channelId != channelId || peer.threadId != threadId) continue
        if (center.cancelIfQueued(run)) cancelQueued(run) else run.cancel()
    }
    for (item in center.followUps.pendingFor(threadId)) {
        if (item.channelPeer?.channelId == channelId) center.followUps.cancel(item.id)
    }
}

internal fun ChannelPeer?.sameThread(peer: ChannelPeer) =
    this != null && channelId == peer.channelId && threadId == peer.threadId

suspend fun replyStopped(outbox: Outbox, channel: Channel, peer: ChannelPeer, messageId: String, stopped: Int) {
    val text = if (stopped > 0) S.taskEngine.channelStopReply(count = stopped) else S.taskEngine.channelStopNone
    try {
        outbox.deliver(channel, peer, Delivery.Notice("stopped:${peer.channelId}:$messageId", peer.threadId, text))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}
