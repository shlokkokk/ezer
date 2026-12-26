package com.shlok.ezer.core.engine.web

import com.shlok.ezer.core.engine.web.cdp.InputPacing
import com.shlok.ezer.core.engine.web.cdp.SelectMatch
import com.shlok.ezer.core.engine.web.cdp.SelectOption
import com.shlok.ezer.core.engine.web.cdp.TypingRuns
import com.shlok.ezer.core.screen.uistate.PageDialog
import com.shlok.ezer.core.screen.uistate.PlacePace
import com.shlok.ezer.core.screen.uistate.UiElement
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the pieces of the browser part promise. */
class WebPiecesTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun onlyWebAddressesAreOpened() {
        for (u in listOf("https://a.com", "http://a.com/x y", "https://münchen.de/ä?q=%zz", "https://a.com:8443/")) assertNull(u, WebUrlPolicy.checkNavigable(u))
        for (u in listOf("", "javascript:alert(1)", "file:///data/x", "content://x/y", "data:text/html,x", "https://", "https://a.com:99999/")) assertNotNull(u, WebUrlPolicy.checkNavigable(u))
        assertTrue(WebUrlPolicy.sameSite("https://shop.a.co.uk/x", "https://www.a.co.uk"))
        assertFalse(WebUrlPolicy.sameSite("https://a.co.uk", "https://b.co.uk"))
        assertFalse(WebUrlPolicy.sameOrigin("https://a.com", "http://a.com"))
        assertFalse("only web addresses have an origin", WebUrlPolicy.sameOrigin("about:blank", "about:blank"))
    }

    @Test fun downloadsStayOutOfTheHomeNetwork() {
        for (h in listOf(
            "localhost", "printer", "nas.local", "127.0.0.1", "10.0.0.5", "192.168.1.1", "169.254.169.254", "0x7f000001", "2130706433", "1.2.3", "::1", "fe80::1", "fd12:3456::1", "::ffff:10.0.0.1", "2002:a00:1::", "192.0.0.1",
        )) assertTrue(h, DownloadAddressPolicy.blockedHost(h))
        for (h in listOf("a.com", "files.example.org", "8.8.8.8", "2606:4700::1111")) assertFalse(h, DownloadAddressPolicy.blockedHost(h))
        assertNotNull(DownloadAddressPolicy.refusal("https://[::1]/x"))
        assertNull(DownloadAddressPolicy.refusal("https://a.com/x.pdf"))
    }

    @Test fun aSelectorCannotReadAValueLetterByLetter() {
        for (s in listOf("input[value^=a]", "[ VALUE = 'x' ]", "input[\\76 alue^=a]", "a[href=url(x)]")) assertTrue(s, SelectorPolicy.selectsByValue(s))
        for (s in listOf("input[name=q]", "li:nth-child(2)", "a[href*=token]", ".value", "#value")) assertFalse(s, SelectorPolicy.selectsByValue(s))
    }

    @Test fun datesAsPagesWriteThem() {
        assertEquals("2026-10-20", DeclaredTime.read("2026-10-20")?.take(10))
        for ((said, clock) in listOf("Oct 20, 2026 8:30 PM" to "20:30", "Oct 20, 2026 12:00 am" to "00:00", "Oct 20, 2026 12:15 PM" to "12:15")) assertTrue("$said ${DeclaredTime.read(said)}", clock in DeclaredTime.read(said).orEmpty())
        for (s in listOf("", "soon", "at 10:20", "2026-13-40")) assertNull(s, DeclaredTime.read(s))
    }

    @Test fun waitingEndsAtItsLimitAndSaysSo() = runTest {
        assertFalse(SettlePolicy.settle({ currentTime }, { ms -> delay(ms); false }, { true }, 700, 2_000, 150))
        assertTrue("$currentTime", currentTime <= 2_000)
        val from = currentTime
        assertTrue(SettlePolicy.settle({ currentTime }, { ms -> delay(minOf(ms, 100)); true }, { false }, 700, 2_000, 150))
        assertTrue(currentTime - from < 1_000)
    }

    @Test fun everyPageDialogGetsOneAnswer() {
        val said = ArrayList<String>()
        fun reply(n: Int) = object : DialogReply { override fun accept(text: String?) { said += "$n yes $text" }; override fun dismiss() { said += "$n no" } }
        val dialogs = PageDialogs()
        dialogs.open(PageDialog("confirm", "Leave?", null), reply(1))
        dialogs.open(PageDialog("prompt", "Name?", "x"), reply(2))
        dialogs.answer(true, "")
        dialogs.answer(true, "again")
        dialogs.close()
        assertEquals(listOf("1 no", "2 yes "), said)
        assertNull(dialogs.current)
    }

    @Test fun aPageIsReadInPiecesWithoutCuttingALetter() {
        val text = "ab😀cd😀"
        for (max in 1..9) {
            val got = StringBuilder(); var at: Int? = 0; var turns = 0
            while (at != null && turns++ < 20) PageRead(max, at).segment(text).let { got.append(it.text); at = it.nextOffset }
            assertEquals("$max", text, got.toString())
        }
    }

    @Test fun aLongMenuIsFoldedButNeverTheWholePage() {
        fun group(kind: String, chars: Int) = PageDigest.Part.Group(kind, "", List(9) { "Item $it" }, chars, chars, 1, 9)
        assertEquals(setOf(0), PageDigest.foldSet(listOf(group("navigation", 400), PageDigest.Part.Line("x".repeat(2_000)))))
        assertTrue(PageDigest.foldSet(listOf(group("list", 4_000))).isEmpty())
        val page = PageDigest.parse(json("""{"url":"https://a.com/","title":"T","parts":[{"g":"navigation","label":"Menu","lines":["Home","News"],"chars":90,"linkChars":90,"links":6},"${"word ".repeat(200)}"]}"""))
        assertEquals(1, PageDigest.render(page, unfold = false).folded)
        assertTrue("News" in PageDigest.render(page, unfold = true).text)
    }

    @Test fun nothingAPageSendsBreaksTheReader() {
        for (s in listOf("{}", """{"signals":3,"parts":3,"links":[1],"images":[[]],"dialogs":[1,[2]]}""", """{"parts":[null,5,{"g":4}],"title":[]}""")) assertEquals("", PageDigest.render(PageDigest.parse(json(s)), false).text)
    }

    private fun NetworkLedger.on(event: String, at: Long, params: String) = onEvent("Network.$event", json(params), at)

    @Test fun theNetworkLogKnowsWhenAPageIsStillLoading() {
        val log = NetworkLedger()
        log.on("requestWillBeSent", 0, """{"requestId":"r1","type":"XHR","request":{"url":"https://a.com/api","method":"POST"}}""")
        assertFalse(log.isIdle(100))
        log.on("responseReceived", 200, """{"requestId":"r1","type":"XHR","response":{"status":200,"mimeType":"application/json"}}""")
        log.on("loadingFinished", 300, """{"requestId":"r1","encodedDataLength":12}""")
        assertFalse("a moment of quiet belongs to it", log.isIdle(400))
        assertTrue(log.isIdle(900))
        val id = log.list("api").single().id
        assertNotNull(log.bodyToFetch(id))
        log.putBody(id, "{\"a\":1}", false)
        assertEquals("{\"a\":1}", log.get(id)?.body)
        assertNull(log.bodyToFetch(id))
        log.on("requestWillBeSent", 1_000, """{"requestId":"r2","type":"EventSource","request":{"url":"https://a.com/live","method":"GET"}}""")
        assertTrue("a stream that stays open is not waited for", log.isIdle(2_000))
    }

    @Test fun aLongAnswerIsCutAndOldOnesMakeRoom() {
        val log = NetworkLedger(maxCaptured = 3, maxBodyBytes = 10, maxTotalBodyBytes = 25)
        for (i in 1..5) {
            log.on("requestWillBeSent", i * 10L, """{"requestId":"r$i","type":"XHR","request":{"url":"https://a.com/$i","method":"GET"}}""")
            log.on("responseReceived", i * 10L, """{"requestId":"r$i","type":"XHR","response":{"status":200,"mimeType":"text/plain"}}""")
            log.on("loadingFinished", i * 10L, """{"requestId":"r$i","encodedDataLength":3}""")
            log.list("/$i").single().let { log.putBody(it.id, "0123456789abc", false) }
        }
        assertEquals(3, log.list().size)
        assertTrue(log.totalBodyBytes() <= 25)
        assertTrue(log.list("/5").single().bodyTruncated)
    }

    @Test fun theSameSiteIsNotRushed() {
        val pacing = PagePacing.human(Random(1), PagePacing.Limits(5_000L..5_000L, 700L..700L, 9_000), PagePacing.Limits(9_000L..9_000L, 800L..800L, 12_000, pageCap = 2))
        assertEquals(0L, pacing.noteLoad("https://a.com/1", 0))
        assertEquals(5_000L, pacing.noteLoad("https://m.a.com/2", 1_000))
        assertEquals(0L, pacing.waitBefore("b.org", 2_000))
        assertEquals(4_000L, pacing.waitBefore("a.com", 2_000))
        assertEquals("the clock was set back", 5_000L, pacing.waitBefore("a.com", -90_000))
        assertTrue(pacing.capReached("a.com", PlacePace.CAREFUL))
        pacing.outwardDone("a.com")
        assertFalse(pacing.capReached("a.com", PlacePace.CAREFUL))
        assertEquals(0L, PagePacing.Off.run { noteLoad("https://a.com", 0); noteLoad("https://a.com", 1) })
    }

    @Test fun theMouseEndsWhereItShouldAndTypingLosesNothing() {
        val hand = InputPacing.human(Random(3))
        val path = hand.path(10.0 to 10.0, 300.0 to 500.0)
        assertEquals(300.0 to 500.0, path.last())
        assertTrue(path.size in hand.limits.moveSteps)
        for (d in listOf(1.0, -400.0, 9_000.0)) assertTrue("$d", abs(hand.notches(d).sum() - d) < 0.01)
        for (t in listOf("", "Hello World 9", "né 😀 ok", "a@b.com")) assertEquals(t, TypingRuns.split(t).joinToString("") { it.text })
    }

    @Test fun anOptionByItsTextOrValue() {
        val all = listOf(SelectOption("Large", "l", false), SelectOption(" Small ", "s", false), SelectOption("l", "x", false))
        assertEquals(0, SelectMatch.indexOf(all, "l"))
        assertEquals(1, SelectMatch.indexOf(all, "small"))
        assertNull(SelectMatch.indexOf(all, "Medium"))
    }

    private fun shown(role: String, name: String, l: Int, t: Int, r: Int, b: Int, clickable: Boolean = false) = UiElement(
        ref = "@e1", role = role, name = name, centerX = l, centerY = t, bounds = listOf(l, t, r, b), resourceId = null, clickable = clickable, editable = false, scrollable = false,
    )

    private fun node(id: Int, role: String, name: String, parent: Int? = null, states: Set<String> = emptySet(), frame: String = "M") = ElementFusion.AxNode("n$id", parent?.let { "n$it" }, frame, id, id, role, name, false, states)

    private fun fuse(page: List<UiElement>, ids: List<Int?>, ax: List<ElementFusion.AxNode>, boxes: Map<Int, ElementFusion.Box>, onTop: Map<Int, Boolean>, owners: Map<Int, String> = emptyMap(), budget: Int = 50) =
        ElementFusion.fuse(ElementFusion.Input(page, ids, owners, listOf(ElementFusion.Frame("M", null), ElementFusion.Frame("F", "M")), ax, boxes, onTop, emptySet(), 1.0, 1_000, 1_000, budget))

    @Test fun aButtonOnlyTheAccessibilityTreeKnowsIsAdded() {
        val page = listOf(shown("text", "Total", 0, 0, 200, 50))
        val ax = listOf(node(1, "StaticText", "Total"), node(2, "button", "Pay", states = setOf("disabled")), node(3, "button", "Hidden"))
        val got = fuse(page, listOf(1), ax, mapOf(2 to ElementFusion.Box(0.0, 100.0, 100.0, 140.0), 3 to ElementFusion.Box(0.0, 200.0, 100.0, 240.0)), mapOf(2 to true, 3 to false))
        assertEquals(listOf("Total", "Pay"), got.elements.map { it.name })
        assertFalse("a greyed-out button is no button to tap", got.elements[1].clickable)
        assertEquals(setOf("disabled"), got.elements[1].states)
    }

    @Test fun whatAFrameHidesStandsAtTheFrame() {
        val page = listOf(shown("frame", "Pay box", 0, 0, 500, 500), shown("link", "Help", 0, 600, 200, 650, clickable = true))
        val got = fuse(page, listOf(1, 2), listOf(node(5, "button", "Pay now", frame = "F")), mapOf(5 to ElementFusion.Box(10.0, 10.0, 90.0, 40.0)), emptyMap(), mapOf(1 to "F"))
        assertEquals(listOf("Pay box", "Pay now", "Help"), got.elements.map { it.name })
        assertEquals(1, got.frameOwners["@e2"])
        assertNull("the page script knows nothing of it", got.pageRefs["@e2"])
    }

    @Test(timeout = 5_000) fun aTreeInACircleEnds() {
        val ring = listOf(node(1, "button", "A", parent = 2), node(2, "group", "", parent = 1))
        assertEquals(setOf(1, 2), ElementFusion.subtreeIds(ring, ring[0]))
        fuse(emptyList(), emptyList(), ring, mapOf(1 to ElementFusion.Box(0.0, 0.0, 9.0, 9.0)), mapOf(1 to true))
    }

    @Test fun aPageThatTriesToReachOutOrFailsIsNamed() {
        val send = json("""{"request":{"url":"https://a.com/x","method":"POST"},"type":"Fetch","initiator":{"type":"script","stack":{"callFrames":[{"url":"${ReadScriptProtocol.PRELUDE_URL}"}]}}}""")
        assertTrue(ReadScriptProtocol.requestViolation(send).orEmpty(), "network access is not allowed" in ReadScriptProtocol.requestViolation(send).orEmpty())
        assertNull(ReadScriptProtocol.requestViolation(json("""{"request":{"url":"https://a.com/x"},"initiator":{"type":"parser","url":"https://a.com"}}""")))
        assertNotNull(PageScriptProtocol.codeProblem("import('https://a.com/x.js')"))
        assertNull(PageScriptProtocol.codeProblem("const important = 1; return important"))
        assertEquals(ScriptCall(1, "tap", json("""{"ref":"@e1"}""")), PageScriptProtocol.parseCall("""{"id":1,"op":"tap","args":{"ref":"@e1"}}"""))
        for (bad in listOf("x", "[]", """{"id":-1,"op":"x"}""", """{"id":2,"op":5}""")) assertNull(bad, PageScriptProtocol.parseCall(bad))
    }
}
