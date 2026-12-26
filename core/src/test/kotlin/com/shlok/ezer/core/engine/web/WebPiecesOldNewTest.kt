package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.screen.uistate.ScreenFacts
import com.shlok.ezer.core.screen.uistate.WebInfo
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.PlacePace
import java.net.InetAddress
import kotlin.random.Random
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.core.cap.web.CapturedResponse as OldResponse
import com.shlok.ezer.core.cap.web.DeclaredTime as OldTime
import com.shlok.ezer.core.cap.web.DialogReply as OldReply
import com.shlok.ezer.core.cap.web.DownloadAddressPolicy as OldAddresses
import com.shlok.ezer.core.cap.web.ElementFusion as OldFusion
import com.shlok.ezer.core.cap.web.NetworkLedger as OldLedger
import com.shlok.ezer.core.cap.web.PageDialogs as OldDialogs
import com.shlok.ezer.core.cap.web.PageDigest as OldDigest
import com.shlok.ezer.core.cap.web.PagePacing as OldPacing
import com.shlok.ezer.core.cap.web.PageRead as OldRead
import com.shlok.ezer.core.cap.web.PageScriptProtocol as OldPageScript
import com.shlok.ezer.core.cap.web.PageTree as OldTree
import com.shlok.ezer.core.cap.web.ReadScriptProtocol as OldReadScript
import com.shlok.ezer.core.cap.web.SelectorPolicy as OldSelectors
import com.shlok.ezer.core.cap.web.SettlePolicy as OldSettle
import com.shlok.ezer.core.cap.web.TabChanges as OldTabs
import com.shlok.ezer.core.cap.web.TabInfo as OldTab
import com.shlok.ezer.core.cap.web.WebBarrier as OldBarrier
import com.shlok.ezer.core.cap.web.WebFacts as OldFacts
import com.shlok.ezer.core.cap.web.WebUrlPolicy as OldUrls
import com.shlok.ezer.core.cap.web.segment as oldSegment

/** The pieces the browser tools stand on, asked the same things as the ones they replace. */
class WebPiecesOldNewTest {
    private fun told(f: () -> Any?): String = try { f().toString() } catch (e: Exception) { "threw ${e.javaClass.simpleName}" }

    private fun same(asked: Any?, old: () -> Any?, new: () -> Any?) = assertEquals(asked.toString(), told(old), told(new))

    /** The same, or different in the way [meant] says. */
    private fun same(asked: Any?, old: () -> Any?, new: () -> Any?, meant: (String, String) -> Boolean) {
        val a = told(old); val b = told(new)
        if (a != b && !meant(a, b)) assertEquals(asked.toString(), a, b)
    }

    private fun <T> Random.of(all: List<T>): T = all[nextInt(all.size)]
    private fun Random.words(all: List<String>, most: Int, by: String = " ") = (0 until nextInt(most + 1)).joinToString(by) { of(all) }

