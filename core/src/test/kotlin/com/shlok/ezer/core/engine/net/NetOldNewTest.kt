package com.shlok.ezer.core.engine.net

import com.shlok.ezer.core.net.RateLimitGovernor
import com.shlok.ezer.core.net.jsonObjectOrNull as oldObject
import com.shlok.ezer.core.net.scalar as oldScalar
import com.shlok.ezer.core.net.str as oldStr
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import kotlin.random.Random
import com.shlok.ezer.core.net.LocalHosts as OldHosts
import com.shlok.ezer.core.net.NetProxy as OldProxy
import com.shlok.ezer.core.net.ProxyAddress as OldAddress
import com.shlok.ezer.core.net.UrlHost as OldUrlHost

/** The same inputs through the part in use and this one. Only the differences that are wanted may show. */
class NetOldNewTest {
    private val random = Random(20261225)
    private fun <T> List<T>.any1(): T = this[random.nextInt(size)]

    private fun compare(what: String, inputs: Iterable<String>, wanted: (String) -> Boolean, old: (String) -> Any?, new: (String) -> Any?) {
        val problems = inputs.toSet().filterNot(wanted).mapNotNull { i ->
            val (o, n) = old(i) to new(i)
            if (o == n) null else "$what <$i>: old $o, new $n"
        }
        assertTrue("${problems.size} differences\n" + problems.take(40).joinToString("\n"), problems.isEmpty())
    }

    private val names = listOf(
        "localhost", "a.localhost", "nas", "my_nas", "nas.local", "box.lan", "x.home.arpa", "svc.internal", "local", "lan", "example.com", "www.example.com",
        "shop.example.com", "example.co.uk", "a.b.example.co.uk", "alice.github.io", "docs.alice.github.io", "github.io", "abc.de", "news.abc.de", "example.org",
        "bücher.example", "my_site.example.com", "localhost.example.com", "2001:db8::1", "::1", "fd00::1", "fe80::1", "fc12:3456::1", "::ffff:10.0.0.1",
        "::ffff:8.8.8.8", "0:0:0:0:0:0:0:1", "a.com.cn", "b.com.cn", "x.vercel.app", "1.2.3.4.5", "10.0.0.256", "",
    )

    private fun ip() = List(4) { listOf(0, 1, 10, 15, 16, 31, 32, 63, 64, 100, 127, 128, 168, 169, 172, 192, 254, 255).any1() }.joinToString(".")
    private fun dressed(host: String) = listOf(host, host.uppercase(), "$host.", " $host ", if (':' in host) "[$host]" else host).any1()

    @Test fun hostsAreJudgedTheSame() {
        val hosts = names + List(400) { dressed(names.any1()) } + List(800) { dressed(ip()) }
        // Wanted: 0.0.0.0 goes direct.
        val any = { h: String -> LocalHosts.normal(h) == "0.0.0.0" }
        compare("isLocal", hosts, { false }, OldHosts::isLocal, LocalHosts::isLocal)
        compare("isPrivateOrMesh", hosts, { false }, OldHosts::isPrivateOrMesh, LocalHosts::isPrivateOrMesh)
        compare("bypassesProxy", hosts, any, OldHosts::bypassesProxy, LocalHosts::bypassesProxy)
        compare("unencryptedRemote", hosts.map { "http://${if (':' in it && '[' !in it) "[$it]" else it}/v1" } + hosts, { false }, OldHosts::unencryptedRemote, LocalHosts::unencryptedRemote)
        assertEquals(OldHosts.BYPASS_RULES, LocalHosts.BYPASS_RULES)
        assertEquals(OldHosts.NO_PROXY, LocalHosts.NO_PROXY)
    }

    @Test fun webHostsAreReadTheSame() {
        val hosts = (names - "" + List(30) { ip() }).map { if (':' in it) "[$it]" else it }
        val urls = List(900) {
            val host = hosts.any1()
            listOf("http", "HTTPS", "https", "ftp").any1() + "://" + listOf("", "", "user@", "u:p@").any1() + host + listOf("", ":80", ":8443").any1() +
                listOf("", "/", "/a/b?x=1#y", "?q", "/%20").any1()
        } + listOf("example.com", "", "file:///a", "mailto:a@b.c", "https://", "about:blank", "intent://x#Intent;end", "https://example.com:99999/", "javascript:1")
        val mapped = { u: String -> "::ffff:" in u || "0:0:0" in u || "99999" in u || "256" in u }
        compare("of", urls, mapped, OldUrlHost::of) { UrlHost.of(it) }
        compare("raw", urls, mapped, OldUrlHost::raw) { UrlHost.raw(it) }
        // Wanted: no site for an IPv6 number, and the ASCII form for international names.
        compare("registrable", names + List(100) { ip() }, { "::ffff:" in it || it == "bücher.example" }, OldUrlHost::registrable, UrlHost::registrable)
        val pairs = List(1_500) { urls.any1() to urls.any1() }
        compare("sameSite", pairs.map { "${it.first} ${it.second}" }.filterNot(mapped), { false },
            { OldUrlHost.sameSite(it.substringBefore(' '), it.substringAfter(' ')) }, { UrlHost.sameSite(it.substringBefore(' '), it.substringAfter(' ')) })
    }

