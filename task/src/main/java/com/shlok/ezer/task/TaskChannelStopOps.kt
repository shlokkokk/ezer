package com.shlok.ezer.task

import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.engine.run.Outbox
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

suspend fun replyStopped(outbox: Outbox, channel: Channel, peer: ChannelPeer, messageId: String, stopped: Int) =
    reply(outbox, channel, peer, "stopped:${peer.channelId}:$messageId",
        if (stopped > 0) S.taskEngine.channelStopReply(count = stopped) else S.taskEngine.channelStopNone)

/** Tells the owner that the question they answered had already ended. The id keeps a repeated message from getting two replies. */
suspend fun replyAskClosed(outbox: Outbox, channel: Channel, peer: ChannelPeer, messageId: String) =
    reply(outbox, channel, peer, "ask-closed:${peer.channelId}:$messageId", S.taskEngine.channelAskClosed)

suspend fun replyLate(outbox: Outbox, channel: Channel, peer: ChannelPeer, messageId: String, text: String) =
    reply(outbox, channel, peer, "late-answer:${peer.channelId}:$messageId", text)

private suspend fun reply(outbox: Outbox, channel: Channel, peer: ChannelPeer, id: String, text: String) {
    try {
        outbox.deliver(channel, peer, Delivery.Notice(id, peer.threadId, text))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}
