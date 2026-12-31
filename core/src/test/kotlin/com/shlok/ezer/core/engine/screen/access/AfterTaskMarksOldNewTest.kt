package com.shlok.ezer.core.engine.screen.access

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.core.screen.uistate.AfterTaskMarks as OldMarks

class AfterTaskMarksOldNewTest {
    @Test fun theLastWordOnAnAppCounts() {
        val r = Random(9)
        repeat(500) {
            val (was, now) = OldMarks() to AfterTaskMarks()
            repeat(r.nextInt(12)) {
                val app = listOf("com.a", "com.b", "com.a@10", "").random(r)
                val user = listOf(null, 0, 10).random(r)
                val keep = r.nextBoolean()
                val why = listOf("", "music").random(r)
                assertEquals(was.mark(app, user, keep, why).toString(), now.mark(app, user, keep, why).toString())
                assertEquals(was.all().map { "$it ${it.key}" }, now.all().map { "$it ${it.key}" })
                assertEquals(was.keepKeys(), now.keepKeys())
                assertEquals(was.closeKeys(), now.closeKeys())
                assertEquals(OldMarks.key(app, user), AfterTaskMarks.key(app, user))
            }
        }
    }
}
