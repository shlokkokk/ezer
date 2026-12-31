package com.shlok.ezer.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutoPermissionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("auto_permissions", Context.MODE_PRIVATE)
    private val on = mutableSetOf<SystemPermission>()
    private val asked = mutableListOf<SystemPermission>()
    private var calls = false
    private var works = true

    private fun auto() = AutoPermissions(
        prefs, { it in on }, { calls || it != SystemPermission.Phone && it != SystemPermission.Contacts },
        { p -> asked += p; if (works) on += p; works },
    )

    @Test fun whatIsNeededIsTurnedOnOnce() = runTest {
        assertEquals(2, auto().run())
        assertEquals(listOf(SystemPermission.Notifications, SystemPermission.ExactAlarm), asked)
        assertEquals(0, auto().run())
        assertEquals("nothing is asked twice", 2, asked.size)
    }

    @Test fun phoneAndContactsWaitForCalls() = runTest {
        auto().run()
        calls = true
        assertEquals(2, auto().run())
        assertEquals(setOf(SystemPermission.Notifications, SystemPermission.ExactAlarm, SystemPermission.Phone, SystemPermission.Contacts), on)
    }

    @Test fun whatTheUserTurnsOffStaysOff() = runTest {
        on += SystemPermission.Notifications
        auto().run()
        on -= SystemPermission.Notifications
        asked.clear()
        assertEquals(0, auto().run())
        assertEquals(emptyList<SystemPermission>(), asked)
    }

    @Test fun aRefusalIsKept() = runTest {
        AutoPermissions.refused(context, SystemPermission.Notifications)
        auto().run()
        assertEquals(listOf(SystemPermission.ExactAlarm), asked)
    }

    @Test fun aFailureIsTriedAgainNextTime() = runTest {
        works = false
        assertEquals(0, auto().run())
        works = true
        assertEquals(2, auto().run())
    }
}
