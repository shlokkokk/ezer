package com.shlok.ezer.channel

import android.app.Service
import android.content.Context
import android.content.Intent
import com.shlok.ezer.core.run.Channel
import com.shlok.ezer.core.run.ChannelPeer

interface ChannelRuntime {
    val channel: Channel
    
    val titleRes: Int
    
    val service: Class<out Service>
    
    val remoteUnlock: Boolean get() = false
    
    fun canUnlock(peer: ChannelPeer): Boolean = false
    
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean = peer.group == null
    
    fun isOwnerSender(peer: ChannelPeer): Boolean = peer.group == null
    
    fun ensureRunning()
    
    fun sync(): Boolean
    
    fun setEnabled(enabled: Boolean)
    
    fun stop()
    
    fun ownerDeliveryPeer(): ChannelPeer? = null
}

class RemoteChannel(val id: String, runtime: () -> ChannelRuntime) {
    val runtime: ChannelRuntime by lazy(runtime)
}

class RemoteChannels(val all: List<RemoteChannel>) {
    private fun find(id: String) = all.firstOrNull { it.id == id }

    fun channelFor(id: String): Channel? = find(id)?.runtime?.channel

    fun runtimeFor(id: String): ChannelRuntime? = find(id)?.runtime

    
    fun unlockCheck(channelId: String): ((ChannelPeer) -> Boolean)? =
        find(channelId)?.runtime?.takeIf { it.remoteUnlock }?.let { runtime -> runtime::canUnlock }

    
    fun ensureRunning() = all.forEach { runCatching { it.runtime.ensureRunning() } }

    
    fun stopAll(stopService: (Class<out Service>) -> Unit) = all.forEach {
        runCatching { it.runtime.stop() }
        runCatching { stopService(it.runtime.service) }
    }

    interface Owner {
        val channels: RemoteChannels
    }

    companion object {
        fun of(context: android.content.Context): RemoteChannels = (context.applicationContext as? Owner)?.channels
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement RemoteChannels.Owner")
    }
}

fun Context.startChannelService(service: Class<out Service>, onFailure: (Throwable) -> Unit) {
    runCatching { startForegroundService(Intent(this, service)) }
        .onSuccess { if (it == null) onFailure(IllegalStateException("startForegroundService returned null")) }
        .onFailure(onFailure)
}
