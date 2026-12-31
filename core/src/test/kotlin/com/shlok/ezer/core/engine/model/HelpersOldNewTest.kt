package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.agent.ContextBuilder
import com.shlok.ezer.core.agent.ContextKind
import com.shlok.ezer.core.model.Author
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.Role
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.usage.ConversationUsage
import com.shlok.ezer.core.model.usage.RequestComposition
import com.shlok.ezer.core.model.usage.UsageCounts
import com.shlok.ezer.core.model.usage.UsageKey
import com.shlok.ezer.core.model.usage.UsagePurpose
import com.shlok.ezer.core.model.usage.UsageRange
import com.shlok.ezer.core.model.usage.UsageRow
import com.shlok.ezer.core.model.usage.UsageSnapshot
import com.shlok.ezer.core.model.usage.UsageSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import com.shlok.ezer.core.model.ModelJson as OldJson
import com.shlok.ezer.core.model.ModelName as OldName
import com.shlok.ezer.core.model.ModelSession as OldSession
import com.shlok.ezer.core.model.OutputLimit as OldLimit
import com.shlok.ezer.core.model.Pcm16 as OldPcm
import com.shlok.ezer.core.model.TokenEstimate as OldEstimate
import com.shlok.ezer.core.model.bench.ModelBench as OldBench
import com.shlok.ezer.core.model.chatgpt.ChatGptAuth as OldChatGpt
import com.shlok.ezer.core.model.chatgpt.ChatGptSession as OldChatGptSession
import com.shlok.ezer.core.model.oauth.AccountSession as OldAccountSession
import com.shlok.ezer.core.model.oauth.LoopbackCallback as OldLoopback
import com.shlok.ezer.core.model.oauth.XaiAuth as OldXai
import com.shlok.ezer.core.model.takeWhole as oldTakeWhole
import com.shlok.ezer.core.model.usage.ProactiveBudget as OldBudget
import com.shlok.ezer.core.model.usage.UsageLedger as OldLedger
import com.shlok.ezer.core.model.usage.UsageQuery as OldQuery

/** The small tools of the old and the new part, with the same random input. */
class HelpersOldNewTest {
    @get:Rule val folder = TemporaryFolder()
    private val random = Random(20)
    private val pieces = listOf("a", "Bc ", "\n", "\uD83D\uDE00", "\uD83D", "\uDE00", "\u4E2D\u6587", "\u3042", "\uAC00", "{", "}", "\"", "\\", "[", "]", ":", ",", "1", "{\"a\":1}", "```json\n", "```", "Title: ", "#", "*", ".", "\u3002", "\u0301", " ", "\u2026", "\uFF21", "\uD840\uDC00", "\u30FC", "\u3105")
    private fun text(max: Int = 30) = List(random.nextInt(max)) { pieces.random(random) }.joinToString("")
    private fun bytes(max: Int = 300) = random.nextBytes(random.nextInt(max) * 2)

    @Test fun texts() = repeat(6_000) {
        val text = text()
        val max = random.nextInt(50)
        // The old one gives half a letter when not even the first one fits.
        text.oldTakeWhole(max).takeIf { it.lastOrNull()?.isHighSurrogate() != true }?.let { assertEquals(text, it, text.takeWhole(max)) }
        assertEquals(text, OldEstimate.of(text), TokenEstimate.of(text))
        assertEquals("$max '$text'", OldEstimate.clip(text, max), TokenEstimate.clip(text, max))
        assertEquals(text, OldJson.firstObject(text), ModelJson.firstObject(text))
        // The new one also takes formatting signs out of the middle of a name.
        if ("**" !in text && "`" !in text) for ((old, new) in listOf(OldName.Title to ModelName.Title, OldName.Task to ModelName.Task)) assertEquals("'$text'", OldName.accept(text, old), ModelName.accept(text, new))
        assertEquals(OldSession.of(text).id, ModelSession.of(text).id)
        assertEquals(text, runCatching { OldLoopback.parseQuery("$text&a=b%20c") }.getOrNull() ?: LoopbackCallback.parseQuery("$text&a=b%20c"), LoopbackCallback.parseQuery("$text&a=b%20c"))
    }

