package com.shlok.ezer.task

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StaleAttentionTest {
    @Test fun attentionNotificationWithButtonsIsStale() {
        assertTrue(TaskService.staleAttention(TaskService.CHANNEL_ATTENTION, hasActions = true))
    }

    @Test fun guardAndOtherChannelsStay() {
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_ATTENTION, hasActions = false))
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_PROGRESS, hasActions = true))
        assertFalse(TaskService.staleAttention(TaskService.CHANNEL_RESULT, hasActions = true))
        assertFalse(TaskService.staleAttention(null, hasActions = true))
    }
}
