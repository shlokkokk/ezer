package com.shlok.ezer.channel

import android.content.Context
import com.shlok.ezer.contracts.AppScopeOwner
import com.shlok.ezer.core.engine.channels.ChannelOwnerPort
import com.shlok.ezer.task.OutboxOwner
import com.shlok.ezer.core.engine.channels.ChannelOwnerResult
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelPeer
import com.shlok.ezer.core.run.Delivery
import com.shlok.ezer.core.run.DeliveryState
import com.shlok.ezer.core.engine.run.Outbox
import kotlinx.coroutines.launch
import java.security.MessageDigest

object ChannelActivity {
    private const val PREFS = "channel_activity"

    fun touch(context: Context, channelId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(channelId, System.currentTimeMillis()).apply()
    }

    fun lastActive(context: Context): Map<String, Long> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
            .mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
}

fun RemoteChannels.ownerTargets(lastActive: Map<String, Long>): List<ChannelPeer> =
    all.mapIndexedNotNull { index, entry ->
        runCatching { entry.runtime.ownerDeliveryPeer() }.getOrNull()?.let { Triple(it, lastActive[entry.id] ?: Long.MIN_VALUE, index) }
    }.sortedWith(compareByDescending<Triple<ChannelPeer, Long, Int>> { it.second }.thenBy { it.third }).map { it.first }

class AndroidChannelOwnerPort internal constructor(
    private val targets: () -> List<ChannelPeer>,
    private val channelFor: (String) -> Channel?,
    private val outbox: Outbox,
    private val runKey: String,
) : ChannelOwnerPort {
    constructor(context: Context, runKey: String) : this(
        { RemoteChannels.of(context).ownerTargets(ChannelActivity.lastActive(context)) },
        RemoteChannels.of(context)::channelFor,
        OutboxOwner.of(context),
        runKey,
    )

    private val expected: List<ChannelPeer> = targets()

    override fun channels(): List<String> = expected.map { it.channelId }

    override suspend fun send(text: String, channel: String?): ChannelOwnerResult {
        val peer = if (channel == null) expected.firstOrNull() else expected.firstOrNull { it.channelId == channel }
        if (peer == null) {
            return ChannelOwnerResult(ChannelOwnerResult.Status.Unavailable,
                if (channel == null) "No messaging chat is bound to the owner; nothing was sent."
                else "The owner has no bound $channel chat; nothing was sent. Bound: ${channels().joinToString().ifEmpty { "none" }}.")
        }
        val sink = channelFor(peer.channelId)
        if (sink == null || peer !in targets()) {
            return ChannelOwnerResult(ChannelOwnerResult.Status.Unavailable,
                "The ${peer.channelId} binding changed or was paused during this run; nothing was sent.")
        }
        val id = "owner-send:$runKey:${sha256(peer.channelId + peer.threadId + text)}"
        val record = outbox.deliver(sink, peer, Delivery.Result(id, peer.threadId, text))
        return when (record.state) {
            DeliveryState.Delivered -> ChannelOwnerResult(ChannelOwnerResult.Status.Delivered, "Sent via ${peer.channelId}.")
            DeliveryState.Uncertain -> ChannelOwnerResult(ChannelOwnerResult.Status.Uncertain,
                "The message was handed to ${peer.channelId} but delivery was not confirmed; it was not resent.")
            else -> ChannelOwnerResult(ChannelOwnerResult.Status.Failed,
                "The ${peer.channelId} channel did not accept the message.")
        }
    }
}

fun pushToOwnerChannel(context: Context, key: String, text: String, preferred: ChannelPeer? = null) {
    val channels = RemoteChannels.of(context)
    val outbox = OutboxOwner.of(context)
    AppScopeOwner.of(context).launch {
        runCatching {
            val targets = channels.ownerTargets(ChannelActivity.lastActive(context))
            val peer = preferred?.let { p -> targets.firstOrNull { it.channelId == p.channelId } } ?: targets.firstOrNull()
                ?: return@launch
            val channel = channels.channelFor(peer.channelId) ?: return@launch
            outbox.deliver(channel, peer, Delivery.Notice("owner-push:$key:${peer.channelId}", peer.threadId, text))
        }
    }
}

private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
    .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(16)