    @Test fun links() {
        val fixed = listOf("", " ", "https://a.com", "HTTP://A.com/x", "https://", "https:///x", "http:a", "file:///a", "content://x/y", "about:blank", "javascript:alert(1)", "data:text/html,x", "blob:https://a.com/1",
            "intent://pay#Intent;scheme=upi;package=com.a.b;S.browser_fallback_url=https%3A%2F%2Fa.com%2Fx;end", "intent:#Intent;package=com.a;end", "intent://x#Intent;S.browser_fallback_url=javascript:1;end", "intent://x#Intent;S.browser_fallback_url=;end",
            "market://details?id=com.a.b", "market://details?id=com.a.b&x=1", "https://play.google.com/store/apps/details?id=com.a.b", "http://play.google.com/store/apps/details?hl=en&id=com.a", "https://play.google.com/store", "https://play.google.com/store/search?q=x",
            "mailto:a@b.com", "tel:123", "upi://pay?pa=x", "ftp://h/x", "ws://h/x", "chrome://x", "view-source:https://a.com", "android-app://com.a/https/a.com", "a.com", "//a.com", "https://a.com:99999/", "https://a b.com", "https://u:p@a.com/", "https://[::1]/", "https://a_b.com/x",
            "https://münchen.de", "https://xn--mnchen-3ya.de", " https://a.com ", "https://a.com\n", "HTTPS://WWW.A.CO.UK/", "https://a.com.", "https://a.com?x", "https://a.com#x", "https:/a.com", "https:\\\\a.com", "zoomus://z", "tel:", "x", ":", "1a://x", "a+b://x", "https://127.0.0.1", "https://localhost:3000/a", "https://www.a.com%2fb")
        val r = Random(1)
        val schemes = listOf("https://", "http://", "HTTPS://", "intent://", "intent:", "market://", "ftp://", "app://", "file://", "content://", "data:", "about:", "tel:", "mailto:", "upi://", "", "ws://", "javascript:")
        val hosts = listOf("a.com", "www.b.co.uk", "m.shop.example.com", "play.google.com", "market.android.com", "apps.apple.com", "itunes.apple.com", "details", "u:p@a.com", "1.2.3.4", "é.com", "", "A.COM", "a.com.")
        val rest = listOf("", "/", "/x y", "/store/apps/details", "/details", ":443/", ":80", ":8080/x", "?id=com.a.b", "/store/apps/details?id=com.a", "/store/apps/details?x=1&id=com.a_b.c&y", "/details?id=com.a%2Eb", "?id=", "?id=notapackage", "#Intent;package=com.x.y;end", "#Intent;scheme=x;package=com.x.y;S.browser_fallback_url=https%3A%2F%2Fc.com%2F;end",
            "#Intent;S.browser_fallback_url=market%3A%2F%2Fx;end", "#Intent;package=bad name;end", "/#x", "?x=%zz")
        for (u in fixed + List(8_000) { r.of(listOf("", "", " ")) + r.of(schemes) + r.of(hosts) + r.of(rest) }) {
            // The old ones gave up on an address that a browser reads without trouble. They are asked for it the way it should have been written.
            val well = tidy(u); fun <T> asWell(v: T) = v?.toString()?.let(::tidy)
            val v = r.of(fixed)
            same("nav $u", { OldUrls.checkNavigable(well) }, { asWell(WebUrlPolicy.checkNavigable(u)) }, ::impossible)
            same("ext $u", { OldUrls.external(well) }) { asWell(WebUrlPolicy.external(u)) }
            same("fall $u", { OldUrls.external(well)?.let(OldUrls::fallbackUrl) }) { WebUrlPolicy.external(u)?.let(WebUrlPolicy::fallbackUrl) }
            same("host $u", { OldUrls.host(well) }, { WebUrlPolicy.host(u) }) { _, new -> new == "null" && impossibleHost(u) }
            // A name without a dot can only be a machine in this network.
            same("dl $u", { OldAddresses.refusal(well) }, { DownloadAddressPolicy.refusal(u) }) { old, new -> impossible(old, new) || old == "null" && new == "details is a local or private network address" }
            same("site $u $v", { OldUrls.sameSite(well, v) }, { WebUrlPolicy.sameSite(u, v) }) { _, new -> new == "false" && (impossibleHost(u) || impossibleHost(v)) }
            // Only web addresses have an origin.
            same("origin $u $v", { OldUrls.sameOrigin(well, v) }, { WebUrlPolicy.sameOrigin(u, v) }) { _, new -> new == "false" && !u.trim().startsWith("http", ignoreCase = true) }
        }
        for (h in listOf("a.com", "www.a.co.uk", "b.a.com.cn", "a", "", "1.2.3.4", "a.github.io", "x.y.gov.in", "co.uk", "::1", "localhost", "x.blogspot.com")) same("reg $h", { OldUrls.registrable(h) }) { WebUrlPolicy.registrable(h) }
    }

    private fun tidy(url: String) = url.replace("/x y", "/x%20y").replace("bad name", "bad%20name").replace("%zz", "%25zz")

    /** No server can have a port or a name like that. */
    private fun impossibleHost(url: String) = ":99999" in url || "%2f" in url
    private fun impossible(old: String, new: String) = (old == "null" || old == "not a web address") && new == "the URL has no domain"

    @Test fun addresses() {
        val hosts = listOf("localhost", "LOCALHOST", "a.local", "printer", "10.0.0.1", "10.1", "0x7f000001", "2130706433", "017700000001", "127.1", "192.168.1.1", "192.169.1.1", "172.16.0.1", "172.32.0.1", "169.254.1.1", "100.64.0.1", "100.128.0.1", "198.18.0.1", "198.20.0.1", "8.8.8.8", "0.0.0.0",
            "255.255.255.255", "224.0.0.1", "[::1]", "[fe80::1]", "[fc00::1]", "[2001:db8::1]", "[2606:4700::1]", "[::ffff:10.0.0.1]", "[::ffff:8.8.8.8]", "[64:ff9b::a00:1]", "[2002:a00:1::]", "a.internal", "a.lan", "a.home", "a.home.arpa", "a.localhost", "localhost.", "a.com", "192.0.2.1", "192.0.0.1", "203.0.113.5", "240.0.0.1", "192.88.99.1", "1.2.3", "1.2.3.4.5", "999.1.1.1")
        for (h in hosts) {
            same("url $h", { OldAddresses.refusal("https://$h/x") }, { DownloadAddressPolicy.refusal("https://$h/x") }, { old, new -> old == "null" && h in ALSO_LOCAL && new.endsWith("local or private network address") || h == "localhost." })
            val bare = h.trim('[', ']')
            same("host $bare", { OldAddresses.blockedHost(bare) }, { DownloadAddressPolicy.blockedHost(bare) }) { old, _ -> old == "false" && h in ALSO_LOCAL }
        }
        val r = Random(2)
        for (i in 0 until 20_000) {
            val bytes = if (r.nextBoolean()) ByteArray(4) { r.nextInt().toByte() }.also { if (r.nextBoolean()) it[0] = r.of(listOf(10, 100, 127, 169, 172, 192, 198, 0, 224, 203)).toByte() } else ByteArray(16) { if (r.nextInt(3) == 0) r.nextInt().toByte() else 0 }.also { if (r.nextBoolean()) it[0] = r.of(listOf(0xfe, 0xfc, 0xfd, 0xff, 0x20, 0x26)).toByte() }
            val a = InetAddress.getByAddress(bytes)
            // Never looser. Stricter for ways to write a local address inside another one.
            same("ip ${a.hostAddress}", { OldAddresses.blockedAddress(a) }, { DownloadAddressPolicy.blockedAddress(a) }) { old, _ -> old == "false" && bytes.size == 16 }
        }
    }

