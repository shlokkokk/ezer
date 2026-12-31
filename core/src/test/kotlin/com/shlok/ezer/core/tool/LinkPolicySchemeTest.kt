package com.shlok.ezer.core.tool

import com.shlok.ezer.core.engine.tool.LinkRules
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LinkPolicySchemeTest {
    @Test fun browserInternalSchemesAreRefused() {
        for (u in listOf("data:text/html,hello", "about:blank", "blob:https://example.com/abc")) {
            assertNotNull(u, LinkRules.check(null, u, null))
        }
    }

    @Test fun ordinaryAppAndWebLinksStillPass() {
        assertNull(LinkRules.check(null, "someapp://display/playlist", null))
        assertNull(LinkRules.check(null, "https://example.com/a", "com.example.browser"))
    }

    @Test fun previouslyBlockedSchemesStayBlocked() {
        for (u in listOf("intent://x#Intent;end", "file:///sdcard/a", "content://media/1", "javascript:alert(1)")) {
            assertNotNull(u, LinkRules.check(null, u, null))
        }
    }
}
