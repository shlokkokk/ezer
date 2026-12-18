package com.shlok.ezer.files.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.cap.phone.PhoneServices
import com.shlok.ezer.core.cap.sandbox.FolderFiles
import com.shlok.ezer.settings.DeviceDirectoryStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceDirectoriesScreenUiTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val compose = createComposeRule()

    @Test
    fun downloadSwitchAndDescriptionSaveClearPersistAcrossStoreInstances() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("device-directories-ui-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            val store = DeviceDirectoryStore(prefs)
            compose.setContent { DeviceDirectoriesScreen(store, PhoneServices.of(context).hub, onBack = {}) }
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText("Add folder") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
            }
            val downloadLabel = "Read files in Download"
            assertFalse(DeviceDirectoryStore(prefs).download().enabled)
            compose.onNodeWithContentDescription(downloadLabel).performClick()
            compose.waitUntil(10_000) { DeviceDirectoryStore(prefs).download().enabled && compose.onAllNodesWithText("Folder description").fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithText("Folder description").assertIsDisplayed().performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasSetTextAction()).performTextReplacement("Saved documents")
            compose.onNodeWithText("Save").performClick()
            compose.waitUntil(10_000) { DeviceDirectoryStore(prefs).description(FolderFiles.DOWNLOAD) == "Saved documents" }
            compose.waitForIdle()

            compose.onNodeWithText("Folder description").performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasSetTextAction()).performTextReplacement("")
            compose.onNodeWithText("Save").performClick()
            compose.waitUntil(10_000) { DeviceDirectoryStore(prefs).description(FolderFiles.DOWNLOAD).isEmpty() }
            compose.waitForIdle()

            compose.onNodeWithContentDescription(downloadLabel).performClick()
            compose.waitUntil(10_000) { !DeviceDirectoryStore(prefs).download().enabled }
            assertTrue(DeviceDirectoryStore(prefs).download().revision > 0)
            assertFalse(DeviceDirectoryStore(prefs).download().enabled)
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