    @Test fun selectors() {
        val r = Random(3)
        val parts = listOf("input", "[", "]", "value", "VALUE", "=", "^=", "*=", "'a'", "\"", "'", "\\", "\\76 ", "\\000076", "alue", "href", "a", " ", "/*", "*/", ":not(", ":has(", ")", "i", "data-value", "|", "*|value", "xlink:", ",", "#x", ".value", "\n", "aria-valuenow", "defaultValue")
        for (s in listOf("input[value^='a']", "[ value ]", "[va\\6cue]", "a[href='x']", "a[href*=token]", "[data-value=1]", "[*|value]", "[title='[value]']", "[title=\"a]value\"]", "/* [value] */ a", "[/**/value]") + List(20_000) { r.words(parts, 7, "") })
            same(s, { OldSelectors.selectsByValue(s) }, { SelectorPolicy.selectsByValue(s) }) { old, _ -> old == "false" }
    }

    @Test fun settling() {
        for (seed in 0 until 400) for (stable in listOf(false, true)) {
            val sides = listOf(false, true).map { new ->
                var line = ""
                runTest {
                    val r = Random(seed)
                    val quietAt = r.nextLong(0, 9_000); val busyUntil = r.nextLong(0, 9_000); val sizes = List(40) { r.of(listOf(0, 0, 5, 5, 5, 6)) to r.of(listOf(0, 1, 1, 1)) }.let { l -> if (r.nextBoolean()) l.sortedBy { it.first } else l }
                    val gone = if (r.nextInt(4) == 0) r.nextInt(6) else 99
                    var n = 0
                    val now = { currentTime }
                    val quiet: suspend (Long) -> Boolean = { cap -> val left = (quietAt - currentTime).coerceAtLeast(0) + 500; kotlinx.coroutines.delay(minOf(left, cap)); left <= cap }
                    val busy = { currentTime < busyUntil }
                    val sample: suspend () -> Pair<Int, Int>? = { if (n >= gone) null else sizes[minOf(n++, 39)] }
                    val cap = r.of(listOf(1_000L, 5_000L, 8_000L)); val a = r.nextInt(1, 4); val b = r.nextInt(1, 6)
                    val ok = when {
                        stable && new -> SettlePolicy.contentStable(now, sample, 300, a, b, cap)
                        stable -> OldSettle.contentStable(now, sample, 300, a, b, cap)
                        new -> SettlePolicy.settle(now, quiet, busy, minOf(cap, 3_000), cap, 100)
                        else -> OldSettle.settle(now, quiet, busy, minOf(cap, 3_000), cap, 100)
                    }
                    line = "$ok at ${minOf(currentTime, cap)} (quiet $quietAt busy $busyUntil cap $cap gone $gone $a $b $n)"
                }
                line
            }
            // At the cap the old one said it had settled although the page was still busy.
            same("$stable $seed", { sides[0] }, { sides[1] }) { old, new -> new == old.replaceFirst("true", "false") && Regex("at (\\d+) .* cap \\1 ").containsMatchIn(new) }
        }
    }

    @Test fun dialogs() {
        for (seed in 0 until 500) {
            fun run(new: Boolean): String {
                val r = Random(seed); val log = ArrayList<String>(); val old = OldDialogs(); val now = PageDialogs()
                repeat(8) { i ->
                    when (r.nextInt(4)) {
                        0, 1 -> { val d = PageDialog(r.of(listOf("alert", "confirm", "prompt", "beforeunload")), "m$i", if (r.nextBoolean()) "d" else null)
                            if (new) now.open(d, object : DialogReply { override fun accept(text: String?) { log += "$i yes $text" }; override fun dismiss() { log += "$i no" } })
                            else old.open(d, object : OldReply { override fun accept(text: String?) { log += "$i yes $text" }; override fun dismiss() { log += "$i no" } }) }
                        2 -> { val yes = r.nextBoolean(); val t = r.of(listOf(null, "", "x")); log += (if (new) now.answer(yes, t) else old.answer(yes, t)).toString() }
                        else -> if (new) now.close() else old.close()
                    }
                    log += "now ${if (new) now.current else old.current}"
                }
                return log.toString()
            }
            same(seed, { run(false) }) { run(true) }
        }
    }

