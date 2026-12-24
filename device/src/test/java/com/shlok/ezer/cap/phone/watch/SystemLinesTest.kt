package com.shlok.ezer.cap.phone.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemLinesTest {
    @Test fun whatWasOpenedStaysOut() {
        val lines = SystemLines.clean(
            """
            --------- beginning of system
            12-24 10:00:00.100  1000  2000 I ActivityTaskManager: START u0 {act=android.intent.action.VIEW dat=https://wa.me/4917 cmp=com.app/.Main} with result code=0 displayId=0
            12-24 10:00:00.200  1000  2000 I wm_create_activity: [0,123,45,com.app/.Main,android.intent.action.VIEW,smsto:4917,https://bank.example/me,268435456]
            12-24 10:00:00.300  1000  2000 W EzerShell: exec am start --es text meet me at noon failed
            """.trimIndent(),
        )
        assertEquals(3, lines.size)
        val all = lines.joinToString("\n")
        listOf("4917", "bank.example", "meet me").forEach { assertFalse(it, it in all) }
        listOf("cmp=com.app/.Main", "displayId=0", "[0,123,45,com.app/.Main,android.intent.action.VIEW]").forEach { assertTrue(it, it in all) }
    }

    @Test fun everythingEndsInTheOrderOfTime() {
        val ezer = listOf("12-24 10:00:00.100 W/A: failed", "    at a.b.C", "12-24 10:00:00.300 I/A: later")
        val system = listOf("12-24 10:00:00.200  1 2 I wm: between")
        assertEquals(listOf(ezer[0], ezer[1], system[0], ezer[2]), SystemLines.inOrder(ezer, system))
    }

    @Test fun theCommandFitsTheHelper() = assertTrue(SystemLines.command("12-24 10:00:00.000").length < 4_000)
}
