package com.shlok.ezer.slack

import com.shlok.ezer.channel.ChannelKeepAliveService
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.channels

class SlackService : ChannelKeepAliveService() {
    override val channelId = SlackChannel.ID
    override val notificationId = NOTIFICATION_ID
    override val turnOffAction = ACTION_TURN_OFF
    override val title get() = S.design.slackTitle
    override val body get() = S.channels.slackNotifBody
    override val turnOff get() = S.channels.slackNotifTurnOff

    companion object {
        const val ACTION_TURN_OFF = "com.shlok.ezer.slack.TURN_OFF"
        
        internal const val NOTIFICATION_ID = 30_006
    }
}