    @Test fun tabs() {
        val r = Random(5)
        repeat(4_000) {
            val ids = listOf("t1", "t2", "t3", "t4", "5", "x")
            fun list() = ids.filter { r.nextBoolean() }.let { l -> val c = r.nextInt(l.size + 1); l.mapIndexed { i, id -> listOf(id, r.of(listOf("https://a.com/$id", "", "about:blank", "https://a.com/" + "x".repeat(300))), "T", (i == c).toString()) } }
            val a = list(); val b = list(); val on = r.of(ids); val why = r.of(listOf(null, "limit", "crash", "to stay within the tab limit"))
            same("$a -> $b on $on $why", { OldTabs.describe(a.map { OldTab(it[0], it[1], it[2], it[3] == "true") }, b.map { OldTab(it[0], it[1], it[2], it[3] == "true") }, on) { why } })
            { TabChanges.describe(a.map { TabInfo(it[0], it[1], it[2], it[3] == "true") }, b.map { TabInfo(it[0], it[1], it[2], it[3] == "true") }, on) { why } }
        }
    }

    @Test fun dates() {
        val r = Random(6)
        val parts = listOf("2026", "10", "20", "-", "/", ".", " ", "T", "08:30", ":15", "Z", "+0800", "+08:00", "Oct", "October", "20", ",", "1st", "pm", "AM", "Monday", "1999", "31", "13", "GMT", "at", "Published", "26")
        for (s in listOf("2026-10-20", "2026-10-20T08:30:00+0800", "20 October 2026", "Oct 20, 2026", "Oct 20, 2026 8:30 PM", "2026/1/2", "2026.01.02", "20261020", "1760000000", "1760000000000", "10/20/2026", "20/10/2026", "Tue, 20 Oct 2026 08:30:00 GMT", "2026-10-20 08:30", "2026-10-20T08:30:00.123Z", "2026-02-30", "2026年10月20日", "yesterday", "2026-10", "2026", "October 20th, 2026", "20 Oct 2026 at 12:00 am") + List(20_000) { r.words(parts, 9, "") })
            // The old one read 8:30 PM as half past eight in the morning, and took a clock for a month.
            same(s, { OldTime.read(s) }, { DeclaredTime.read(s) }) { old, new -> Regex("[ap]m", RegexOption.IGNORE_CASE).containsMatchIn(s) || new == "null" && ("${old.drop(5).take(2)}:" in s || "${old.drop(8).take(2)}:" in s) }
    }

    private fun Random.page(): String {
        val texts = listOf("Sign in", "News", "a".repeat(300), "😀 x", "", "  two  spaces ", "Log in", "Password", "Just a moment", "x y")
        fun arr(n: Int, f: () -> String) = (0 until nextInt(n + 1)).joinToString(",", "[", "]") { f() }
        fun q(s: String) = JsonPrimitive(s).toString()
        fun line() = q(of(texts))
        fun part() = if (nextBoolean()) line() else of(listOf("null", "5", """{"g":${q(of(listOf("navigation", "footer", "links", "complementary", "list", "table", "")))},"label":${line()},"lines":${arr(9) { line() }},"chars":${nextInt(400)},"linkChars":${nextInt(400)},"repeat":${nextInt(9)},"links":${nextInt(9)}}""", """{"g":"links","label":"R","lines":["R","a","b","c","d","e","f","g"],"chars":60,"linkChars":49,"repeat":5,"links":5}""", """{"g":"navigation","label":"","lines":["a","b"],"chars":20,"linkChars":20}"""))
        return """{"url":"https://a.com/${nextInt(3)}","title":${line()},"parts":${arr(7) { part() }},"links":${arr(6) { """{"text":${line()},"url":"https://l/${nextInt(5)}"${of(listOf("", ",\"p\":-1", ",\"p\":0", ",\"p\":1", ",\"p\":2"))}}""" }},
            "images":${arr(2) { """{"alt":${line()},"url":"https://i/1"}""" }},"dialogs":${arr(2) { arr(2) { line() } }},"signals":{"password":${nextInt(3)},"signInShare":${of(listOf("0", "0.3", "0.5", "0.9", "null"))},"signInText":${arr(2) { line() }},"prominent":${arr(3) { line() }},
            "region":[${of(listOf("400,800", "400,800", "1000,500", "360,3000", "0,0", "400"))}],"pictures":${arr(3) { "[${nextInt(-50, 300)},${nextInt(-50, 500)},${nextInt(500)},${nextInt(900)}]" }},"frames":${arr(1) { q(of(listOf("https://challenges.cloudflare.com/x", "https://ads.com/1", "https://geo.captcha-delivery.com/x"))) }},"textChars":${nextInt(3000)},"linkChars":${nextInt(3000)},
            "dates":${arr(4) { """{"k":${q(of(listOf("time", "meta:article:published_time", "ld:dateModified", "ld:datePublished", "itemprop:dateCreated", "meta:og:updated_time", "meta:date", "text", "time:pubdate", "meta:lastmod", "ld:uploadDate", "meta:dc.date.issued")))},"v":${q(of(listOf("2026-10-20", "2026-10-21T08:00:00Z", "x", "20 Oct 2025")))}}""" }}}}"""
    }

