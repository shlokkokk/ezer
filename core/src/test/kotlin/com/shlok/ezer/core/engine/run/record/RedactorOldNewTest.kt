package com.shlok.ezer.core.engine.run.record

import com.shlok.ezer.core.tool.Verb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import com.shlok.ezer.core.run.record.Redactor as Before

/** The new rules hide what the old ones hid. Where they hide more, the test says what. */
class RedactorOldNewTest {
    private class Texts(seed: Int) {
        val dice = Random(seed)
        fun <T> one(vararg from: T): T = from[dice.nextInt(from.size)]
        fun letters(n: Int, from: String = "abcXYZ019_-") = String(CharArray(n) { from[dice.nextInt(from.length)] })
        fun digits(n: Int) = letters(n, "0123456789")
        fun key(): String = one(
            "sk-" + letters(dice.nextInt(12, 24)), "AIza" + letters(dice.nextInt(26, 36)), "AQ." + letters(dice.nextInt(17, 24)),
            one("ghp_", "gho_", "ghs_") + letters(dice.nextInt(17, 24), "abcXYZ019"), "Bearer " + letters(dice.nextInt(6, 14), "abcXYZ019._~+/=-"),
            "eyJ" + letters(dice.nextInt(8, 12), "abcXYZ019") + "." + letters(dice.nextInt(7, 10), "abcXYZ019") + "." + letters(dice.nextInt(8, 10), "abcXYZ019"),
            letters(dice.nextInt(28, 40), "abcXYZ019_-+/="),
        )
        fun number(): String = one(
            digits(dice.nextInt(3, 10)), digits(3) + one(" ", "-") + digits(3), digits(4) + " " + digits(4), "₹" + digits(4), "$ " + digits(5), digits(1) + "," + digits(3),
            digits(4) + "." + digits(2), "March " + digits(4), "12 may 2026", "Dec, 2025", digits(4) + one(" km", "kg", " minutes", "%", " gold", " rs"), digits(2) + ":" + digits(2),
        )
        fun word(): String = one("code", "Your OTP is", "PIN", "verify", "shop", "the", "Password", "hello,", "is", "SMS", "decode", "pay", ".", "\n", ":", "ज", "é")
        fun line(): String = List(dice.nextInt(1, 9)) { when (dice.nextInt(6)) { 0 -> key(); 1, 2 -> number(); else -> word() } }.joinToString(one(" ", " ", " ", "", ","))
        fun name(): String = one("token", "accessToken", "x-api-key", "key", "state", "code", "client_id", "SESSION_ID", "tokenizer", "name", "URLSid", "q", "page", "secret2", "csrf_token", "authKey", "pin", "")
        fun address(): String = one("https://a.test/p", "/x", "https://shop.example/a/b") + one("", "?" + form()) + one("", "", "#top", "#" + form())
        fun form(): String = List(dice.nextInt(1, 5)) { name() + one("=", "=", "") + one(digits(3), letters(5), key().replace(" ", ""), "a%20b") }.joinToString("&")
        fun value(depth: Int): JsonElement = when (dice.nextInt(if (depth > 2) 4 else 6)) {
            0 -> JsonPrimitive(dice.nextInt(100_000))
            1 -> JsonPrimitive(dice.nextBoolean())
            2 -> JsonPrimitive(line())
            3 -> JsonPrimitive(address())
            4 -> buildJsonArray { repeat(dice.nextInt(3)) { add(value(depth + 1)) } }
            else -> things(depth + 1)
        }
        fun things(depth: Int = 0) = buildJsonObject { repeat(dice.nextInt(1, 5)) { put(one(name(), "text", "content", "items", "outcome", "output", "quote", "url"), value(depth)) } }
    }

