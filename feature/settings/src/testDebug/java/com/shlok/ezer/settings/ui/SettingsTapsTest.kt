package com.shlok.ezer.settings.ui

import android.app.Application
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.shlok.ezer.settings.SystemPermissions
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.settings.ui.models.KeyPoolSection
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.ui.gallery.GalleryFrame
import com.shlok.ezer.ui.gallery.GalleryLook
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Rows that did nothing when tapped. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-notnight-xhdpi")
class SettingsTapsTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun aGrantedPermissionOpensTheAppPage() {
        shadowOf(app).grantPermissions(*SystemPermissions.PHONE.toTypedArray())
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                PermissionsScreen(SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true), onBack = {})
            }
        }
        compose.onNodeWithTag("perm-phone").performScrollTo().performClick()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(app).nextStartedActivity?.action)
    }

    @Test
    fun aSingleKeyCanBeChangedAndSeveralCanBeRemoved() {
        val taps = mutableListOf<String>()
        var keys by mutableStateOf(listOf("sk-first-key-0001"))
        compose.setContent {
            GalleryFrame(GalleryLook()) {
                KeyPoolSection(keys, showKeys = false, onToggleShow = {}, onRemove = { taps += it }, onAdd = {}, onReplaceOnly = { taps += "change" })
            }
        }
        compose.onNodeWithTag("remove-key-0").assertDoesNotExist()
        compose.onNodeWithTag("replace-key").performClick()
        keys = keys + "sk-second-key-0002"
        compose.onNodeWithTag("replace-key").assertDoesNotExist()
        compose.onNodeWithTag("remove-key-1").performClick()
        compose.onNodeWithTag("confirm-no").performClick()
        assertEquals(listOf("change"), taps)
        compose.onNodeWithTag("remove-key-1").performClick()
        compose.onNodeWithTag("confirm-yes").performClick()
        assertEquals(listOf("change", "sk-second-key-0002"), taps)
    }
}
