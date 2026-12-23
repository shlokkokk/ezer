package com.shlok.ezer.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.chat.ExchangeStatus
import com.shlok.ezer.chat.Exchange

class ViaShownTest {
    private fun desk(goal: String, via: String? = null) =
        Exchange(goal, emptyList(), ExchangeStatus.Done("good", null), live = false, deskReply = "good", via = via)

    @Test
    fun writtenOnEveryTurnThatCarriesASource() {
        val list = listOf(
            desk("book a high-speed train for me", "Claude"),
            desk("second class please", "Claude"),
            desk("", null),
            desk("add one more", "Claude"),
            desk("window seat please"),
            desk("paid", "Claude"),
            desk("check the weather while you are at it", "Today"),
        )
        assertEquals(listOf("Claude", "Claude", null, "Claude", null, "Claude", "Today"), list.indices.map { viaShown(list, it) })
    }
}
