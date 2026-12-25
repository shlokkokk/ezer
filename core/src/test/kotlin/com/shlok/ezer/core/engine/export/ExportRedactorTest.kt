package com.shlok.ezer.core.engine.export

import com.shlok.ezer.core.export.RedactionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ExportRedactorTest {
    private fun secrets(text: String) = ExportRedactor.apply(text, RedactionLevel.Secrets)
    private fun pii(text: String) = ExportRedactor.apply(text, RedactionLevel.SecretsAndPii)

    @Test fun keysAndTokensAreHiddenAtEveryLevel() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0In0.abcDEF123456"
        val keys = listOf(
            "sk-1234567890abcdefgh", "AIza" + "x1".repeat(17), "AQ." + "a1".repeat(12), "ghp_" + "a1".repeat(12), "github_pat_" + "a1".repeat(12), "AKIA1234567890ABCDEF",
            "xoxb-123456789012-abcdef", "sk_live_" + "a1".repeat(9), "glpat-" + "a1".repeat(10), "hf_" + "a1".repeat(12), jwt,
        )
        for (key in keys) for (around in listOf("" to "", "key: " to " end", "(" to ")", "\u5bc6\u94a5" to "\u3002", "key_" to "", "\"" to "\"", "=" to "&x=1")) {
            for (level in RedactionLevel.entries) {
                val out = ExportRedactor.apply(around.first + key + around.second, level)
                assertFalse("$level $out", key in out || key.drop(6) in out)
            }
        }
    }

    @Test fun passwordsAreHiddenByTheirName() {
        val expected = mapOf(
            "password: hunter2" to "password: ***",
            "**Password:** `hunter2` is it" to "**Password:** `***` is it",
            "my password = hunter2, really" to "my password = ***, really",
            """{"password":"hun\"ter2","a":1}""" to """{"password":"***","a":1}""",
            """{\"password\":\"hunter2\",\"a\":1}""" to """{\"password\":\"***\",\"a\":1}""",
            "DB_PASSWORD=hunter2\nA=1" to "DB_PASSWORD=***\nA=1",
            "https://a.b/?access_token=abc&x=1" to "https://a.b/?access_token=***&x=1",
            "https://me:hunter2@a.b/c" to "https://***@a.b/c",
            "Authorization: Basic aGk6aHVudGVy" to "Authorization: ***",
            "authorization: bearer abc123def456" to "authorization: ***",
            "use bearer abc123def456" to "use bearer ***",
            "Cookie: a=1; sid=2\nnext" to "Cookie: ***\nnext",
            "OTP: 482913" to "OTP: ***",
            "password='open\ndon't" to "password='***\ndon't",
            "a cookie: chocolate" to "a cookie: chocolate",
        )
        for ((from, to) in expected) assertEquals(from, to, secrets(from))
        val pem = "a\n-----BEGIN RSA PRIVATE KEY-----\nMIIabc\n-----END RSA PRIVATE KEY-----\nb"
        assertEquals("a\n***\nb", secrets(pem))
        assertEquals("a\n***", secrets(pem.substringBefore("\n-----END")))
        assertEquals("quoted ***\u2026", secrets("quoted sk-12345\u2026"))
    }

    @Test fun textWithoutSecretsIsTheSameObject() {
        for (text in listOf(
            "", "Plain words, 12:30, 3.14, 2026-12-25.", "Forgot your password? Reset it", "tokens: 12345678", "val password = readPassword()", "password: null",
            "-----BEGIN CERTIFICATE-----\nabc\n-----END CERTIFICATE-----", "a@b", "the token: small", "PIN: 110001", "a.b.c", "Bearers of 12345678 gifts",
        )) {
            assertSame(text, secrets(text))
            assertSame(text, pii(text))
        }
    }

    @Test fun personalDataIsHiddenWhole() {
        for (text in listOf(
            "9876543210", "98765 43210", "09876543210", "919876543210", "+91 98765-43210", "(415) 555-0123", "2345 6789 0123", "415-555-0123", "415.555.0123", "+1.415.555.0123",
            "13812345678", "022 2345 6789", "07911 123456", "4111 1111 1111 1111", "4111111111111111", "3782 822463 10005", "06 12 34 56 78", "+44 20 7946 0958", "98765\u00a043210", "98765\u201143210",
            "\u096f\u096e\u096d\u096c\u096b\u096a\u0969\u0968\u0967\u0966", "alice@example.com", "a%40b.com", "m\u00fcller@example.de", "first.last+tag@mail.example.co.uk",
            "/data/user/0/com.x/files/a", "/data/data/com.x", "/storage/emulated/0", "/storage/emulated/0/DCIM/a.jpg", "/sdcard/My Files/a.txt", "/storage/1A2B-3C4D/x",
        )) {
            assertEquals(text, "***", pii(text))
            assertEquals(text, "see *** ok", pii("see $text ok"))
            assertEquals("Only on request", text, secrets(text))
        }
        assertEquals("""{"path":"***","n":1}""", pii("""{"path":"/sdcard/My Big Files/a","n":1}"""))
        assertEquals("\u8054\u7cfb***\u8c22\u8c22", pii("\u8054\u7cfbalice@example.com\u8c22\u8c22"))
    }

    @Test fun otherNumbersStay() {
        for (text in listOf(
            "order 1766564000 done", "took 9876.5432109 s", "id 98765432101234", "2026-12-25 10:30:00", "05-12-2026 10:30", "192.168.100.200", "1766564000000", "1,234,567,890",
            "v1.2.3", "12 34 56", "/workspace/a.txt", "100 200 300",
        )) assertEquals(text, text, pii(text))
    }

    @Test fun doingItTwiceChangesNothing() {
        val parts = listOf("password: ", "x1y2z3", " sk-1234567890abcdefgh", " ", "\n", "\"", "\\\"", "+91 ", "98765 ", "43210", "a@b.com", "/sdcard/", "***", "eyJ", ".", "-", "token=", "&", "(", ")", "1", "\ud83d\ude00", "\ud83d")
        val random = Random(3)
        repeat(20_000) {
            val text = buildString { repeat(random.nextInt(14)) { append(parts.random(random)) } }
            val once = pii(text)
            assertFalse(text, "1234567890abcdefgh" in once || "a@b.com" in once)
            assertFalse(text, "1234567890abcdefgh" in pii(once))
        }
    }

    @Test fun longTextTakesNoLongTime() {
        val size = 200_000
        fun long(part: String, before: String = "", after: String = "") = before + part.repeat(size / part.length) + after
        val texts = listOf(
            long("a."), long("b.", "a@"), long("a@"), long("a@b."), long("-", after = "@"), long("a", after = "@b"), long("a@b.co1"), long("@"), long("."), long("%40"),
            long("1"), long("1 ", "+"), long("+1 "), long("(", "+1"), long("+1234567("), long("91-"), long("2345-"), long("234 5678 "), long("(234) "), long("/sdcard/"), long("/sdcard/ a "), long("/data/user/"),
            long("\"/sdcard/a "), long(" ", "Bearer "), long("bearer "), long("sk-"), long("sk-a "), long("AIza"), long("AQ."), long("ghp_"), long("eyJ-"), long("eyJaaaaaaaa."), long("eyJaaaaaaaa-", after = ".b"),
            long("password"), long("password "), long(" ", "password"), long("password="), long("password=\""), long("password='\""), long("password:\\\""), long("\\", "password:"), long("cookie: "), long("cookie:a "),
            long("authorization: basic "), long("://a:"), long("://"), long("-----BEGIN "), long("-----BEGIN PRIVATE KEY"), long("-----BEGIN X PRIVATE KEY-----"), long("0 "), long("12 "),
        )
        for (text in texts) {
            var done = false
            // A pattern that goes back again and again cannot be stopped, so it runs on the side.
            Thread { pii(text); done = true }.apply { isDaemon = true; start(); join(4_000) }
            assertTrue("slow: ${text.take(24)}", done)
        }
    }

    @Test fun anOrdinaryLongTextIsQuick() {
        val text = "Note: the answer = 42, see https://a.b/c?x=1 at 12:30 or write to me@home.\n{\"id\": 12, \"name\": \"Rome\"}\n".repeat(20_000)
        val start = System.nanoTime()
        assertSame(text, pii(text))
        val seconds = (System.nanoTime() - start) / 1_000_000_000
        assertTrue("$seconds s", seconds < 8)
    }

    @Test fun aHiddenFileNameKeepsItsEnding() {
        val pii = RedactionLevel.SecretsAndPii
        assertEquals("***.pdf", ExportRedactor.fileName("alice@example.com.pdf", pii))
        assertEquals("***.pdf", ExportRedactor.fileName("alice@example.pdf", pii))
        assertEquals("***", ExportRedactor.fileName("alice@example.com", pii))
        assertEquals("***.png", ExportRedactor.fileName("sk-1234567890abcdefgh.png", RedactionLevel.Secrets))
        assertEquals("plan.pdf", ExportRedactor.fileName("plan.pdf", pii))
    }

    @Test fun anAddressLosesItsSecretsButNotTheirNames() {
        assertEquals("https://a.b/c?token=***&x=1", ExportRedactor.url("https://a.b/c?token=abc&x=1", RedactionLevel.Secrets))
    }
}
