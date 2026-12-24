package com.shlok.ezer.discord

import com.shlok.ezer.channel.ChannelKeepAliveService
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.channels

class DiscordService : ChannelKeepAliveService() {
    override val channelId = DiscordChannel.ID
    override val notificationId = NOTIFICATION_ID
    override val turnOffAction = ACTION_TURN_OFF
    override val title get() = S.design.discordTitle
    override val body get() = S.channels.discordNotifBody
    override val turnOff get() = S.channels.discordNotifTurnOff

    companion object {
        const val ACTION_TURN_OFF = "com.shlok.ezer.discord.TURN_OFF"
        
        internal const val NOTIFICATION_ID = 30_005
    }
}
