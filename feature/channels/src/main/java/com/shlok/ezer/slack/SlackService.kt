package com.shlok.ezer.slack

import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.feature.channels.R
import com.shlok.ezer.channel.ChannelKeepAliveService

class SlackService : ChannelKeepAliveService() {
    override val channelId = SlackChannel.ID
    override val notificationId = NOTIFICATION_ID
    override val turnOffAction = ACTION_TURN_OFF
    override val titleRes = DesignR.string.slack_title
    override val bodyRes = R.string.slack_notif_body
    override val turnOffRes = R.string.slack_notif_turn_off

    companion object {
        const val ACTION_TURN_OFF = "com.shlok.ezer.slack.TURN_OFF"
        
        internal const val NOTIFICATION_ID = 30_006
    }
}