    private fun compare(what: String, seeds: IntRange, make: (Texts) -> String, before: (String) -> String, now: (String) -> String, allowed: (given: String, old: String, new: String) -> Boolean = { _, _, _ -> false }) {
        var hidden = 0
        var more = 0
        for (seed in seeds) {
            val given = make(Texts(seed))
            val old = before(given)
            val new = now(given)
            if (Redactor.MASK in new) hidden++
            if (old == new) continue
            if (allowed(given, old, new)) more++ else assertEquals("$what $seed: $given", old, new)
        }
        assertTrue("$what: only $hidden with something to hide", hidden > seeds.count() / 20)
        assertTrue("$what: $more differ", more < seeds.count() / 10)
    }

    @Test fun textsKeepTheSameWords() {
        compare("text", 0 until 40_000, { it.line() }, Before::text, Redactor::text) { given, _, _ -> ODD_BORDER.containsMatchIn(given) }
        compare("evidence", 0 until 40_000, { it.line() }, Before::evidence, Redactor::evidence) { given, _, _ -> ODD_BORDER.containsMatchIn(given) }
    }

    @Test fun webDataHidesTheSameValues() {
        val signed = Regex("[A-Za-z0-9_]eyJ|\"\\s*:\\s*\"\\s*[,\\]}]|" + ODD_BORDER.pattern)
        compare("address", 0 until 30_000, { it.address() }, { Before.network(url = it).url!! }, { Redactor.network(url = it).url!! }) { given, _, _ -> signed.containsMatchIn(given) }
        compare("body", 0 until 30_000, { if (it.dice.nextBoolean()) it.form() else it.things().toString() }, { Before.network(body = it).body!! }, { Redactor.network(body = it).body!! }) { given, _, _ -> signed.containsMatchIn(given) }
        compare("page", 0 until 30_000, { it.things().toString() }, Before::pageData, Redactor::pageData) { given, _, _ -> signed.containsMatchIn(given) }
        for (name in listOf("token", "tokenizer", "XSRFToken", "xsrfToken", "apiKey", "API_KEY", "x-access-key", "accesskey", "key", "sid2", "side", "Pin code", "pinned", "", "ключ", "client.secret", "passWord", "pass-word"))
            assertEquals(name, Before.secretName(name), Redactor.secretName(name))
    }

    @Test fun argumentsAndResultsOfEveryToolAreTheSame() {
        for (verb in Verb.entries + null) for (seed in 0 until 400) {
            val texts = Texts(seed)
            val given = buildJsonObject {
                for ((k, v) in texts.things()) put(k, v)
                put(texts.one("text", "code", "command", "query", "content"), JsonPrimitive(texts.line()))
                put("commands", buildJsonArray { add(buildJsonObject { put("op", JsonPrimitive(texts.one("type", "tap"))); put("text", JsonPrimitive("private")) }); add(texts.value(3)) })
                for (list in listOf("memories", "items", "notes", "turns")) if (texts.dice.nextBoolean()) put(list, buildJsonArray { add(texts.things(3)); add(texts.value(4)); add(buildJsonObject { put("notice", JsonPrimitive(true)); put("outcome", JsonPrimitive("private")); put("sender", JsonPrimitive("x")) }) })
                if (texts.dice.nextBoolean()) put("notice", JsonPrimitive(texts.dice.nextBoolean()))
            }
            if (ODD_BORDER.containsMatchIn(given.toString())) continue
            for (secret in listOf(true, false)) if (verb != Verb.Script)
                assertEquals("$verb $seed", Before.args(verb, given.toString(), secret), Redactor.args(verb, given.toString(), secret))
            assertEquals("$verb $seed", Before.result(verb, given), Redactor.result(verb, given))
        }
        for (verb in Verb.entries) for (broken in listOf("", "{", "[1]", "null", "{\"text\":\"a", "7")) assertEquals("$verb $broken", Before.args(verb, broken, true), Redactor.args(verb, broken, true))
    }

