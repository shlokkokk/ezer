package com.shlok.ezer.core.export

import com.shlok.ezer.core.run.record.Redactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ExportRedactorTest {
    private fun pii(text: String) = ExportRedactor.apply(text, RedactionLevel.SecretsAndPii)

    private fun random(random: Random, alphabet: List<String>, most: Int) = buildString { repeat(random.nextInt(most)) { append(alphabet.random(random)) } }

    @Test fun findsTheSameAddressesAsThePattern() {
        val old = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")
        val fixed = listOf(
            "a@b.com", "mail alice@example.com, bob@example.org.", "-x@a.co", "..x@a.co.uk.", "a@b.c", "a@b.com_x", "a@b.com1", "a@b.com.1", "a@b.com.x@c.org",
            "a@@b.com", "@b.com", "a@.com", "a@b..com", "%@a.com", "x@y@z.net", "ü@b.com", "müller@example.de", "a@b.comü", "", "@", "a@", "a@b.co-", "\"a@b.com\"",
        )
        val random = Random(7)
        val alphabet = listOf("a", "b", "Z", "1", "_", ".", ".", "-", "%", "+", "@", "@", " ", "é", ".com", "co", "\n")
        for (text in fixed + List(100_000) { random(random, alphabet, 24) }) assertEquals(text, old.replace(text, "***"), pii(text))
    }

    @Test fun findsTheSameTokensAndFormsAsBefore() {
        val jwt = Regex("""\beyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}""")
        val random = Random(8)
        val parts = listOf("eyJ", "eyJ", "aaaaaaaa", "bbbb", "-", ".", ".", "_", " ", "é")
        val fixed = listOf("eyJaaaaaaaa.bbbbbbbb.cccccccc", "x-eyJaaaaaaaa.bbbbbbbb.cccccccc.d", "xeyJaaaaaaaa.bbbbbbbb.cccccccc", "eyJa.eyJaaaaaaaa.bbbbbbbb.cccccccc")
        for (text in fixed + List(100_000) { random(random, parts, 16) }) assertEquals(text, jwt.replace(text, "***"), Redactor.network(url = text).url)

        val form = Regex("""^[^\s{}\[\]"<>]+=[^\s]*$""")
        val signs = listOf("=", "=", "token", "a", "&", " ", "{", "\"", "\n")
        for (text in listOf("=", "==", "=token=x", "token=x", "token=x\n") + List(50_000) { random(random, signs, 10) }) {
            if (!form.matches(text)) assertEquals(text, text, Redactor.pageData(text))
            else assertEquals(text, Redactor.network(url = "?" + text.replace('#', ' ')).url!!.drop(1), Redactor.pageData(text))
        }
    }

    @Test fun longTextTakesNoLongTime() {
        val size = 200_000
        fun long(part: String, before: String = "", after: String = "") = before + part.repeat(size / part.length) + after
        val texts = listOf(
            long("a."), long("b.", "a@"), long("a@"), long("a@b."), long("-", after = "@"), long("a", after = "@b"), long("a@b.co1"), long("@"), long("."), long("b", "a@"),
            long("1"), long("1 ", "+"), long("+1 "), long("(", "+1"), long("+1234567("), long("91-"), long("2345-"), long("234 5678 "), long("(234) "), long("/sdcard/"), long("/data/user/0/"), long("/data/user/", after = "x"),
            long(" ", "Bearer "), long("Bearer "), long("Bearer aaaaaaa "), long("sk-"), long("sk-a "), long("AIza"), long("AIza "), long("AQ."), long("ghp_"), long("gho_a "),
        )
        for (text in texts) {
            val took = seconds { pii(text) }
            assertTrue("${text.take(20)} took $took s", took < 3)
        }
        for (text in listOf(long("eyJ-"), long("eyJaaaaaaaa."), long("eyJaaaaaaaa-", after = ".b"), long("a=1&"), long("aB1"), long("Ab-"))) {
            val took = seconds { Redactor.network(url = "https://example.com/$text") }
            assertTrue("${text.take(20)} took $took s", took < 3)
        }
        val form = long("=", after = " ")
        assertTrue(seconds { Redactor.pageData(form) } < 3)
    }

    private fun seconds(work: () -> Unit): Long {
        val start = System.nanoTime()
        // A pattern that goes back again and again cannot be stopped, so it runs on the side and only the wait ends.
        val thread = Thread(work).apply { isDaemon = true; start() }
        thread.join(10_000)
        return (System.nanoTime() - start) / 1_000_000_000
    }
}
