package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A page of an activity stops reading its data while it is not visible: `collectAsStateWithLifecycle`. */
class HiddenScreensTest {
    private val always = Regex("""\bcollectAsState\(""")

    @Test fun onlyWindowsWithoutAPageReadAllTheTime() {
        val found = RepoSources().modules.flatMap { it.mainSourceDirs }.flatMap { dir ->
            dir.walkTopDown().filter { it.extension == "kt" && always.containsMatchIn(it.readText()) }.map { it.name }
        }.toSet()
        assertTrue("no Kotlin files read", found.isNotEmpty())
        assertEquals("use collectAsStateWithLifecycle in pages", emptySet<String>(), found - ALWAYS)
        assertEquals("these no longer need to be listed", emptySet<String>(), ALWAYS - found)
    }

    private companion object {
        val ALWAYS = setOf(
            // Floating windows and the assistant panel: they have no activity whose state says whether they are visible.
            "CapsuleOverlays.kt", "CapsuleVoice.kt", "AssistantPanel.kt", "VoiceHold.kt",
            // A voice call goes on while its page is hidden.
            "VoiceCallController.kt", "VoiceCallPage.kt", "VoiceCallBar.kt",
            // The live picture of a task, also shown in a small window.
            "AgentPip.kt", "InteractiveOperationScreen.kt",
            // The home screen widget: the launcher shows it, there is no page.
            "HomeWidget.kt",
            // Cards and looks that floating windows and pages share.
            "ChatCards.kt", "DeskNeedCard.kt", "DeskTaskCard.kt", "AppearanceReader.kt", "LogoReader.kt",
        )
    }
}
