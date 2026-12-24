package com.shlok.ezer.strings

import com.shlok.ezer.core.general.text.MessagePattern
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

class StringsTest {
    @get:Rule val strings = EnglishStrings()

    private fun language(tag: String, vararg lines: Pair<String, String>) = StringsSnapshot(Locale.forLanguageTag(tag), lines.toMap(), Icu4jFormatter)

    private val steps = "{count, plural, =0 {No steps} one {# step in {app}} other {# steps in {app}}}"

    @Test fun englishNeedsNoPack() {
        assertEquals("Send", Strings.current.plain("chat.send", "Send"))
        assertEquals("No steps", Strings.current.format("chat.steps", steps, "count" to 0, "app" to "Maps"))
        assertEquals("1 step in Maps", Strings.current.format("chat.steps", steps, "count" to 1, "app" to "Maps"))
        assertEquals("1,200 steps in Maps", Strings.current.format("chat.steps", steps, "count" to 1200, "app" to "Maps"))
    }

    @Test fun wordsOfTheUserAreNeverReadAsAPattern() {
        for (words in listOf("{app}", "it's '{x}'", "#", "{0, number}", "100% %s \\n", "")) {
            assertEquals("In $words.", Strings.current.format("a.b", "In {app}.", "app" to words))
        }
    }

    @Test fun idsStayTogetherAndNumbersFollowTheLanguage() {
        assertEquals("Port 8765", Strings.current.format("a.b", "Port {port}", "port" to 8765.toString()))
        assertEquals("1,234.5 MB", Strings.current.format("a.b", "{size} MB", "size" to 1234.5))
        assertEquals("1.234,5 MB", language("de", "a.b" to "{size} MB").format("a.b", "{size} MB", "size" to 1234.5))
    }

    @Test fun aLanguageShowsItsLinesAndEnglishForTheRest() {
        val russian = language("ru", "chat.send" to "Отправить", "chat.files" to "{n, plural, one {# файл} few {# файла} many {# файлов} other {# файла}}")
        assertEquals("Отправить", russian.plain("chat.send", "Send"))
        assertEquals("Stop", russian.plain("chat.stop", "Stop"))
        assertEquals(listOf("1 файл", "3 файла", "5 файлов", "21 файл"), listOf(1, 3, 5, 21).map { russian.format("chat.files", "", "n" to it) })
        assertEquals("1 step in Maps", russian.format("chat.steps", steps, "count" to 1, "app" to "Maps"))
    }

    @Test fun aBrokenLineShowsEnglish() {
        val broken = language("fr", "a.b" to "Dans {app", "a.c" to "{n, plural, one {x}}")
        assertEquals("In Maps", broken.format("a.b", "In {app}", "app" to "Maps"))
        assertEquals("2 files", broken.format("a.c", "{n, plural, one {# file} other {# files}}", "n" to 2))
    }

    @Test fun valuesInsideRightToLeftWordsKeepTheirDirection() {
        val arabic = language("ar", "a.b" to "في {app}")
        assertEquals("في \u2068Maps (2)\u2069", arabic.format("a.b", "In {app}", "app" to "Maps (2)"))
        assertEquals("In Maps", arabic.format("a.c", "In {app}", "app" to "Maps"))
    }

    @Test fun theNameOfTheAssistantNeedsNoPattern() {
        val none = MessageFormatter { _, _, _ -> error("not needed") }
        assertEquals("Ask Jarvis. It's ready!", StringsSnapshot(Locale.ENGLISH, formatter = none).format("a.b", "Ask {assistant}. It's ready!", "assistant" to "Jarvis"))
        assertEquals("Demande à O'Neil", StringsSnapshot(Locale.FRENCH, mapOf("a.b" to "Demande à {assistant}"), none).format("a.b", "Ask {assistant}", "assistant" to "O'Neil"))
        assertEquals("اسأل \u2068Jarvis\u2069", language("ar", "a.b" to "اسأل {assistant}").format("a.b", "Ask {assistant}", "assistant" to "Jarvis"))
        assertEquals("Quoted signs are left to ICU", "Say {assistant} to Jarvis", Strings.current.format("a.b", "Say '{assistant}' to {assistant}", "assistant" to "Jarvis"))
    }

    /** Our reader decides at build time what is right. It must mean the same as ICU, which shows the text. */
    @Test fun ourReaderAndIcuUnderstandATextTheSameWay() {
        val random = Random(7)
        val pieces = listOf("{a}", "{ a }", "'", "''", "#", "{", "}", " ", "x", ",", "|", "<", "é", "{n, plural, one {", "{n, plural, =2 {", "} other {", "}}", "'{'")
        var right = 0
        repeat(40_000) {
            val text = buildString { repeat(random.nextInt(8)) { append(pieces[random.nextInt(pieces.size)]) } }
            val pattern = try { MessagePattern.parse(text) } catch (_: MessagePattern.SyntaxError) { return@repeat }
            right++
            for (n in 1..3) {
                val args = (pattern.values + pattern.plurals).associateWith { if (it == "n") n else "A'{" }
                assertEquals(text, show(pattern.parts, n), Icu4jFormatter.format(text, args, Locale.ENGLISH))
            }
        }
        assertEquals("enough right ones: $right", true, right > 5_000)
    }

    private fun show(parts: List<MessagePattern.Part>, n: Int): String = parts.joinToString("") { part ->
        when (part) {
            is MessagePattern.Part.Words -> part.text
            is MessagePattern.Part.Value -> if (part.name == "n") "$n" else "A'{"
            MessagePattern.Part.Count -> "$n"
            is MessagePattern.Part.Plural -> show(part.forms["=$n"] ?: part.forms["one"].takeIf { n == 1 } ?: part.forms.getValue("other"), n)
        }
    }

    @Test fun theLanguageBeforeComesBackAfterATest() {
        val rule = EnglishStrings()
        val mine = Strings.current
        assertThrows(IllegalStateException::class.java) {
            rule.apply(object : org.junit.runners.model.Statement() {
                override fun evaluate() = error("test failed")
            }, org.junit.runner.Description.EMPTY).evaluate()
        }
        assertEquals(mine, Strings.current)
    }
}