    @Test fun digests() {
        for (seed in 0 until 6_000) {
            val r = Random(seed); val o = Json.parseToJsonElement(r.page()).jsonObject; val status = r.of(listOf(null, 200, 403, 404, 500)); val unfold = r.nextInt(4) == 0
            val old = OldDigest.parse(o); val new = PageDigest.parse(o)
            same("$seed parse", { old }) { new }
            same("$seed fold $o", { OldDigest.foldSet(old.parts).sorted() }) { PageDigest.foldSet(new.parts).sorted() }
            val a = OldDigest.render(old, unfold); val b = PageDigest.render(new, unfold)
            same("$seed render $o", { a }) { b }
            same("$seed facts ${o["title"]} ${o["dialogs"]} ${o["signals"]!!.jsonObject.filterKeys { it in setOf("prominent", "signInText") }}", { OldDigest.barrierFacts(old, status, "a.com") }) { PageDigest.barrierFacts(new, status, "a.com") }
            same("$seed quality $status $o", { OldDigest.quality(old, a, OldBarrier.classify(OldDigest.barrierFacts(old, status, "a.com")), status) }) { PageDigest.quality(new, b, WebBarrier.classify(PageDigest.barrierFacts(new, status, "a.com")), status) }
            same("$seed picture ${old.signals}", { OldDigest.pictureShare(old.signals) }) { PageDigest.pictureShare(new.signals) }
            val max = r.nextInt(1, 200); val from = r.nextInt(-2, 300)
            same("$seed segment $max $from", { OldRead(max, from).oldSegment(a.text).let { "${it.text}|${it.nextOffset}" } }) { PageRead(max, from).segment(a.text).let { "${it.text}|${it.nextOffset}" } }
        }
        for (s in listOf("{}", """{"signals":3,"parts":3,"links":[1],"images":[[]],"dialogs":[1,["a",2]]}""")) same(s, { OldDigest.parse(Json.parseToJsonElement(s).jsonObject) }) { PageDigest.parse(Json.parseToJsonElement(s).jsonObject) }
        same("options", { OldDigest.scriptOptions }) { PageDigest.scriptOptions }
    }

    @Test fun trees() {
        val info = WebInfo("https://a.com/", "t", "t1", null)
        for (seed in 0 until 3_000) {
            val r = Random(seed)
            fun num() = r.of(listOf("0", "10", "-20", "99.5", "399", "5000", "null", "\"3\""))
            fun el() = r.of(listOf("null", "3", """{"r":"${r.of(listOf("button", "text", "input", "frame", "link", ""))}","n":"${r.of(listOf("", "Go", "x".repeat(200), " a  b "))}","x":${num()},"y":${num()},"w":${num()},"h":${num()}${r.words(listOf(",\"c\":1", ",\"c\":0", ",\"e\":1", ",\"s\":1", ",\"ck\":true", ",\"v\":\"val\"", ",\"id\":\"#x\"", ",\"id\":\"y\"", ",\"ph\":\"hint\"", ",\"ph\":1", ",\"f\":1", ",\"k\":\"Alt+c b\"", ",\"pw\":1", ",\"sr\":1", ",\"st\":\"checked off expanded\"", ",\"u\":\"https://x\"", ",\"u\":\"\"", ",\"d\":1", ",\"sel\":1", ",\"p\":1", ",\"i\":3"), 4, "")}}"""))
            val json = r.of(listOf("""{"els":[${(0..r.nextInt(5)).joinToString(",") { el() }}],"vw":${r.of(listOf("400", "0", "null"))},"vh":800,"dpr":${r.of(listOf("2", "0", "null"))},"trunc":${r.nextBoolean()},"mut":${r.nextInt(3)}}""", "", "[]", "{}", "{"))
            val old = OldTree.parse(json, 800, 1600, "w1", info); val new = PageTree.parse(json, 800, 1600, "w1", info)
            // One in a thousand to the left or right is rounding.
            old.elements.flatMap { it.bounds }.zip(new.elements.flatMap { it.bounds }).forEach { (a, b) -> assertEquals(json, a.toDouble(), b.toDouble(), 1.0) }
            same("$seed $json", { old.copy(elements = old.elements.map { it.copy(bounds = emptyList()) }) }) { new.copy(elements = new.elements.map { it.copy(bounds = emptyList()) }) }
        }
    }