    private fun script(code: String, args: (Verb?, String, Boolean) -> String) =
        Json.parseToJsonElement(args(Verb.Script, buildJsonObject { put("code", JsonPrimitive(code)) }.toString(), false)).jsonObject["code"]!!.jsonPrimitive.content

    @Test fun plainScriptsLookTheSame() {
        for (seed in 0 until 5_000) {
            val texts = Texts(seed)
            val code = List(texts.dice.nextInt(1, 8)) {
                texts.one("const a = 'x y'", "f(\"it's\")", "if (a > 1) { b = '' }", "g(`t`)", "`a \${b} c`", "x = 'a\\'b'", "let c = \"\\\\\"", "return 12 / 4", "y = `a \${f('p')} b`", "``")
            }.joinToString("; ")
            assertEquals(code, script(code, Before::args), script(code, Redactor::args))
        }
    }

    /** The old rules lost count at a single quote in a comment or a pattern and then showed the next text. */
    @Test fun aQuoteInACommentDoesNotUncoverTheNextText() {
        for (code in listOf("// don't\nlogin('private')", "/* it's */ login('private')", "a.replace(/'/g, ''); login('private')", "x.match(/[/']/); login(\"private\")", "`\${ `private` } private`", "return /'/.test('private')", "login('private\nnext()", "f(`\${a['private']}`)")) {
            val shown = script(code, Redactor::args)
            assertFalse("$code -> $shown", "private" in shown)
            assertTrue(shown, Redactor.MASK in shown)
        }
        assertEquals("a / b; c('***') / 2", script("a / b; c('x') / 2", Redactor::args))
        assertEquals("// don't\nlogin('***')", script("// don't\nlogin('private')", Redactor::args))
    }

    @Test fun keysOfMoreServicesAreHidden() {
        for (start in listOf("github_pat_", "glpat-", "xoxb-", "xapp-", "sk_live_", "gsk_", "hf_", "xai-", "ya29.")) {
            val key = start + "a1b2c3d4e5f6g7h8i9j0k1l2"
            assertEquals("key: *** end", Redactor.text("key: $key end"))
            assertTrue(Redactor.KEYS.any { it.matches(key) })
        }
        assertEquals("***", Redactor.text("AKIA" + "ABCDEFGH12345678"))
    }

    @Test fun jsonInsideJsonAndCutJsonAreHidden() {
        assertEquals("""{"data":"{\"token\":\"***\",\"n\":1}"}""", Redactor.pageData("""{"data":"{\"token\":\"private\",\"n\":1}"}"""))
        assertFalse("private" in Redactor.pageData("""{"data":"{\"token\":\"private\",\"n\":1}"}"""))
        assertTrue("\\\"n\\\":1" in Redactor.pageData("""{"data":"{\"token\":\"private\",\"n\":1}"}"""))
        assertFalse("private" in Redactor.pageData("""{"a":1,"password":"private and mo"""))
        assertEquals("""{"password":"***","a":[1]}""", Redactor.pageData("""{"password":"private","a":[1]}"""))
    }

    @Test fun longInputTakesNoTimeAndNoDepth() {
        val long = "x".repeat(200_000)
        val quotes = "\"".repeat(50_000) + "\\\":\\\"".repeat(30_000) + "\":\"".repeat(30_000)
        val started = System.nanoTime()
        script("f('$long'); g(`$long`)", Redactor::args)
        for (text in listOf("{\"token\":\"$long\"}", quotes, "eyJ-".repeat(50_000), "1 ".repeat(100_000) + "code", "${'$'}{".repeat(50_000))) {
            Redactor.pageData(text)
            Redactor.evidence(text)
            script("`$text", Redactor::args)
        }
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("$ms ms", ms < 5_000)
    }

    private companion object {
        /** `\b` saw no border here, so the key stayed. */
        val ODD_BORDER = Regex("[^\\x00-\\x7F](?:sk-|AIza|AQ|gh|Bearer|eyJ)|_(?:sk-|AIza|AQ|gh|Bearer)")
    }
}
