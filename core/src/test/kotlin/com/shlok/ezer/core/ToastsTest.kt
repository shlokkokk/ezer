package com.shlok.ezer.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pages tell the user something short with `showNotice`. Only code that may run without a page shows a system toast. */
class ToastsTest {
    @Test fun pagesDoNotShowToasts() {
        val found = RepoSources().modules.flatMap { it.mainSourceDirs }.flatMap { dir ->
            dir.walkTopDown().filter { it.extension == "kt" && "Toast.makeText(" in it.readText() }.map { it.name }
        }.toSet()
        assertEquals("use showNotice in pages", emptySet<String>(), found - WITHOUT_A_PAGE)
        assertEquals("these no longer need to be listed", emptySet<String>(), WITHOUT_A_PAGE - found)
    }

    private companion object {
        val WITHOUT_A_PAGE = setOf(
            // Falls back to a toast itself.
            "Notices.kt",
            // Floating windows, the assistant panel and the Quick Settings tile.
            "CapsuleController.kt", "CapsuleInputOps.kt", "CapsuleTileService.kt", "RegionCapture.kt", "AssistantSession.kt",
            // Tasks, notifications and files opened from anywhere.
            "ChatAssembly.kt", "UserScreenSend.kt", "TaskLaunchOps.kt", "TaskNotifications.kt", "FileViewer.kt",
        )
    }
}
