package com.shlok.ezer.channel

import com.shlok.ezer.ui.components.PillTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelAttentionTest {
    @Test fun aRejectedKeyNeedsTheUser() {
        assertTrue(ChannelConnectionState.NeedsBinding.needsUser(setUp = true))
        assertTrue(ChannelConnectionState.Failed("switched off").needsUser(setUp = true, forGood = "switched off"))
    }

    @Test fun whatWasNeverSetUpAsksForNothing() {
        assertFalse(ChannelConnectionState.NeedsBinding.needsUser(setUp = false))
        assertEquals(PillTone.Neutral, ChannelConnectionState.NeedsBinding.tone(setUp = false))
    }

    @Test fun aLostNetworkComesBackByItself() {
        val lost = ChannelConnectionState.Failed("no route")
        assertFalse(lost.needsUser(setUp = true))
        assertEquals(PillTone.Warn, lost.tone(setUp = true))
        assertFalse(ChannelConnectionState.Off.needsUser(setUp = true))
        assertEquals(PillTone.Ok, ChannelConnectionState.Connected.tone(setUp = true))
    }
}
