package com.shlok.ezer.core.general.text

import com.shlok.ezer.core.general.text.MessagePattern.Part.Count
import com.shlok.ezer.core.general.text.MessagePattern.Part.Plural
import com.shlok.ezer.core.general.text.MessagePattern.Part.Value
import com.shlok.ezer.core.general.text.MessagePattern.Part.Words
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagePatternTest {
    private fun parts(text: String) = MessagePattern.parse(text).parts

    @Test fun wordsAndValues() {
        assertEquals(listOf(Words("Pay "), Value("amount"), Words(" to "), Value("payee"), Words("?")), parts("Pay {amount} to { payee }?"))
        assertEquals("", MessagePattern.parse("").plain)
        assertEquals("100% # sure", MessagePattern.parse("100% # sure").plain)
        assertNull(MessagePattern.parse("{a}").plain)
    }

    @Test fun pluralsKeepTheirForms() {
        val p = MessagePattern.parse("{count, plural, =0 {None} one {# step in {app}} other {# steps}} done")
        val plural = p.parts.first() as Plural
        assertEquals(mapOf("=0" to listOf(Words("None")), "one" to listOf(Count, Words(" step in "), Value("app")), "other" to listOf(Count, Words(" steps"))), plural.forms)
        assertEquals(setOf("count"), p.plurals)
        assertEquals(setOf("app"), p.values)
    }

    @Test fun quotesFollowIcu() {
        assertEquals("don't", MessagePattern.parse("don't").plain)
        assertEquals("don't", MessagePattern.parse("don''t").plain)
        assertEquals("{app}", MessagePattern.parse("'{app}'").plain)
        assertEquals("{it's}", MessagePattern.parse("'{it''s}'").plain)
        assertEquals("'#1'", MessagePattern.parse("'#1'").plain)
        assertEquals(listOf(Value("app"), Words("'s page")), parts("{app}'s page"))
        assertEquals(listOf(Words("# "), Count), (parts("{n, plural, other {'#' #}}").single() as Plural).forms["other"])
    }

    @Test fun mistakesNameTheirPlace() {
        mapOf(
            "Hi {name" to 4, "Hi }" to 4, "{}" to 2, "{0}" to 2, "{App}" to 2, "{a b}" to 4, "{n, number}" to 4, "{n, plural, one {x}}" to 1,
            "{n, plural, some {x} other {y}}" to 13, "{n, plural, other {x} other {y}}" to 23, "{n, plural, other x}" to 19,
            "{n, plural, other {a {m, plural, other {b}}}}" to 22, "'{open" to 1, "{n, plural, =-1 {x} other {y}}" to 13, "{n, plural other {x}}" to 12,
        ).forEach { (text, at) ->
            val error = assertThrows(text, MessagePattern.SyntaxError::class.java) { MessagePattern.parse(text) }
            assertTrue("$text: ${error.message}", error.message!!.endsWith("at character $at"))
        }
    }

    @Test fun quotedWordsComeBackExactly() {
        val random = Random(4)
        val signs = "{}'#a ,%\\"
        repeat(20_000) {
            val words = String(CharArray(random.nextInt(7)) { signs[random.nextInt(signs.length)] })
            assertEquals(words, MessagePattern.parse(MessagePattern.quote(words)).plain)
        }
        assertEquals("don't", MessagePattern.quote("don't"))
    }

    @Test fun anyInputEitherParsesOrIsASyntaxError() {
        val random = Random(5)
        val pieces = listOf("{", "}", "'", "#", ",", " ", "n", "plural", "other", "one", "=1", "é", "{n, plural, other {")
        repeat(20_000) {
            val text = buildString { repeat(random.nextInt(9)) { append(pieces[random.nextInt(pieces.size)]) } }
            try {
                MessagePattern.parse(text)
            } catch (_: MessagePattern.SyntaxError) {
            }
        }
    }
}
