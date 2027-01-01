package com.shlok.ezer.core.engine.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EndlessTextTest {
    @Test fun textThatGotStuckIsCutWhereItBegan() {
        assertEquals("", EndlessText.before("-in-progress" + "-in".repeat(80) + "-"))
        assertEquals("I'll send it now.", EndlessText.before("I'll send it now. " + "send it ".repeat(40)))
        assertEquals("Sure.", EndlessText.before("Sure.\nOne moment, " + "ok ".repeat(50)))
    }

    @Test fun ordinaryTextIsLeftAlone() {
        assertNull(EndlessText.before(""))
        assertNull(EndlessText.before("No, no, no, no, no! " + "ha ".repeat(12)))
        assertNull(EndlessText.before("| a | b |\n" + "-".repeat(300)))
        assertNull(EndlessText.before("| --- ".repeat(60)))
        assertNull(EndlessText.before("0".repeat(200)))
        assertNull(EndlessText.before("x".repeat(700)))
        assertNull(EndlessText.before((1..200).joinToString("\n") { "$it. line number $it" }))
        assertNull("what came before the end is read, not the middle", EndlessText.before("-in".repeat(80) + " and now the real answer, which is quite long."))
    }
}
