package com.shlok.ezer.core.engine.tool

import com.shlok.ezer.core.engine.self.UserLinks
import com.shlok.ezer.core.self.SelfUrlPolicy
import com.shlok.ezer.core.tool.LinkPolicy
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/** Which links may be opened: every answer side by side, on written cases and on many made ones. */
class LinksOldNewTest {
    private val parts = listOf("http", "HTTPS", "ftp", ":", "//", "://", "/", "\\", "a.com", "www.", "b", ".", "@", "?", "#", ":80", "[::1]", "x=1", "package:", "com.a.b", "intent", " ", "%2e")
    private val links = Random(7).let { r -> List(20_000) { List(r.nextInt(1, 7)) { parts.random(r) }.joinToString("") } } + listOf("", "https://a.com/" + "a".repeat(2000), "https://a.com/" + "a".repeat(2050), "https://a\u0000b.com", "https://ex\u00e4mple.com/", "https://M.A.com/x")

    @Test fun `links of a task are judged the same`() {
        assertEquals(LinkPolicy.SETTINGS_ACTIONS, LinkRules.SETTINGS_ACTIONS)
        assertEquals(LinkPolicy.BLOCKED_SCHEMES, LinkRules.BLOCKED_SCHEMES)
        assertEquals(LinkPolicy.APP_DETAILS, LinkRules.APP_DETAILS)
        assertEquals(LinkPolicy.PACKAGE.pattern, LinkRules.PACKAGE.pattern)
        val actions = listOf(null, "", "x", "android.settings.X_1", "android.settings.x", LinkRules.APP_DETAILS)
        for (link in links + null) for (action in actions) for (app in listOf(null, "", "a", "com.a.b", "com.a.b ")) assertEquals("$action $link $app", LinkPolicy.check(action, link, app), LinkRules.check(action, link, app))
    }

    @Test fun `a site belongs to its app`() {
        val sites = setOf("com.a.b" to "a.com", "com.c.d" to "b.a.com", "a.com" to "com.a.b")
        for (link in links + null) for (app in listOf(null, "com.a.b", "com.c.d", "a.com")) assertEquals("$link $app", LinkPolicy.onSite(link, app, sites), LinkRules.onSite(link, app, sites))
        assertTrue(LinkRules.onSite("https://m.a.com/x", "com.a.b", sites))
        for (no in listOf("https://a.com:80/", "https://me@a.com/", "https://xa.com/", "https://a.com.evil.com/", "https://evil.com\\.a.com/", "app://a.com")) assertFalse(no, LinkRules.onSite(no, "com.a.b", sites))
    }

    @Test fun `links for the user are judged the same`() {
        for (link in links) {
            val before = SelfUrlPolicy.check(link)
            val now = UserLinks.check(link)
            // A link with a port and no host leads nowhere.
            if (now != before) assertTrue("$link: $before, now $now", before == null && now == "the URL has no domain" && WebAddress.of(link.trim())?.host.isNullOrEmpty())
            // A browser reads a backslash as a slash, so the site ends there.
            if (now == null && '\\' !in link) assertEquals(link, SelfUrlPolicy.host(link), UserLinks.host(link))
        }
        for (site in listOf("a.com", "WWW.a.com", "a.com/x", "a.com:80", "a.com:80/x", "u@a.com", "a", "a.com?x", "[::1]", "//a.com", "", " ", " https://www.A.com/x ", "https://u@a.com", "https://")) assertEquals(site, SelfUrlPolicy.hostOf(site), UserLinks.hostOf(site))
        for (none in listOf("https:a.com", "mailto:x")) assertNull(none, UserLinks.hostOf(none))
    }

    @Test fun `time counts once, in the outer part, also side by side`() = runTest {
        val clock = AtomicLong()
        fun pass(ms: Long) { clock.addAndGet(ms * 1_000_000) }
        val outer = StepTimer(clock::get)
        val inner = StepTimer(clock::get)
        assertEquals(7, StepTimer.settle { 7 })
        withContext(outer) {
            StepTimer.settle { pass(30); StepTimer.measure(StepTimer.Part.Read) { pass(30) } }
            StepTimer.typing { pass(20) }
            withContext(inner) { StepTimer.settle { pass(40) } }
            runCatching { StepTimer.measure(StepTimer.Part.Gesture) { pass(5); error("x") } }
            StepTimer.settle { coroutineScope { List(3) { async { StepTimer.measure(StepTimer.Part.Ocr) { pass(1) } } }.awaitAll() } }
        }
        assertEquals(63, outer.settleMs)
        assertEquals(listOf(63L, 20L, 0L, 0L, 0L, 5L), StepTimer.Part.entries.map(outer::ms))
        assertEquals(40, inner.settleMs)
    }
}
