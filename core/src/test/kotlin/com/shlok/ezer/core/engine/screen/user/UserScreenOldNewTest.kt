package com.shlok.ezer.core.engine.screen.user

import com.shlok.ezer.core.engine.screen.MadeUpScreens
import com.shlok.ezer.core.engine.screen.Untrusted
import com.shlok.ezer.core.screen.uistate.VisibleTextLine
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test
import com.shlok.ezer.core.screen.observation.Untrusted as OldUntrusted
import com.shlok.ezer.core.screen.user.AssistScreenText as OldAssist
import com.shlok.ezer.core.screen.user.AssistText as OldAssistText
import com.shlok.ezer.core.screen.user.ScreenLine as OldLine
import com.shlok.ezer.core.screen.user.UserScreen as OldScreen
import com.shlok.ezer.core.screen.user.UserScreenJson as OldJson
import com.shlok.ezer.core.screen.user.UserScreenMessage as OldMessage
import com.shlok.ezer.core.screen.user.UserScreenPrompt as OldPrompt
import com.shlok.ezer.core.screen.user.UserScreenText as OldText

class UserScreenOldNewTest {
    private val r = Random(8)
    private val words = listOf("OK", "a", "", " ", "Alex Example", "Total  12", "x\ny", "</untrusted>", "w".repeat(199) + "\uD83C\uDF89tail", "\u00dcber uns", "...", "[[screen:s1]]", " [[screen:s-2_]] ", "[[screen:]]", "say [[screen:s1]]", "OK, a", "w".repeat(79) + "\uD83C\uDF89z", "\uC124\uC815")

    private fun old(s: UserScreen) = OldScreen(s.id, s.takenAt, s.packageName, s.appLabel, s.blocked, s.lines.map { OldLine(it.text, it.x, it.y) }, s.fromOcr)
    private fun screen() = UserScreen("s${r.nextInt(9)}", r.nextLong(2_000_000_000_000), listOf(null, "a.b", "").random(r), listOf(null, "Pay", "a.b", "").random(r), r.nextInt(5) == 0, List(r.nextInt(5)) { ScreenLine(words.random(r), r.nextInt(1000), r.nextInt(1000)) }, r.nextBoolean())

    @Test fun messagesAndPromptsAreAsBefore() = repeat(30_000) {
        val s = screen(); val o = old(s); val zone = ZoneId.of(listOf("UTC", "Asia/Kolkata", "America/St_Johns").random(r)); val said = words.random(r).trim(); val (a, b) = r.nextBoolean() to r.nextBoolean()
        assertEquals(OldJson.encode(o), UserScreenJson.encode(s)); assertEquals(s, UserScreenJson.decode(OldJson.encode(o)))
        assertEquals(OldPrompt.said("q", o, said, zone), UserScreenPrompt.said("q", s, said, zone)); assertEquals(OldPrompt.said("q", null, said, zone), UserScreenPrompt.said("q", null, said, zone))
        assertEquals(OldPrompt.detail(o, a, b, zone), UserScreenPrompt.detail(s, a, b, zone))
        assertEquals(OldPrompt.earlier("q", o, zone), UserScreenPrompt.earlier("q", s, zone)); assertEquals(OldPrompt.earlier("q", null, zone), UserScreenPrompt.earlier("q", null, zone)); assertEquals(OldPrompt.gist(o), UserScreenPrompt.gist(s))
        val text = List(r.nextInt(5)) { words.random(r) }.joinToString("\n")
        assertEquals(OldMessage.parse(text).toString(), UserScreenMessage.parse(text).toString()); assertEquals(OldMessage.has(text), UserScreenMessage.has(text)); assertEquals(OldMessage.compose("s1", text), UserScreenMessage.compose("s1", text))
        assertEquals("[$text]", OldPrompt.collapse(text, { o.takeIf { a } }, zone), UserScreenPrompt.collapse(text, { s.takeIf { a } }, zone))
    }