    @Test fun ledger() {
        for (seed in 0 until 1_500) {
            val r = Random(seed); val old = OldLedger(); val new = NetworkLedger(); var now = 0L; val log = StringBuilder()
            repeat(25) { step ->
                now += r.nextLong(0, r.of(listOf(50L, 600L, 12_000L)))
                val id = "r${r.nextInt(6)}"; val session = if (r.nextInt(5) == 0) "S" else null
                val key = if (session == null) id else "$session:$id"
                val e = when (r.nextInt(9)) {
                    0, 1, 2 -> "Network.requestWillBeSent" to buildJsonObject { put("requestId", id); put("type", r.of(listOf("XHR", "Fetch", "Document", "Image", "EventSource", "WebSocket", "Script", "Ping", "Preflight", "Media"))); putJsonObject("request") { put("url", r.of(listOf("https://a.com/api/$step", "https://b.com/x", "data:text/plain,x", "blob:x", ""))); put("method", r.of(listOf("GET", "POST", "OPTIONS"))) }; if (r.nextInt(4) == 0) putJsonObject("redirectResponse") { put("status", 302) } }
                    3, 4 -> "Network.responseReceived" to buildJsonObject { put("requestId", id); put("type", "XHR"); putJsonObject("response") { put("status", r.of(listOf(200, 204, 404, 0))); put("mimeType", r.of(listOf("application/json", "text/html; charset=utf-8", "image/png", "text/event-stream", "application/vnd.x+json", "application/octet-stream", "", "application/javascript", "text/css"))); put("fromDiskCache", r.nextBoolean()); put("url", "https://a.com/after") } }
                    5, 6 -> "Network.loadingFinished" to buildJsonObject { put("requestId", id); put("encodedDataLength", r.of(listOf(10, 3_000, 9_000_000))) }
                    7 -> "Network.loadingFailed" to buildJsonObject { put("requestId", id); put("errorText", r.of(listOf("net::ERR_ABORTED", "net::ERR_FAILED"))); put("canceled", r.nextBoolean()) }
                    else -> r.of(listOf("Network.requestServedFromCache", "Network.eventSourceMessageReceived", "Network.dataReceived", "Other.x")) to buildJsonObject { put("requestId", id); put("dataLength", 5) }
                }
                log.append("$now ${e.first.drop(8)} ${session ?: ""} ${e.second} / "); old.onEvent(e.first, e.second, now, session); new.onEvent(e.first, e.second, now, session)
                if (r.nextInt(6) == 0) { old.markAction(); new.markAction() }
                val at = now + r.of(listOf(0L, 100L, 499L, 500L, 501L, 3_000L, 11_000L))
                same("$seed/$step in flight at $at $log", { old.inFlight(at) }) { new.inFlight(at) }
                same("$seed/$step idle at $at $log", { old.isIdle(at) }) { new.isIdle(at) }
                same("$seed/$step busy ${e.first} ${e.second} at $at", { old.actionBusy(at) }) { new.actionBusy(at) }
                same("$seed/$step list $log", { old.list() }) { new.list() }
                same("$seed/$step filter", { old.list("a.com", "GET", true).map(OldResponse::id) }) { new.list("a.com", "GET", true).map { it.id } }
                val first = r.of(old.list().map { it.id } + key)
                same("$seed/$step fetch", { old.bodyToFetch(first) }) { new.bodyToFetch(first) }
                if (r.nextInt(3) == 0) {
                    val body = r.of(listOf("{\"a\":1}", "é".repeat(200_000), "x".repeat(300_000), "", "aGVsbG8=", "%%%")); val b64 = r.nextBoolean()
                    old.putBody(first, body, b64); new.putBody(first, body, b64)
                    same("$seed/$step body $b64 ${body.take(9)}", { old.get(first) }) { new.get(first) }
                    same("$seed/$step bytes", { old.totalBodyBytes() }) { new.totalBodyBytes() }
                }
            }
        }
        for (m in listOf(null, "", "text/plain", "TEXT/HTML", "application/json; x", "image/svg+xml", "application/xml", "application/x-ndjson", "application/pdf", "multipart/x", "application/x-www-form-urlencoded", "application/graphql", "application/ld+json", "video/mp4", "application/ecmascript")) same("text $m", { OldLedger.isText(m) }) { NetworkLedger.isText(m) }
    }

