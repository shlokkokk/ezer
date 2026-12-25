package com.shlok.ezer.core.engine.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import com.shlok.ezer.core.net.ProxyAddress as OldAddress

class ProxyAddressTest {
    private fun parsed(text: String) = ProxyAddress.parse(text) ?: error("refused: $text")

    @Test fun blanksAroundTheAddressAndUpperCaseSchemesAreFine() {
        val p = parsed("  HTTP://alice:s3cret@Proxy.Example:8080/ ")
        assertEquals(listOf("http", "Proxy.Example", "8080", "alice", "s3cret"), listOf(p.scheme, p.host, "${p.port}", p.user, p.password))
    }

    @Test fun incompleteOrStrangeAddressesAreRefused() {
        listOf(
            "", "127.0.0.1:7890", "socks4://h:1", "ftp://h:21", "http://host", "http://h:", "http://h:0", "http://h:65536", "http://h:70000",
            "http://h:-1", "http://h:80/path", "http://h:80?", "http://h:80#", "http://h:80?q", "http://h :80", "http://a b@h:80", "http://:80",
            "http://u:%zz@h:80", "http://u:%4@h:80", "http://h:80\\x", "http://[::1:80", "http://a\u0000b@h:80", "http://my_proxy:80", "http://h:8\uFF10",
        ).forEach { assertNull(it, ProxyAddress.parse(it)) }
        listOf("http://h:1", "http://h:65535").forEach { assertNotNull(it, ProxyAddress.parse(it)) }
    }

    @Test fun emptyTextMeansDirectAndIsValid() {
        assertTrue(ProxyAddress.valid("") && ProxyAddress.valid("   "))
        assertFalse(ProxyAddress.valid("nonsense"))
    }

    @Test fun ipv6IsStoredWithoutAndShownWithBrackets() {
        val p = parsed("socks5h://u:p@[::1]:1080")
        assertEquals("::1", p.host)
        assertEquals("socks5h://[::1]:1080", p.display)
        assertTrue(p.socks && p.forApp)
    }

    @Test fun credentialsAreDecodedExactlyOnce() {
        assertEquals("team:alice", parsed("http://team%3Aalice:x@h:80").user)
        assertEquals("a+b+%3A", parsed("http://u:a+b%2B%253A@h:80").password)
        assertEquals("ü", parsed("http://u:%C3%BC@h:80").password)
    }

    @Test fun aRawAtSignInThePasswordAndAnInternationalHostWork() {
        val p = parsed("http://alice:p@ss@bücher.example:80")
        assertEquals("p@ss", p.password)
        assertEquals("xn--bcher-kva.example", p.host)
    }

    @Test fun aPasswordWithoutAUserCountsAsLogin() {
        assertTrue(parsed("http://:token@h:80").hasCredentials)
        assertFalse(parsed("http://h:80").hasCredentials)
    }

    @Test fun nothingThatIsShownHoldsTheLogin() {
        val p = parsed("http://alice:s3cret@h:80")
        assertEquals("http://h:80", p.display)
        assertEquals(p.display, "$p")
    }

    @Test fun anHttpsProxyIsValidButNotForTheApp() = assertFalse(parsed("https://h:443").forApp)

    @Test fun theNameOfTheProxyIsNotLookedUpEarly() =
        assertTrue((parsed("http://proxy.example:80").javaProxy().address() as InetSocketAddress).isUnresolved)

    @Test fun theSavedTextIsReadTheSameByTheOldPart() {
        listOf(
            "http://alice:p@ss@h:80", "SOCKS5://u:%25%2f%3a@[::1]:1", "http://bücher.example:80", "http://:pw@h:80", "http://u:ü^|{}@h:80", "https://h:443/",
        ).forEach { text ->
            val new = parsed(text)
            val old = OldAddress.parse(new.savedText()) ?: error("the old part refuses ${new.savedText()}")
            assertEquals(listOf(new.scheme, new.host, "${new.port}", new.user, new.password), listOf(old.scheme, old.host, "${old.port}", old.user, old.password))
        }
    }
}