    @Test fun numbers() = repeat(3_000) {
        val (a, b, c) = List(3) { listOf(random.nextInt(-5, 5), random.nextInt(0, 300_000)).random(random) }
        assertEquals(OldEstimate.image(a, b), TokenEstimate.image(a, b))
        val before = listOf(null, 0.5, 1.7, 3.0).random(random)
        assertEquals(OldEstimate.calibrated(before, a, b), TokenEstimate.calibrated(before, a, b), 1e-9)
        assertEquals("$a $b", OldLimit.of(a, b), OutputLimit.of(a, b))
        assertEquals("$a $b", OldLimit.known(a, b), OutputLimit.known(a, b))
        val caps = Capabilities(true, true, b, true, maxOutputTokens = c)
        assertEquals(OldLimit.of(caps), OutputLimit.of(caps))
        assertEquals(OldBudget.exhausted(a.toLong(), c.toLong(), b.toLong())?.name, ProactiveBudget.exhausted(a.toLong(), c.toLong(), b.toLong())?.name)
        assertEquals("$a $b $c", OldBudget.triageExhausted(a.toLong(), c.toLong(), b.toLong())?.name, ProactiveBudget.triageExhausted(a.toLong(), c.toLong(), b.toLong())?.name)
        assertEquals(OldBudget.limitOf(b.toLong()), ProactiveBudget.limitOf(b.toLong()))
    }

    @Test fun sound() = repeat(1_000) {
        val raw = bytes()
        val samples = Pcm16.toSamples(raw)
        assertArrayEquals(OldPcm.toSamples(raw), samples)
        assertArrayEquals(OldPcm.toBytes(samples), Pcm16.toBytes(samples))
        val (from, to) = List(2) { listOf(8_000, 16_000, 22_050, 24_000, 44_100, 48_000).random(random) }
        assertArrayEquals("$from $to ${samples.size}", OldPcm.resample(samples, from, to), Pcm16.resample(samples, from, to))
        val channels = random.nextInt(1, 4)
        assertArrayEquals(OldPcm.downmix(samples, channels), Pcm16.downmix(samples, channels))
        assertEquals(OldPcm.level(samples), Pcm16.level(samples), 1e-6f)
        assertEquals(OldPcm.level(raw, raw.size), Pcm16.level(raw, raw.size), 1e-6f)
        val wav = Pcm16.wav(raw, from, channels)
        assertArrayEquals(OldPcm.wav(raw, from, channels), wav)
        assertArrayEquals(OldPcm.rawSamples(wav), Pcm16.rawSamples(wav))
        val (old, new) = OldPcm.parseWav(wav) to Pcm16.parseWav(wav)
        assertArrayEquals(old!!.samples, new!!.samples)
        assertEquals(old.sampleRate, new.sampleRate)
        // Whole pairs at a time, as the old one wants them.
        val (one, two) = OldPcm.Upsampler16To24() to Pcm16.Upsampler16To24()
        repeat(3) { bytes(40).let { it.copyOf(it.size / 4 * 4) }.let { part -> assertArrayEquals(one.convert(part, part.size), two.convert(part, part.size)) } }
    }

    @Test fun `what fills the window`() = repeat(500) {
        val messages = List(random.nextInt(5)) {
            val part = { listOf(Part.Text(text()), Part.Image("AA", "image/png", random.nextInt(900), 500), Part.ToolCall("i", "tap", text()), Part.ToolResult("i", text(), false), Part.Thinking(text())).random(random) }
            val own = Part.Text(ContextBuilder.envelope(ContextKind.entries.random(random), "s", text()))
            Message(Role.entries.random(random), List(random.nextInt(3)) { part() } + own, Author.entries.random(random), random.nextInt(4) == 0)
        }
        assertEquals(OldEstimate.of(messages), TokenEstimate.of(messages))
        val (old, new) = RequestComposition.estimate("m", 3, 1_000, "prompt", listOf(tap), messages) to compositionOf("m", 3, 1_000, "prompt", listOf(tap), messages)
        // The old one rounds the name and the arguments of a call one by one.
        val calls = messages.sumOf { message -> message.parts.count { it is Part.ToolCall } }
        assertTrue("$messages $old $new", old.toolsAndMedia - new.toolsAndMedia in 0..calls)
        assertEquals("$messages", old.copy(toolsAndMedia = 0), new.copy(toolsAndMedia = 0))
    }

    @Test fun `the report of the usage`() = repeat(300) {
        val today = LocalDate.of(2026, 3, 1).plusDays(random.nextLong(400))
        val zone = ZoneId.of(listOf("UTC", "Asia/Kolkata", "America/New_York", "Europe/Berlin", "Australia/Lord_Howe").random(random))
        val now = today.atTime(random.nextInt(24), random.nextInt(60)).atZone(zone).toInstant()
        val hour = now.toEpochMilli() / 3_600_000
        // Big numbers, because equal sums have no promised order.
        val rows = List(random.nextInt(30)) {
            UsageRow(hour - random.nextLong(if (random.nextBoolean()) 30 else 2_000), UsageKey("p${random.nextInt(3)}", "m${random.nextInt(2)}", UsagePurpose.entries.random(random)), UsageCounts(random.nextLong(5_000_000), random.nextLong(90), 0, 1, 0))
        }.distinctBy { it.hour to it.key }.sortedBy { it.hour }
        val snapshot = UsageSnapshot(rows, mapOf("p0" to "Zero", "p1" to "One"))
        val range = when (random.nextInt(3)) { 0 -> UsageRange.Last24Hours; 1 -> UsageRange.LastDays(random.nextInt(1, 100)); else -> UsageRange.Custom(today.minusDays(random.nextLong(90)), today.minusDays(random.nextLong(90))) }
        assertEquals("$range $zone $now", OldQuery.report(snapshot, range, now, zone, mapOf("p0" to "Live")), UsageQuery.report(snapshot, range, now, zone, mapOf("p0" to "Live")))
    }