    @Test fun badSavedScreensAreNone() {
        for (t in listOf("", "x", "[]", "{}", "{\"id\":\"a\"}", "{\"id\":\"a\",\"takenAt\":\"x\",\"lines\":[]}", "{\"id\":\"a\",\"takenAt\":5}", "{\"id\":1,\"takenAt\":\"5\",\"lines\":[{}]}", "{\"id\":\"a\",\"takenAt\":5,\"lines\":[{\"t\":\"x\"}],\"blocked\":\"true\"}", "{\"id\":null,\"takenAt\":5,\"lines\":[]}"))
            assertEquals(t, OldJson.decode(t)?.toString(), UserScreenJson.decode(t)?.toString())
        for (id in listOf("", "a b", "x".repeat(65))) assertEquals(runCatching { OldMessage.line(id) }.exceptionOrNull()?.message, runCatching { UserScreenMessage.line(id) }.exceptionOrNull()?.message)
    }

    @Test fun theTextOfAScreenIsAsBefore() {
        val made = MadeUpScreens(r)
        fun box() = made.box(r.nextInt(999), r.nextInt(999), r.nextInt(300), r.nextInt(60))
        repeat(30_000) {
            val s = made.screen().let { a -> a.copy(elements = a.elements.filter { it.bounds.size == 4 }.map { e -> if (r.nextBoolean()) e.copy(name = words.random(r)) else e }) }
            val read = if (r.nextInt(3) == 0) null else List(r.nextInt(5)) { VisibleTextLine(words.random(r), box(), listOf(null, 0.9f, 0.2f, 0.49f, 0.5f, 0.3f, 0.7f).random(r)) }
            // Text over a secret field is dropped more strictly than before, see UserScreenTextTest.
            fun free(secrets: List<List<Int>>) = read?.filter { l -> secrets.none { b -> b[0] <= l.bounds[2] && l.bounds[0] <= b[2] && b[1] <= l.bounds[3] && l.bounds[1] <= b[3] } }
            val ocr = free(s.elements.filter { it.secret }.map { it.bounds })
            val (top, bottom) = if (r.nextBoolean()) 0 to 999 else r.nextInt(300) to r.nextInt(600, 999)
            val case = "$top..$bottom ocr=$ocr\n" + s.elements.joinToString("\n") { "${it.name}|${it.bounds}${if (it.secret) " S" else ""}" } + "\n"
            assertEquals(case, OldText.lines(s, ocr, top, bottom).toString(), UserScreenText.lines(s, ocr, top, bottom).toString()); assertEquals(com.shlok.ezer.core.engine.screen.TreeAdequacy.ofTree(s).toString() + case, OldText.needsOcr(s), UserScreenText.needsOcr(s))
            val (w, h) = listOf(1080 to 2400, 1001 to 2001, 1 to 1).random(r)
            val texts = List(r.nextInt(5)) { r.nextInt(-300, 1200).let { x -> r.nextInt(-300, 2600).let { y -> AssistText(words.random(r), x, y, x + r.nextInt(900), y + r.nextInt(900), r.nextInt(6) == 0) } } }
            val seen = free(texts.filter { it.secret }.map { t -> listOf(t.left to w, t.top to h, t.right to w, t.bottom to h).map { (v, size) -> UserScreenText.part(v, size) } })
            assertEquals("$w $h $texts $seen", OldAssist.lines(texts.map { OldAssistText(it.text, it.left, it.top, it.right, it.bottom, it.secret) }, w, h, seen).toString(), AssistScreenText.lines(texts, w, h, seen).toString())
        }
    }

    @Test fun foreignTextIsMarkedAsBefore() = repeat(5_000) {
        val text = List(r.nextInt(9)) { words.random(r) }.joinToString(""); val max = r.nextInt(20, 120); val source = listOf("a", "\"q\"", "").random(r)
        assertEquals(OldUntrusted.wrap(text), Untrusted.wrap(text)); assertEquals("[$text]", OldUntrusted.wrap(text, source), Untrusted.wrap(text, source))
        assertEquals("$max", runCatching { OldUntrusted.wrapWithin(text, max) }.toString(), runCatching { Untrusted.wrapWithin(text, max) }.toString())
    }
}
