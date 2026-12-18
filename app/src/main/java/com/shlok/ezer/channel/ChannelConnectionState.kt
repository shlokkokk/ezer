package com.shlok.ezer.channel

sealed interface ChannelConnectionState {
    data object Off : ChannelConnectionState
    
    data object NeedsBinding : ChannelConnectionState
    data object Connecting : ChannelConnectionState
    data object Connected : ChannelConnectionState
    data class Failed(val message: String) : ChannelConnectionState
}