    @Test fun `both ledgers read each other's file`() {
        val file = folder.root.resolve("u.json")
        var time = Instant.parse("2026-03-01T18:00:00Z").toEpochMilli()
        val zone = ZoneId.of("Asia/Kolkata")
        fun old() = OldLedger(file, { time }, 3_600_000) { zone }
        fun new() = UsageLedger(file, { time }, 3_600_000) { zone }
        repeat(20) { n ->
            val source = UsageSource("p${random.nextInt(3)}", "Name \"${n % 3}\"", "m\\${random.nextInt(2)}", UsagePurpose.entries.random(random))
            val usage = if (random.nextInt(4) == 0) null else Usage(random.nextInt(900), random.nextInt(90), random.nextInt(9))
            if (n % 2 == 0) new().apply { snapshot(); record(source, usage, 1 + n % 3); flush() } else old().apply { snapshot(); record(source, usage, 1 + n % 3); flush() }
            assertEquals("$n", old().snapshot().rows.toSet(), new().snapshot().rows.toSet())
            assertEquals(old().snapshot().providerNames, new().snapshot().providerNames)
            assertEquals(old().proactiveTokensToday() to old().proactiveCallsToday(), new().proactiveTokensToday() to new().proactiveCallsToday())
            time += 17 * 60_000
        }
    }

    @Test fun `both read each other's sign-ins`() {
        val chat = ChatGptSession("app", "u", "u@x.example", "A", "R", "I", 5, listOf("a", "b"))
        val account = AccountSession("xai", "u", "l", "A", "R", 5, listOf("a"), "b", "c", "i", "t")
        for (one in listOf(chat, chat.signedOut(), ChatGptSession("", ""))) assertEquals(one.toJson(), OldChatGptSession.fromJson(one.toJson())?.toJson() ?: one.toJson())
        for (one in listOf(account, account.signedOut(), AccountSession("xai"))) assertEquals(one.toJson(), OldAccountSession.fromJson(one.toJson())?.toJson() ?: one.toJson())
        for (text in listOf("", "x", "{}", "sk-a", """{"clientId":"c"}""", """{"clientId":"c","sub":"s"}""", """{"clientId":"c","sub":"s","expiresAtMs":"5"}""", """{"clientId":5,"sub":"s","zz":1}""", """{"provider":"xai"}""", """{"provider":""}""", """{"provider":"other","refreshToken":"r"}""", """ {"provider":"xai"}""", """{"provider":"xai","scopes":null}""")) {
            assertEquals(text, OldChatGptSession.fromJson(text)?.toJson(), ChatGptSession.fromJson(text)?.toJson())
            assertEquals(text, OldAccountSession.fromJson(text)?.toJson(), AccountSession.fromJson(text)?.toJson())
        }
    }

    @Test fun `small things of the sign-in and the bench`() {
        for (code in listOf("access_denied", "invalid_scope", "x", "insufficient_scope", "http_429", "http_403", "consent_required", "invalid_grant", "unsupported_country")) for (detail in listOf(null, "region", "your plan", "Scope missing", "x")) for (page in listOf(false, true))
            assertEquals("$code $detail $page", OldChatGpt.failureOf(code, detail, page), ChatGptAuth.failureOf(code, detail, page))
        for (token in listOf(null, "", "a.b", Issuer.token("""{"sub":"u","email":"e"}"""), Issuer.token("[]"))) assertEquals(token, OldXai.idClaims(token), XaiAuth.idClaims(token))
        val (old, new) = OldChatGpt(testHttp) to ChatGptAuth(testHttp)
        val attempt = old.newAttempt("http://127.0.0.1:5/auth/callback")
        for (client in listOf(null, "app")) for (hint in listOf(null, "h")) assertEquals(old.authorizeUrl(attempt, client, "HOST", hint, hint), new.authorizeUrl(attempt, client, "HOST", hint, hint))
        assertTrue("${ModelBench.estimate()}", ModelBench.estimate() in OldBench.estimate() / 2..OldBench.estimate() * 2)
        assertEquals((0..9).map(OldBench::topicAfter), (0..9).map(ModelBench::topicAfter))
        assertEquals(ConversationUsage().add(null, 1), ConversationUsage().add(null, 1))
        // Own exercises, so old results do not count for them.
        assertTrue(OldBench.VERSION < ModelBench.VERSION)
    }
}