    @Test fun proxyTextsAreReadTheSame() {
        val texts = List(3_000) {
            listOf("", "", " ").any1() + listOf("http", "HTTP", "https", "socks5", "Socks5h", "socks4", "ftp", "").any1() + listOf("://", "://", "://", ":", "").any1() +
                listOf("", "", "u@", "u:p@", "u:@", "team%3Aa:p%2B+@", "u:a:b@", ":@", "@", "u:%zz@", "u:%@", "ü:ß@", "u:%FF@").any1() +
                listOf("h", "Proxy.Example.com", "10.0.0.2", "[::1]", "[fe80::1%25wlan0]", "::1", "h.", "a-b", "-a", "a..b", "1.2.3", "127.1", "", "[::zz]", "my_proxy", "a.1b").any1() +
                listOf(":80", ":1", ":65535", ":0", ":65536", ":-1", ":", "", ":8a", ":+80", ":0080").any1() + listOf("", "", "/", "/x", "?", "#", "/?", " x").any1()
        }
        compare("parse", texts, { false }, { t -> OldAddress.parse(t)?.let { listOf(it.scheme, it.host, it.port, it.user, it.password, it.display, it.socks, it.forApp, it.hasCredentials) } },
            { t -> ProxyAddress.parse(t)?.let { listOf(it.scheme, it.host, it.port, it.user, it.password, it.display, it.socks, it.forApp, it.hasCredentials) } })
        compare("valid", texts + listOf("", "  "), { false }, OldAddress::valid, ProxyAddress::valid)
    }

    @Test fun theWayOfARequestIsTheSame() {
        for (setting in listOf("", "http://u:p@10.0.0.2:80", "socks5://h:1", "https://h:1")) {
            val old = OldProxy { setting }
            val new = NetProxy { setting }
            val hosts = (names - "" - "bücher.example" + List(200) { ip() }).filterNot { it == "0.0.0.0" }
            compare("select for $setting", hosts.map { "http://${if (':' in it) "[$it]" else it}/" }, { '_' in it && "nas" !in it || "1.2.3.4.5" in it || "10.0.0.256" in it },
                // Wanted: hosts Java cannot read take the proxy too.
                { old.selector.select(URI(it)) }, { new.selector.select(URI(it)) })
            compare("proxyFor", hosts, { false }, { old.proxyFor(it)?.display }, { new.proxyFor(it)?.display })
        }
    }

    @Test fun troubleIsNamedTheSame() {
        val texts = listOf("Failed to authenticate with proxy", "SOCKS : authentication failed", "for CONNECT: 502", "Malformed reply from SOCKS server", "timeout",
            "connect timed out", "failed to connect", "x", "", "unexpected end of stream")
        val errors = texts.flatMap { listOf(IOException(it), ConnectException(it), UnknownHostException(it), SocketTimeoutException(it)) }
        val deep = List(10) { depth -> (0 until depth).fold(ConnectException("x") as IOException) { e, _ -> IOException("outer", e) } }
        for (e in errors + deep + IOException()) assertEquals("$e", OldProxy.classify(e), NetProxy.classify(e))
    }

    /** The one difference: a service that asks for a long wait gets a minute, it was half a minute. */
    @Test fun cooldownsAreTheSameWhenNothingOverlaps() = runBlocking {
        var now = 0L
        try {
            RateLimitGovernor.reset { now }
            val new = RateLimits { now }
            repeat(2_000) {
                val key = "k${random.nextInt(3)}"
                var longer = 0L
                when (random.nextInt(3)) {
                    0 -> { RateLimitGovernor.reportSuccess(key); new.reportSuccess(key) }
                    else -> {
                        val time = listOf(null, null, null, 0L, 500L, 7_000L, 90_000L).any1()
                        if (time == 90_000L) longer = 30_000L
                        assertEquals(RateLimitGovernor.reportRateLimited(key, time) + longer, new.reportRateLimited(key, time))
                    }
                }
                now += random.nextInt(500)
                assertEquals(RateLimitGovernor.remainingMs(key) + longer, new.remainingMs(key))
                now += 60_000
            }
        } finally {
            RateLimitGovernor.reset()
        }
    }

    @Test fun jsonIsReadTheSame() {
        val values = listOf("\"a\"", "\"\"", "1", "-2.50", "true", "null", "{}", "[1]", "\"1\"")
        for (text in values.map { "{\"k\":$it}" } + values + listOf("", "{", "{\"k\":}", "x")) {
            val old = Json.oldObject(text)
            val new = Json.jsonObjectOrNull(text)
            assertEquals(text, old, new)
            for (key in listOf("k", "none")) {
                assertEquals(old?.oldStr(key), new?.str(key))
                assertEquals(old?.oldScalar(key), new?.scalar(key))
            }
        }
    }
}
