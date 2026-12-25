package com.shlok.ezer.core.engine.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlHostTest {
    @Test fun theHostIsReadLikeABrowserDoes() {
        mapOf(
            "https://WWW.Example.com:8443/p" to "example.com", "https://user:pw@example.com./" to "example.com", "ftp://example.com/x" to "example.com",
            "https://my_site.example.com/" to "my_site.example.com", "https://bücher.example/" to "xn--bcher-kva.example",
            "https://example.com/?q=a b" to "example.com", "https://example.com/a|b" to "example.com",
            "https://evil.example\\@good.example/" to "evil.example", "https://good.example@evil.example/" to "evil.example",
        ).forEach { (url, host) -> assertEquals(url, host, UrlHost.of(url)) }
        assertEquals("www.example.com", UrlHost.raw("https://www.example.com"))
        listOf("example.com", "", "https://", "file:///a", "https://example.com%2fevil/", "not a url", "https://a b.com/", "javascript:alert(1)")
            .forEach { assertNull(it, UrlHost.of(it)) }
    }

    @Test fun differentOwnersAreDifferentSites() {
        listOf(
            "alice.github.io" to "bob.github.io", "github.io" to "alice.github.io", "a.com.cn" to "b.com.cn", "shop.abc.de" to "news.abc.de",
            "bucket.s3.amazonaws.com" to "other.s3.amazonaws.com", "a.s3.eu-west-1.amazonaws.com" to "b.s3.eu-west-1.amazonaws.com",
            "10.0.0.1" to "10.0.0.2", "a.cloudfront.net" to "b.cloudfront.net", "1.10.0.1" to "2.10.0.1", "example.com" to "example.org",
        ).forEach { (a, b) -> assertFalse("$a $b", UrlHost.sameSite("https://$a/", "https://$b/")) }
        assertFalse(UrlHost.sameSite("nothing", "nothing"))
    }

    @Test fun oneOwnerIsOneSite() {
        listOf(
            "www.abc.de" to "abc.de", "docs.alice.github.io" to "alice.github.io", "m.shop.example.com" to "login.example.com",
            "news.bbc.co.uk" to "www.bbc.co.uk", "a.bücher.example" to "xn--bcher-kva.example", "10.0.0.1" to "10.0.0.1:80",
        ).forEach { (a, b) -> assertTrue("$a $b", UrlHost.sameSite("https://$a/", "http://$b/")) }
    }

    @Test fun thereIsNoOwnerBehindANumberOrABareSuffix() {
        listOf("10.0.0.1", "::1", "co.uk", "com", "github.io", "a..com", "", "127.1").forEach { assertNull(it, UrlHost.registrable(it)) }
        assertEquals("bbc.co.uk", UrlHost.registrable("news.bbc.co.uk"))
    }
}
