package com.shlok.ezer.about.ui

import androidx.compose.ui.test.assertTextEquals
import com.shlok.ezer.EnglishUi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.content.ClipboardManager
import com.shlok.ezer.about.CheckStatus
import com.shlok.ezer.platform.EzerLinks
import com.shlok.ezer.about.ReleaseInfo
import com.shlok.ezer.about.UpdateState
import com.shlok.ezer.core.device.shell.BuiltinShellStatus
import com.shlok.ezer.contracts.AccessibilityState
import com.shlok.ezer.settings.Prerequisites
import com.shlok.ezer.settings.SystemStatus
import com.shlok.ezer.ui.theme.EzerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.shlok.ezer.chat.ui.ChatDrawer
import com.shlok.ezer.chat.ui.DrawerSections
import com.shlok.ezer.settings.ui.SettingsContent
import com.shlok.ezer.settings.ui.SettingsRowSummaries
import com.shlok.ezer.ui.awaitOne

@RunWith(AndroidJUnit4::class)
class AboutScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val english = EnglishUi()

    @get:Rule val compose = createComposeRule()

    private val r020 = ReleaseInfo(
        "0.2.0", "Ezer 0.2.0", "### Added\n- Attachment panel", "2026-11-05",
        "https://github.com/shlokkokk/Ezer/releases/tag/v0.2.0", "https://github.com/x/ezer-0.2.0.apk",
    )

    private class Calls {
        val urls = mutableListOf<String>()
        var checks = 0
        var licenses = 0
    }

    private val sampleDiagnostics = "Ezer diagnostics\n\n[App]\nversion: 0.1.0 (build abc1234)\n"

    private fun about(update: UpdateState = UpdateState()): Calls {
        val calls = Calls()
        compose.setContent {
            EzerTheme {
                AboutScreen(
                    versionName = "0.1.0", build = "abc1234", beta = true, update = update, issueUrl = "issue://prefilled",
                    onCheck = { calls.checks++ }, onOpenUrl = { calls.urls += it },
                    onOpenLicense = { calls.licenses++ }, onBack = {},
                    diagnostics = { sampleDiagnostics },
                )
            }
        }
        return calls
    }

    private fun scrollTo(text: String) {
        compose.awaitOne(text).performScrollTo()
        compose.waitForIdle()
    }

    @Test
    fun showsHeroRowsNoteAndFooter() {
        about()
        compose.onNodeWithText("Ezer").assertIsDisplayed()
        compose.onNodeWithText(AboutCopy.TAGLINE).assertIsDisplayed()
        compose.onNodeWithText("Version 0.1.0").assertIsDisplayed()
        compose.onNodeWithText("Beta").assertIsDisplayed()
        compose.onNodeWithText("· Build abc1234").assertIsDisplayed()
        for (t in listOf("Check for updates", "Release notes", "Send feedback", "Follow on X", "Send feedback", "Source code", "Guide", AboutCopy.DATA_NOTE, AboutCopy.AUTHOR)) {
            scrollTo(t)
            compose.onNodeWithText(t).assertIsDisplayed()
        }
        compose.onAllNodesWithText("Apache-2.0 license").assertCountEquals(0)
    }

    @Test
    fun externalRowsOpenLinks() {
        val calls = about()
        for (t in listOf("Follow on X", "Source code", "Guide")) {
            scrollTo(t)
            compose.onNodeWithText(t).performClick()
        }
        assertEquals(listOf(EzerLinks.X, EzerLinks.REPO, EzerLinks.README), calls.urls)
    }

    @Test
    fun footerOpensLicense() {
        val calls = about()
        compose.onNodeWithTag("about-license").performScrollTo().performClick()
        assertEquals(1, calls.licenses)
    }

    @Test
    fun feedbackSheetHasGitHubAndDiagnostics() {
        val calls = about()
        compose.onNodeWithText("Send feedback").performClick()
        compose.awaitOne(AboutCopy.FEEDBACK_SHEET_SUB)
        compose.onAllNodesWithTag("feedback-option").assertCountEquals(2)
        compose.onNodeWithText("Copy diagnostics").assertIsDisplayed()
        compose.onNodeWithText(AboutCopy.FEEDBACK_GITHUB).performClick()
        compose.waitForIdle()
        assertEquals(listOf("issue://prefilled"), calls.urls)
    }

    
    @Test
    fun feedbackDiagnosticsPreviewsThenCopies() {
        about()
        compose.onNodeWithText("Send feedback").performClick()
        compose.awaitOne("Copy diagnostics").performClick()
        compose.awaitOne("Contains no API keys, chat content or screen content")
        compose.waitUntil(5_000) { compose.onAllNodesWithText(sampleDiagnostics).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diagnostics-text").assertIsDisplayed()
        compose.onNodeWithTag("diagnostics-share").assertExists()
        compose.onNodeWithTag("diagnostics-copy").performClick()
        compose.waitForIdle()
        var clip: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val cm = InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(ClipboardManager::class.java)
            clip = cm.primaryClip?.getItemAt(0)?.text?.toString()
        }
        assertEquals(sampleDiagnostics, clip)
    }

    
    @Test
    fun checkRowStartsCheckWhenNoUpdate() {
        val calls = about(UpdateState(latest = r020.copy(version = "0.1.0")))
        compose.onNodeWithText(AboutCopy.UP_TO_DATE).assertIsDisplayed()
        compose.onNodeWithText("Check for updates").performClick()
        assertEquals(1, calls.checks)
        compose.onAllNodesWithTag("update-dot", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun checkingShowsSpinner() {
        about(UpdateState(status = CheckStatus.Checking))
        compose.onNodeWithTag("update-spinner").assertExists()
    }

    @Test
    fun offlineShowsReason() {
        about(UpdateState(status = CheckStatus.Failed))
        compose.onNodeWithText(AboutCopy.OFFLINE).assertIsDisplayed()
    }

    @Test
    fun updateRowOpensUpdateSheet() {
        val calls = about(UpdateState(latest = r020, update = r020, status = CheckStatus.Done))
        compose.onNodeWithText("0.2.0 available").assertIsDisplayed()
        compose.onNodeWithTag("update-dot", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Check for updates").performClick()
        compose.awaitOne("New version 0.2.0")
        compose.onNodeWithText("Current 0.1.0 Beta · released 2026-11-05").assertExists()
        compose.onNodeWithText("Later").assertExists()
        compose.onNodeWithText("Download update").assertExists()
        compose.waitForIdle()
        assertEquals(0, calls.checks)
        assertTrue(calls.urls.isEmpty())
    }

    @Test
    fun updateWithoutApkStillOpensReleasePage() {
        val r = r020.copy(apkUrl = null)
        val calls = about(UpdateState(latest = r, update = r))
        compose.onNodeWithText("Check for updates").performClick()
        compose.awaitOne("Download from GitHub").performClick()
        assertEquals(listOf(r.pageUrl), calls.urls)
    }

    
    @Test
    fun downloadedUpdateOffersInstall() {
        var installs = 0
        compose.setContent {
            EzerTheme {
                androidx.compose.foundation.layout.Column {
                    UpdateDownloadActions(com.shlok.ezer.about.ApkDownloadState(com.shlok.ezer.download.DownloadPhase.Ready),
                        false, null, {}, { installs++ }, {})
                }
            }
        }
        compose.onNodeWithText("Install update").performClick()
        compose.onAllNodesWithText("Delete download").assertCountEquals(0)
        assertEquals(1, installs)
    }

    
    @Test
    fun notDownloadedShowsSizeAndWifiHint() {
        var downloads = 0
        compose.setContent {
            EzerTheme {
                androidx.compose.foundation.layout.Column {
                    UpdateDownloadActions(com.shlok.ezer.about.ApkDownloadState(com.shlok.ezer.download.DownloadPhase.Idle),
                        false, null, { downloads++ }, {}, {}, size = 38L * 1000 * 1000, autoOnWifi = true)
                }
            }
        }
        compose.onNodeWithText("Download update · 38", substring = true).performClick()
        compose.onNodeWithText("Downloads automatically on Wi-Fi").assertExists()
        assertEquals(1, downloads)
    }

    @Test
    fun downloadingShowsProgressAndCanBeCancelled() {
        var deletes = 0
        compose.setContent {
            EzerTheme {
                androidx.compose.foundation.layout.Column {
                    UpdateDownloadActions(com.shlok.ezer.about.ApkDownloadState(com.shlok.ezer.download.DownloadPhase.Downloading, 50, 100),
                        false, null, {}, {}, { deletes++ })
                }
            }
        }
        compose.onNodeWithTag("update-progress").assertExists()
        compose.onNodeWithText("Downloading 50%").assertExists()
        compose.onNodeWithText("Delete download").performClick()
        assertEquals(1, deletes)
    }

    @Test
    fun failedDownloadCanBeRetried() {
        var retries = 0
        compose.setContent {
            EzerTheme {
                androidx.compose.foundation.layout.Column {
                    UpdateDownloadActions(com.shlok.ezer.about.ApkDownloadState(com.shlok.ezer.download.DownloadPhase.Failed),
                        false, null, { retries++ }, {}, {})
                }
            }
        }
        compose.onNodeWithText("Download again").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun changelogSheetShowsLatestNotes() {
        val calls = about(UpdateState(latest = r020))
        compose.onNodeWithText("Release notes").performClick()
        compose.awaitOne(AboutCopy.CHANGELOG_ALL)
        compose.onNodeWithText("0.2.0 · 2026-11-05").assertExists()
        compose.onNodeWithText(AboutCopy.CHANGELOG_ALL).performClick()
        compose.waitForIdle()
        assertEquals(listOf(EzerLinks.RELEASES), calls.urls)
    }

    
    @Test
    fun drawerShowsUpdateButtonWhenUpdateAvailable() {
        val calls = mutableListOf<String>()
        compose.setContent {
            EzerTheme {
                ChatDrawer(
                    Prerequisites.Check(emptyList()), DrawerSections(emptyList(), emptyList()),
                    onNew = {},
                    onSettings = { calls += "settings" }, onOpen = {},
                    onUpdate = { calls += "update" },
                )
            }
        }
        compose.onAllNodesWithTag("drawer-settings-dot", useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithTag("drawer-update").assertTextEquals("Update").performClick()
        compose.onNodeWithTag("drawer-settings").performClick()
        assertEquals(listOf("update", "settings"), calls)
    }

    @Test
    fun drawerSettingsNoDotWhenAllReady() {
        compose.setContent {
            EzerTheme {
                ChatDrawer(
                    Prerequisites.Check(emptyList()), DrawerSections(emptyList(), emptyList()),
                    onNew = {}, onSettings = {}, onOpen = {},
                )
            }
        }
        compose.onNodeWithTag("drawer-settings").assertIsDisplayed()
        compose.onAllNodesWithTag("drawer-settings-dot", useUnmergedTree = true).assertCountEquals(0)
    }

    
    @Test
    fun settingsAboutRowShowsUpdate() {
        compose.setContent {
            EzerTheme {
                SettingsContent(
                    status = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true),
                    androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {},
                    updateVersion = "0.2.0",
                    summaries = SettingsRowSummaries(aboutTrailing = { TrailingValue(AboutCopy.settingsValue("0.2.0", "0.1.0")) }),
                )
            }
        }
        scrollTo("0.2.0 available")
        compose.onNodeWithText("0.2.0 available").assertIsDisplayed()
        compose.onNodeWithTag("update-dot", useUnmergedTree = true).assertExists()
    }
}
