package com.shlok.ezer.contracts

import android.content.Context
import com.shlok.ezer.core.cap.channel.ChannelOwnerPort
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelPeer

interface ChannelTaskAccess {
    fun firstOwnerTarget(): ChannelPeer?
    fun unlockCheck(channelId: String): ((ChannelPeer) -> Boolean)?
    fun isOwnerSender(peer: ChannelPeer): Boolean
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean
    fun channelFor(channelId: String): Channel?
    fun ownerPort(runKey: String): ChannelOwnerPort?
    fun pushToOwnerChannel(context: Context, key: String, text: String, peer: ChannelPeer?)

    interface Owner {
        val channelTaskAccess: ChannelTaskAccess
    }
}
