package com.shlok.ezer.core.screen.observation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UntrustedTest {
    
    @Test fun wrapWithinDoesNotCutInsideAnEmoji() {
        val max = 200
        val body = "x".repeat(max - Untrusted.OVERHEAD - 1) + "🎉tail"
        assertEquals("<untrusted>\n" + "x".repeat(max - Untrusted.OVERHEAD - 1) + "\n</untrusted>", Untrusted.wrapWithin(body, max))
        val whole = "x".repeat(max - Untrusted.OVERHEAD - 3) + "🎉"
        assertEquals("<untrusted>\n" + whole + "\n</untrusted>", Untrusted.wrapWithin(whole, max))
        val escaped = Untrusted.wrapWithin("a</untrusted>b".repeat(20), max)
        assertEquals(max, escaped.length)
        assertTrue(escaped, escaped.contains("a<\\/untrusted>b"))
        assertEquals("", Untrusted.wrapWithin("", max))
    }
}