    @Test fun barriers() {
        val words = listOf("captcha", "verify you are human", "Just a moment", "access denied", "unusual traffic", "too many requests", "sign in", "log in", "password", "News", "slide to verify", "security check", "robot", "Access error", "Security notice", "please open in your browser", "use our app", "This browser is not supported", "Your account", "blocked", "403 Forbidden", "Enter the code", "Checking your browser", "I'm not a robot", "Cloudflare", "x".repeat(400), "suspicious activity", "abnormal", "browser or app may not be secure", "Open in app", "rate limit", "Service unavailable")
        val frames = listOf("https://www.google.com/recaptcha/api2/anchor", "https://www.google.com/recaptcha/api2/aframe", "https://hcaptcha.com/x", "https://newassets.hcaptcha.com/x", "https://challenges.cloudflare.com/x", "https://api.geetest.com/", "https://a.com/captcha", "https://geo.captcha-delivery.com/x", "https://ads.com", "https://client-api.arkoselabs.com/x", "about:blank", "", "https://www.recaptcha.net/recaptcha/enterprise/bframe", "https://notgeetest.com", "https://turing.captcha.qcloud.com/")
        for (seed in 0 until 12_000) {
            val r = Random(seed); val texts = List(r.nextInt(5)) { r.words(words, 2) }; val f = ScreenFacts("a.com", true, r.nextInt(4), r.nextInt(5) == 0, emptyList(), texts, r.nextInt(4) == 0)
            val status = r.of(listOf(null, null, 200, 401, 403, 404, 429, 503)); val fr = List(r.nextInt(2)) { r.of(frames) }; val host = r.of(listOf("a.com", null, "www.google.com", "google.com", "hcaptcha.com", "www.geetest.com", "captcha.a.com", "accounts.google.com", "login.a.com"))
            same("$status $fr $host $f", { OldBarrier.classify(OldFacts(f, status, fr, host)) }) { WebBarrier.classify(WebFacts(f, status, fr, host)) }
        }
        val r = Random(9)
        val said = "abnormalaccess unusualbehavior securityrisk yourrequestlooksautomated pleasetryagainlater unusualtraffic unusualactivity suspiciousactivity automatedqueries automatedrequests checkingyourbrowser accesstemporarilyrestricted accesserror doingthattoooften requestwasblocked requesthasbeenblocked securitycheck securitynotice securityverification securitywarning justamoment attentionrequired verify verification unusual suspicious robot automated blocked risk frequent accountatrisk requestabnormal accessrestricted abnormal riskcontrol toomanyrequests ratelimit".split(" ") + "x".repeat(195) + listOf("${"y".repeat(150)} rate limit", "rate limit ${"y".repeat(190)}") + listOf("ok", "Access error", "unusual traffic", "captcha required", "Security verification", "too many requests", "please log in", "risk control", "invalid captcha", "verify you are human", "abnormal request", "blocked", "x".repeat(80) + " captcha " + "y".repeat(80), "rate limited", "Troubleshooting")
        repeat(6_000) {
            val v = listOf(JsonPrimitive(r.of(said)).toString(), "5", "null", "true", """{"message":"captcha"}""", "[\"captcha\"]")
            val body = r.of(listOf("", " ", "\uFEFF")) + (0..r.nextInt(3)).joinToString(",", "{", r.of(listOf("}", "}", "}", "", "} x"))) { "\"${r.of(listOf("message", "msg", "error", "reason", "code", "Message", "data", "title", "detail", "error_msg", "errmsg", "status", "description", "desc", "info", "error_description", "tips", "err_msg", "errorMessage"))}\":${r.of(v)}" }
            same(body, { OldBarrier.apiRisk(body) }) { WebBarrier.apiRisk(body) }
        }
    }

    @Test fun pacing() {
        val hosts = listOf("https://a.com/", "https://m.a.com/x", "https://b.org", "https://c.co.uk/1", "ftp://x", "", "about:blank", "https://d.c.co.uk")
        for (seed in 0 until 5_000) {
            val r = Random(seed); var now = 0L
            val o = OldPacing.human(Random(1), OldPacing.Limits(5_000L..5_000L, 700L to 700L, 9_000, 60_000, 4), OldPacing.Limits(9_000L..9_000L, 800L to 800L, 12_000, 60_000, 3))
            val n = PagePacing.human(Random(1), PagePacing.Limits(5_000L..5_000L, 700L..700L, 9_000, 60_000, 4), PagePacing.Limits(9_000L..9_000L, 800L..800L, 12_000, 60_000, 3))
            repeat(15) { i ->
                now += r.nextLong(0, r.of(listOf(3_000L, 30_000L, 100_000L))); val u = r.of(hosts); val h = u.substringAfter("//").substringBefore("/"); val pace = r.of(listOf(PlacePace.NORMAL, PlacePace.CAREFUL))
                same("$seed/$i $u $now $pace", { when (i % 8) { 0, 1, 2 -> o.noteLoad(u, now, pace); 3, 4 -> o.waitBefore(h, now); 5 -> o.served(h); 6 -> if (seed % 2 == 0) o.outwardDone(h) else Unit; else -> Unit } })
                { when (i % 8) { 0, 1, 2 -> n.noteLoad(u, now, pace); 3, 4 -> n.waitBefore(h, now); 5 -> n.served(h); 6 -> if (seed % 2 == 0) n.outwardDone(h) else Unit; else -> Unit } }
                same("$seed/$i pages $h", { o.pagesOn(h) }) { n.pagesOn(h) }
                same("$seed/$i full $h", { o.capReached(h, pace) }) { n.capReached(h, pace) }
                same("$seed/$i wait $h", { o.waitBefore(h, now) }) { n.waitBefore(h, now) }
                if (i == 12) { o.userAnswered(); n.userAnswered() }
            }
        }
    }

