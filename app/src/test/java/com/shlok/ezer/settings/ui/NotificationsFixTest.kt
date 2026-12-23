package com.shlok.ezer.settings.ui

import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.settings.SystemStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationsFixTest {
    private val ok = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    @Test fun offAsksForPermission() =
        assertEquals(Fix.AllowNotifications, notificationsFix(ok.copy(notificationsAllowed = false, attentionLowered = true)))

    @Test fun loweredChannelOpensThatChannel() {
        assertEquals(Fix.OpenAttentionChannel, notificationsFix(ok.copy(attentionLowered = true, resultLowered = true)))
        assertEquals(Fix.OpenResultChannel, notificationsFix(ok.copy(resultLowered = true)))
    }

    @Test fun normalOpensSystemNotificationSettings() = assertEquals(Fix.AllowNotifications, notificationsFix(ok))
}
