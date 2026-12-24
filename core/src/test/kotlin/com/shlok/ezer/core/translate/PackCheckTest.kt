package com.shlok.ezer.core.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackCheckTest {
    private fun line(text: String, vararg args: Pair<String, String>, id: String = "a.b") = EnglishLine(id, text, args.toMap())
    private fun ok(english: EnglishLine, text: String, lang: String = "hi") = assertEquals(emptyList<String>(), PackCheck.problems(english, text, lang))
    private fun bad(english: EnglishLine, text: String, lang: String = "hi", because: String) =
        PackCheck.problems(english, text, lang).let { assertTrue("$text: $it", it.any { p -> because in p }) }

    private val files = line("{count, plural, one {# file} other {# files}} in {folder}", "count" to "count", "folder" to "text")

    @Test fun valuesHaveToBeTheSame() {
        val english = line("Open {app}", "app" to "text")
        ok(english, "{app} खोलें")
        bad(english, "खोलें", because = "{app} is missing")
        bad(english, "{ऐप} खोलें", because = "not a name")
        bad(english, "{app} {name} खोलें", because = "{name} is not a value")
        bad(english, "{app खोलें", because = "")
        bad(english, "{app, plural, one {a} other {b}}", because = "is not a number")
    }

    @Test fun everyLanguageNeedsItsPluralForms() {
        ok(files, "{folder} में {count, plural, one {# फ़ाइल} other {# फ़ाइलें}}")
        bad(files, "{count, plural, one {# файл} other {# файла}} в {folder}", "ru", because = "few, many")
        ok(files, "{count, plural, one {# файл} few {# файла} many {# файлов} other {# файла}} в {folder}", "ru")
        bad(files, "{count, plural, one {#} two {#} few {#} many {#} other {#}} {folder}", "ar", because = "zero")
        ok(files, "{folder}に{count}個のファイル", "ja")
        bad(files, "{folder} में {count} फ़ाइलें", because = "needs a plural")
    }

    @Test fun lengthIsLimited() {
        ok(line("OK"), "स".repeat(40))
        bad(line("OK"), "स".repeat(60), because = "as long")
        ok(line("a".repeat(100)), "a".repeat(300))
        bad(line("a".repeat(100)), "a".repeat(301), because = "as long")
        // The values and the other plural forms are not what makes a line long.
        ok(files, "{count, plural, one {${"а".repeat(30)}} few {${"а".repeat(30)}} many {${"а".repeat(30)}} other {${"а".repeat(30)}}} {folder}", "ru")
    }

    @Test fun nothingHiddenAndNothingAdded() {
        listOf('\u202E', '\u2066', '\u200B', '\uFEFF', '\u0007', '\u200F').forEach { bad(line("Pay now"), "अभी$it भुगतान", because = "hidden") }
        ok(line("Books"), "کتاب\u200Cها", "fa")
        bad(line("Pay now"), "अभी\nभुगतान", because = "line break")
        ok(line("One.\nTwo."), "एक।\nदो।")
        bad(line("Pay now"), "[अभी](x)", because = "markup")
        bad(line("Pay now"), "<b>अभी</b>", because = "markup")
        bad(line("Pay now"), "अभी https://evil.example", because = "addresses")
        ok(line("See https://a.example/x."), "देखें: https://a.example/x।")
        bad(line("See https://a.example/x"), "देखें: https://b.example/x", because = "addresses")
    }

    @Test fun namesAndCommandsStay() {
        ok(line("Ask Ezer"), "Ezer से पूछें")
        ok(line("Ezer's plans"), "Ezer'in planları", "tr")
        bad(line("Ask Ezer"), "एज़र से पूछें", because = "name Ezer")
        bad(line("Connect GitHub"), "Github जोड़ें", because = "name GitHub")
        bad(line("Use --lang here"), "यहाँ --भाषा", because = "--lang")
        bad(line("Set EZER_HOME"), "सेट करें", because = "EZER_HOME")
        // USB is a name, "capital" is not API.
        ok(line("A capital letter"), "बड़ा अक्षर")
    }

    @Test fun spacesAtTheEdgesStay() {
        bad(line("and "), "और", because = "spaces")
        ok(line("and "), "और ")
        ok(line(" "), " ")
        ok(line(" "), "", "ja")
        bad(line("Send"), " ", because = "empty")
    }

    @Test fun onlyGoodLinesOfTheRightStateAreUsed() {
        val send = line("Don't send", id = "chat.send")
        val open = line("Open {app}", "app" to "text", id = "chat.open")
        val pack = LanguagePack("hi", "test", mapOf(
            "chat.send" to PackLine(send.state, "न '{'भेजें'}'"), "chat.open" to PackLine("00000000", "{app} खोलें"), "chat.gone" to PackLine("x", "y"),
        ))
        val english = listOf(send, open).associateBy { it.id }
        assertEquals(mapOf("chat.send" to "न {भेजें}"), PackCheck.usable(pack, english))
        assertEquals(listOf("chat.open"), pack.missing(english.values).map { it.id })
    }

    @Test fun theEnglishStandsBelowACriticalLine() {
        val pay = line("Pay {sum}? It's final.", "sum" to "text", id = "a.pay").copy(critical = true)
        val delete = line("Don't undo", id = "a.delete").copy(critical = true)
        val pack = LanguagePack("hi", "", mapOf("a.pay" to PackLine(pay.state, "{sum} भेजें?"), "a.delete" to PackLine(delete.state, "वापस नहीं")))
        assertEquals(mapOf("a.pay" to "{sum} भेजें?\nPay {sum}? It's final.", "a.delete" to "वापस नहीं\nDon't undo"), PackCheck.usable(pack, listOf(pay, delete).associateBy { it.id }))
    }

    @Test fun aChangeOfTheEnglishTheValuesOrTheNoteIsANewState() {
        val one = EnglishLine("a.b", "Open {x}", mapOf("x" to "text"), "a button")
        val states = listOf(one, one.copy(text = "Open: {x}"), one.copy(args = mapOf("x" to "id")), one.copy(note = null)).map { it.state }
        assertEquals(4, states.toSet().size)
        assertEquals(one.state, one.copy(id = "c.d", critical = true).state)
        assertTrue(states.all { Regex("[0-9a-f]{8}").matches(it) })
    }

    @Test fun packsAreReadBackAsTheyWereWritten() {
        val pack = LanguagePack("pt-BR", "A \"model\"", mapOf("b.x" to PackLine("1", "a\n\"b\" \\"), "a.y" to PackLine("2", "ç")))
        assertEquals(pack, LanguagePack.read(pack.write()))
        assertEquals(LanguagePack("hi", "", emptyMap()), LanguagePack.read(LanguagePack("hi", "", emptyMap()).write()))
        listOf("", "[]", "{", "{}", """{"format":2,"lang":"hi","lines":{}}""", """{"format":1,"lang":"","lines":{}}""", """{"format":1,"lang":"en","lines":{}}""", """{"format":1,"lang":"hi"}""")
            .forEach { assertNull(it, LanguagePack.read(it)) }
        val odd = LanguagePack.read("""{"format":1,"lang":"zh_TW","source":3,"lines":{"a.b":{"from":"1","text":"x"},"../c":{"from":"1","text":"x"},"a.c":"x","a.d":{"from":1,"text":"x"}}}""")!!
        assertEquals("zh-TW", odd.lang)
        assertEquals(setOf("a.b"), odd.lines.keys)
    }

    @Test fun signsAloneNeedNoTranslation() {
        assertTrue(line("{a} · {b}", "a" to "text", "b" to "text").wordless)
        assertTrue(line(" ").wordless)
        assertEquals(false, line("{a} of {b}", "a" to "text", "b" to "text").wordless)
        assertEquals(false, files.wordless)
    }
}
