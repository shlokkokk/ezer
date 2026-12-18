package com.shlok.ezer.backup.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.backup.BackupEntryInfo
import com.shlok.ezer.backup.BackupManifest
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupRestoredDialogTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val manifest = BackupManifest(
        appVersionName = "0.1.55", appVersionCode = 56, exportedAtEpochMs = 0,
        entries = List(3) { BackupEntryInfo("files/f$it.json", encrypted = false) },
    )

    private fun dialog(onCloseApp: () -> Unit = {}) {
        compose.setContent { EzerTheme { BackupRestoredDialog(manifest, onCloseApp) } }
        compose.onNodeWithText("Backup restored").assertIsDisplayed()
        compose.onNodeWithText("Restored 3 files.").assertIsDisplayed()
    }

    @Test
    fun backPressLeavesTheDialogInPlace() {
        dialog()
        Espresso.pressBack()
        compose.onNodeWithText("Backup restored").assertIsDisplayed()
    }

    @Test
    fun thereIsNoCancelButton() {
        dialog()
        compose.onNodeWithText("Cancel").assertDoesNotExist()
    }

    @Test
    fun closeEzerIsTheActionAndStillWorksAfterABackPress() {
        var closed = 0
        dialog(onCloseApp = { closed++ })
        Espresso.pressBack()
        compose.onNodeWithText("Close Ezer").performClick()
        compose.runOnIdle { assertEquals(1, closed) }
    }
}
