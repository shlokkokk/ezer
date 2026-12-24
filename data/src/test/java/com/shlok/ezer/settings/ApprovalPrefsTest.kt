package com.shlok.ezer.settings

import android.content.SharedPreferences
import com.shlok.ezer.core.action.ApprovalMode
import com.shlok.ezer.platform.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ApprovalPrefsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store = MemoryPrefs()
    private val consent by lazy { File(tmp.root, "approval/autonomous") }
    private val prefs by lazy { ApprovalPrefs(store, consent) }

    @Test fun nothingSavedIsBalancedAndDamagedAsks() {
        assertEquals(ApprovalMode.Balanced, prefs.mode())
        store.edit().putString("approval_mode", "whatever").commit()
        assertEquals(ApprovalMode.Ask, prefs.mode())
        val otherType = object : SharedPreferences by store {
            override fun getString(key: String, defValue: String?): String? = throw ClassCastException("a Boolean is saved here")
        }
        assertEquals("Another type under the name", ApprovalMode.Ask, ApprovalPrefs(otherType, consent).mode())
    }

    @Test fun everyChoiceIsKept() {
        for (mode in ApprovalMode.entries - ApprovalMode.Preview) {
            prefs.setMode(mode)
            assertEquals(mode, ApprovalPrefs(store, consent).mode())
        }
    }

    /** As the setting for everything, nothing would ever be done. */
    @Test fun aPreviewIsOnlyForOneChat() {
        prefs.setMode(ApprovalMode.Preview)
        assertEquals(ApprovalMode.Ask, prefs.mode())
        assertEquals(ApprovalMode.Preview, prefs.mode(ofChat = ApprovalMode.Preview))
    }

    /** The consent stays on the phone. The setting alone, as a backup brings it, does not make Ezer ask less. */
    @Test fun aRestoredBackupNeverTurnsOnAutonomous() {
        prefs.setMode(ApprovalMode.Autonomous)
        prefs.forgetConsent()
        assertFalse(consent.exists())
        assertEquals(ApprovalMode.Balanced, prefs.mode())
        assertEquals("Nor for one chat", ApprovalMode.Balanced, prefs.mode(ofChat = ApprovalMode.Autonomous))
        assertEquals(ApprovalMode.Ask, prefs.mode(ofChat = ApprovalMode.Ask))
    }

    @Test fun aChatWinsOverTheSetting() {
        prefs.setMode(ApprovalMode.Ask)
        assertEquals(ApprovalMode.Balanced, prefs.mode(ofChat = ApprovalMode.Balanced))
        assertEquals(ApprovalMode.Ask, prefs.mode(ofChat = null))
        prefs.agree()
        assertEquals(ApprovalMode.Autonomous, prefs.mode(ofChat = ApprovalMode.Autonomous))
    }
}
