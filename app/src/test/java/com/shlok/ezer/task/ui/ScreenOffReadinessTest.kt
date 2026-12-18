package com.shlok.ezer.task.ui

import com.shlok.ezer.core.device.CredentialKind
import com.shlok.ezer.settings.DeviceAccessConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenOffReadinessTest {
    @Test
    fun switchOffMeansPhoneStepsWaitForTheUser() {
        assertEquals(PlanUnlockReadiness.Off, unlockReadiness(DeviceAccessConfig(enabled = false, kind = CredentialKind.Pin), deviceSecure = true))
        assertEquals(PlanUnlockReadiness.Off, unlockReadiness(DeviceAccessConfig(enabled = false), deviceSecure = false))
    }

    @Test
    fun theSwitchIsOnByDefault() {
        assertEquals(PlanUnlockReadiness.Ready, unlockReadiness(DeviceAccessConfig(kind = CredentialKind.Pin), deviceSecure = true))
    }

    @Test
    fun secureLockWithoutASavedCredentialNeedsSetupButASwipeLockDoesNot() {
        assertEquals(PlanUnlockReadiness.NeedsCredential, unlockReadiness(DeviceAccessConfig(), deviceSecure = true))
        assertEquals(PlanUnlockReadiness.Ready, unlockReadiness(DeviceAccessConfig(), deviceSecure = false))
    }

    @Test
    fun secureLockWithoutCredentialUnlockSupportIsUnsupportedWhateverTheSwitch() {
        val pin = CredentialKind.Pin
        assertEquals(PlanUnlockReadiness.Unsupported,
            unlockReadiness(DeviceAccessConfig(kind = pin), deviceSecure = true, credentialUnlock = false))
        assertEquals(PlanUnlockReadiness.Unsupported, unlockReadiness(DeviceAccessConfig(enabled = false), deviceSecure = true, credentialUnlock = false))
        assertEquals(PlanUnlockReadiness.Ready, unlockReadiness(DeviceAccessConfig(), deviceSecure = false, credentialUnlock = false))
    }

    @Test
    fun scheduledTasksLookAtTheLocalLatchOnly() {
        val pin = CredentialKind.Pin
        assertEquals(PlanUnlockReadiness.Blocked, unlockReadiness(DeviceAccessConfig(kind = pin, localBlocked = true), deviceSecure = true))
        assertEquals(PlanUnlockReadiness.Ready, unlockReadiness(DeviceAccessConfig(kind = pin, blocked = true), deviceSecure = true))
    }
}
