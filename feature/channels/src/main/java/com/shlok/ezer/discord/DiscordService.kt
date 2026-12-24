package com.shlok.ezer.discord

import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.feature.channels.R
import com.shlok.ezer.channel.ChannelKeepAliveService

class DiscordService : ChannelKeepAliveService() {
    override val channelId = DiscordChannel.ID
    override val notificationId = NOTIFICATION_ID
    override val turnOffAction = ACTION_TURN_OFF
    override val titleRes = DesignR.string.discord_title
    override val bodyRes = R.string.discord_notif_body
    override val turnOffRes = R.string.discord_notif_turn_off

    companion object {
        const val ACTION_TURN_OFF = "com.shlok.ezer.discord.TURN_OFF"
        
        internal const val NOTIFICATION_ID = 30_005
    }
}
