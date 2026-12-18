package com.shlok.ezer.files.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.shlok.ezer.EnglishUi
import com.shlok.ezer.core.workspace.DeviceFileEntry
import com.shlok.ezer.core.workspace.DeviceFileImport
import com.shlok.ezer.core.workspace.DeviceFilePage
import com.shlok.ezer.core.workspace.DeviceFileSearchQuery
import com.shlok.ezer.core.workspace.DeviceFileSearchResult
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesPort
import com.shlok.ezer.task.DeviceImportRecord
import com.shlok.ezer.ui.components.EzerButton
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceFileBrowserUiTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()
    @get:Rule val compose = createComposeRule()

    private class FakeDeviceFiles : DeviceFilesPort {
        var granted = true

        override suspend fun list(path: String?, cursor: String?, limit: Int): DeviceFilePage = when (path) {
            null -> if (!granted) DeviceFilePage(emptyList()) else DeviceFilePage(
                listOf(DeviceFileEntry("Download", "/folders/docs", isDirectory = true, description = "Download")),
            )
            "/folders/docs" -> DeviceFilePage(
                listOf(
                    DeviceFileEntry("Work", "/folders/docs/Work", isDirectory = true),
                    DeviceFileEntry("notes.txt", "/folders/docs/notes.txt", isDirectory = false, size = 128, modifiedAt = 1_700_000_000_000L),
                ),
            )
            "/folders/docs/Work" -> DeviceFilePage(
                listOf(
                    DeviceFileEntry("VeryDeepFolderName", "/folders/docs/Work/VeryDeepFolderName", isDirectory = true),
                ),
            )
            "/folders/docs/Work/VeryDeepFolderName" -> DeviceFilePage(
                listOf(
                    DeviceFileEntry("report.pdf", "/folders/docs/Work/VeryDeepFolderName/report.pdf", isDirectory = false, size = 2048),
                ),
            )
            else -> DeviceFilePage(emptyList())
        }

        override suspend fun importFile(path: String, workspace: String): DeviceFileImport = DeviceFileImport("/workspace/inbox/a", 1)

        override suspend fun search(query: DeviceFileSearchQuery): DeviceFileSearchResult = DeviceFileSearchResult(
            entries = listOf(
                DeviceFileEntry("VeryDeepFolderName", "/folders/docs/Work/VeryDeepFolderName", isDirectory = true),
                DeviceFileEntry("report.pdf", "/folders/docs/Work/VeryDeepFolderName/report.pdf", isDirectory = false, size = 2048),
            ),
            visited = 4,
            truncated = true,
        )
    }

    @Test
    fun manageFromEmptyBrowserRefreshesRootsAndDropsRevokedSelections() {
        val files = FakeDeviceFiles().apply { granted = false }
        var closed = false
        compose.setContent {
            EzerTheme {
                DeviceFileBrowserDialog(
                    files = files,
                    manageFolders = { back ->
                        EzerButton("Toggle access", onClick = {
                            files.granted = !files.granted
                            back()
                        })
                    },
                    onAddSelected = {},
                    onClose = { closed = true },
                )
            }
        }
        fun toggleGrant() {
            compose.onNodeWithText("Manage folders").performClick()
            compose.onNodeWithText("Toggle access").performClick()
        }
        compose.onNodeWithText("Manage folders").performClick()
        compose.onNodeWithText("Toggle access").assertIsDisplayed()
        Espresso.pressBack()
        toggleGrant()
        assertFalse(closed)
        compose.onNodeWithText("Download").performClick()
        compose.onNodeWithText("Manage folders").assertDoesNotExist()
        compose.onNodeWithText("notes.txt").performClick()
        compose.onNodeWithText("128 B · ", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Authorized folders").performClick()
        compose.onNodeWithTag("device-browser-add").assertIsEnabled()
        toggleGrant()
        compose.onNodeWithText("Download").assertDoesNotExist()
        toggleGrant()
        compose.onNodeWithTag("device-browser-add").assertIsNotEnabled()
        compose.onNodeWithTag("device-browser-cancel").performClick()
        assertTrue(closed)
    }

    @Test
    fun breadcrumbsNavigationSelectionSearchAndHistoryWork() {
        val added = mutableListOf<List<String>>()
        var closed = false
        val records = listOf(
            DeviceImportRecord(
                id = "r1",
                conversationId = "c1",
                sourcePath = "/folders/docs/old.png",
                workspacePath = "/workspace/inbox/old.png",
                size = 512,
                importedAt = 1_700_000_000_000L,
                sourceModifiedSeconds = null,
                sourceModifiedNanos = null,
            ),
        )
        compose.setContent {
            EzerTheme {
                DeviceFileBrowserDialog(
                    files = FakeDeviceFiles(),
                    records = records,
                    onAddSelected = { added += it },
                    onClose = { closed = true },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Download").assertIsDisplayed()
        compose.onNodeWithText("Download").assertIsDisplayed()
        compose.onNodeWithTag("device-browser-add").assertIsNotEnabled()

        // Drill down 3 levels and verify the current directory name is visible in breadcrumbs
        compose.onNodeWithText("Download").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("notes.txt").performClick()
        compose.onNodeWithText("Work").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("VeryDeepFolderName").performClick()
        compose.waitForIdle()

        compose.onNode(hasText("VeryDeepFolderName") and hasAnyAncestor(hasTestTag("device-browser-breadcrumbs")))
            .assertIsDisplayed()
        compose.onNodeWithText("report.pdf").performClick()
        compose.onNodeWithText("2 KB").assertIsDisplayed()
        compose.onNodeWithTag("device-browser-add").assertIsEnabled()
        compose.onNodeWithText("Add selected (2)").assertIsDisplayed()

        // Jump back via breadcrumb to Download and test search + truncation banner
        compose.onNode(hasText("Download") and hasAnyAncestor(hasTestTag("device-browser-breadcrumbs")))
            .performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("device-browser-search").performTextInput("report")
        compose.onNodeWithTag("device-browser-search-submit").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Work/VeryDeepFolderName").assertIsDisplayed()
        compose.onNodeWithText("VeryDeepFolderName").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("Work") and hasAnyAncestor(hasTestTag("device-browser-breadcrumbs")))
            .assertIsDisplayed()
        compose.onNode(hasText("VeryDeepFolderName") and hasAnyAncestor(hasTestTag("device-browser-breadcrumbs")))
            .assertIsDisplayed()

        // Switch to history and back
        compose.onNodeWithTag("device-browser-history-toggle").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("old.png").assertIsDisplayed()
        compose.onNodeWithText("/workspace/inbox/old.png").assertDoesNotExist()
        Espresso.pressBack()
        compose.onNodeWithText("report.pdf").assertIsDisplayed()
        Espresso.pressBack()
        compose.onNodeWithText("Work/VeryDeepFolderName").assertIsDisplayed()
        Espresso.pressBack()
        compose.onNodeWithText("notes.txt").assertIsDisplayed()
        compose.onNodeWithText("Work").performClick()
        compose.onNodeWithText("VeryDeepFolderName").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("notes.txt").assertIsDisplayed()
        Espresso.pressBack()
        compose.onNodeWithText("Download").assertIsDisplayed()
        assertFalse(closed)

        // Confirm selection
        compose.onNodeWithTag("device-browser-add").performClick()
        assertEquals(
            listOf(listOf("/folders/docs/notes.txt", "/folders/docs/Work/VeryDeepFolderName/report.pdf")),
            added,
        )

        Espresso.pressBack()
        compose.waitForIdle()
        assertTrue(closed)
    }
}
