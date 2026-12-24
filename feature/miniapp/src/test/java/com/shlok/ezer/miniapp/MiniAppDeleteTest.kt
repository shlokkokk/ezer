package com.shlok.ezer.miniapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniAppDeleteTest {
    @Test fun stepsRunInOrder() {
        val done = mutableListOf<String>()
        val err = MiniApps.deleteSteps({ done += "feeds" }, { done += "shortcut" }, { done += "capsule" }, { done += "store" })
        assertEquals(listOf("feeds", "shortcut", "capsule", "store"), done)
        assertNull(err)
    }

    @Test fun feedsThatCannotBeRemovedStopTheDelete() {
        val done = mutableListOf<String>()
        val thrown = runCatching {
            MiniApps.deleteSteps({ error("triggers file locked") }, { done += "shortcut" }, { done += "capsule" }, { done += "store" })
        }.exceptionOrNull()
        assertEquals("triggers file locked", thrown?.message)
        assertEquals(emptyList<String>(), done)
    }

    @Test fun capsuleFailureStillDeletes() {
        val done = mutableListOf<String>()
        val err = MiniApps.deleteSteps({ done += "feeds" }, { done += "shortcut" }, { error("prefs") }, { done += "store" })
        assertEquals(listOf("feeds", "shortcut", "store"), done)
        assertTrue(err is IllegalStateException)
    }
}