    @Test fun scriptProtocols() {
        same("types", { OldPageScript.SECRET_INPUT_TYPES }) { PageScriptProtocol.SECRET_INPUT_TYPES }
        same("purposes", { OldPageScript.SECRET_AUTOCOMPLETE }) { PageScriptProtocol.SECRET_AUTOCOMPLETE }
        same("globals", { OldPageScript.ALLOWED_GLOBALS.toSortedSet() }) { PageScriptProtocol.ALLOWED_GLOBALS.toSortedSet() }
        same("names", { OldReadScript.NETWORK_NAMES.toSortedSet() }) { ReadScriptProtocol.NETWORK_NAMES.toSortedSet() }
        same("denied", { OldReadScript.DENIED_PROPS.toSortedSet() }) { ReadScriptProtocol.DENIED_PROPS.toSortedSet() }
        val r = Random(8)
        val code = listOf("import", "(", ")", " ", "await", ".", "meta", "'", "\"", "`", "//", "/*", "*/", "\n", "x", "important", "=", "\\", "const", "{", "}", "from", "/", "\u2028")
        repeat(8_000) { val c = r.words(code, 7, ""); same("code $c", { OldPageScript.codeProblem(c) }) { PageScriptProtocol.codeProblem(c) } }
        for (c in listOf("""{"id":1,"op":"tap","args":{"ref":"@e1"}}""", """{"id":1,"op":"tap"}""", """{"id":"1","op":"tap"}""", """{"id":-1,"op":"x"}""", "x", "[]", """{"id":1.5,"op":"x"}""", """{"id":2,"op":5}""", """{"id":2,"op":"x","args":[]}""", """{"id":0,"op":"done","args":null}""")) same(c, { OldPageScript.parseCall(c) }) { PageScriptProtocol.parseCall(c) }
        for (d in listOf("""{"text":"Uncaught"}""", "{}", """{"exception":{"description":"Error: x\n    at eval (ezer-script.js:7:3)"},"lineNumber":6}""", """{"exception":{"value":"boom"},"lineNumber":2}""", """{"exception":{"description":"SyntaxError: bad\n at ezer-script.js:5:1"},"text":"Uncaught"}""", """{"exception":{"description":"Error: x\n    at https://a.com/a.js:9:1"}}""")) same(d, { OldPageScript.error(Json.parseToJsonElement(d).jsonObject) }) { PageScriptProtocol.error(Json.parseToJsonElement(d).jsonObject) }
        for (x in listOf("{}", """{"ok":true,"json":"1","type":"number"}""", """{"ok":true,"json":"\"a\""}""", """{"ok":false,"error":"read_only","message":"m","line":3}""", """{"ok":false}""", """{"ok":true,"json":null}""", """{"ok":true,"json":"1","truncated":true}""", """{"ok":true,"json":"${"y".repeat(9000)}"}""")) for (fresh in listOf(true, false)) same("$x $fresh", { OldReadScript.result(Json.parseToJsonElement(x).jsonObject, fresh) }) { ReadScriptProtocol.result(Json.parseToJsonElement(if (x == """{"ok":false}""" || x == "{}") """{"ok":false,"message":""}""" else x).jsonObject, fresh) }
        same("no result", { OldReadScript.result(null, true) }) { ReadScriptProtocol.result(null, true) }
        for (u in listOf("ezer-script.js", "ezer-read.js", "ezer-prelude.js", "ezer-read-prelude.js", "https://a.com/a.js")) for (type in listOf("script", "parser", "other")) {
            val e = Json.parseToJsonElement("""{"request":{"url":"https://a.com/x","method":"POST"},"type":"Fetch","frameId":"M","initiator":{"type":"$type","url":"$u","stack":{"callFrames":[{"url":"$u"}]}}}""").jsonObject
            same("req $u $type", { OldReadScript.requestViolation(e) }) { ReadScriptProtocol.requestViolation(e) }
            same("from $u $type", { OldPageScript.requestFromScript(e) }) { PageScriptProtocol.requestFromScript(e) }
            for (a in listOf(true, false)) for (m in listOf("M", "N")) same("nav $m $a", { OldPageScript.navigationOutsideAction(e, m, a) }) { PageScriptProtocol.navigationOutsideAction(e, m, a) }
        }
        val e = Json.parseToJsonElement("""{"request":{"url":"https://a.com/x"},"initiator":{"type":"script","stack":{"callFrames":[{"url":"https://a.com/a.js"}],"parent":{"callFrames":[{"url":"ezer-read.js"}]}}}}""").jsonObject
        same("parent stack", { OldReadScript.requestViolation(e) }) { ReadScriptProtocol.requestViolation(e) }
    }

    private companion object {
        val ALSO_LOCAL = setOf("printer", "0x7f000001", "1.2.3", "[2002:a00:1::]", "[::ffff:10.0.0.1]")
    }
}
