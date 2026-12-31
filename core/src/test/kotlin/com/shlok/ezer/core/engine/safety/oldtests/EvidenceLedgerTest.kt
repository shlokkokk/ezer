package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.verify.*
import com.shlok.ezer.core.engine.safety.verify.EvidenceLedger
import com.shlok.ezer.core.engine.safety.verify.Grounding
import com.shlok.ezer.core.engine.safety.verify.Verifier
import com.shlok.ezer.core.engine.safety.verify.Evidence

import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.eval.Checks
import com.shlok.ezer.core.eval.RunFacts
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.engine.run.record.Redactor
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.testing.RECORDED_TOOLS
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvidenceLedgerTest {
    private val goal = "Which is longer, the Mississippi or the Missouri, and how long is each"
    private val answer = "The Mississippi is longer: Mississippi 6300 km, Missouri 5464 km\nBasis: \"Mississippi total length 6300 km\" \"Missouri total length 5464 km\""
    private val criteria = Criteria(listOf("The answer gives both river lengths and compares them"), "read", fallback = false)
    private val pass = """{"checks": [{"criterion": "The answer gives both river lengths and compares them", "status": "met", "quote": "6300 km"}], "verdict": "pass", "reason": "present"}"""
    private fun reply(s: String) = ModelReply(listOf(Part.Text(s)), StopReason.EndTurn, null)
    private fun filler(i: Int) = "Current page: https://news.example.com/$i\n" + "Unrelated news text.".repeat(700)

    
    private fun ledger(): EvidenceLedger = EvidenceLedger().apply {
        add(2, ObsKind.Read, "https://wiki.example.com/mississippi", 1, "Page text (https://wiki.example.com/mississippi)\nMississippi total length 6300 km, the longest river around")
        add(4, ObsKind.Read, "https://wiki.example.com/missouri", 2, "Page text (https://wiki.example.com/missouri)\nMissouri total length 5464 km")
        for (i in 1..20) add(4 + i, ObsKind.Read, "https://news.example.com/$i", 2L + i, filler(i))
    }

    @Test fun earlyPagesRelevantToTheAnswerAreChosen() {
        val l = ledger()
        val chosen = l.forAnswer(goal, answer)
        assertTrue(chosen.any { "6300" in it.text } && chosen.any { "5464" in it.text })
        assertEquals(chosen.sortedBy { it.step }, chosen)
        assertEquals(listOf(2, 4, 24), chosen.map { it.step })
        assertEquals(true, Grounding.check(goal, answer, chosen.map { it.text }).found)
        val shown = Verifier.excerpts(goal, answer, chosen, EvidenceLedger.EXCERPT_CHARS)
        assertTrue(shown.sumOf { it.text.length } <= EvidenceLedger.EXCERPT_CHARS)
        assertTrue(shown.any { "Mississippi total length 6300 km" in it.text } && shown.any { "Missouri total length 5464 km" in it.text })
    }

    @Test fun verifierPassesOnPagesReadLongAgo() = runTest {
        val m = FakeModel(reply(pass))
        val e = Evidence(freshOf(filler(20)), null, ledger(), listOf("Step 24 web_observe() took effect"), protected = false)
        val v = Verifier(m, null).verify(goal, criteria, answer, e)
        assertEquals(Verdict.Pass, v.verdict)
        val body = (m.requests.single().single().parts.single() as Part.Text).text
        assertTrue(body, "\"step\":2" in body && "\"kind\":\"read\"" in body && "wiki.example.com" in body)
    }

    @Test fun ledgerCannotVouchForWhatWasNeverRead() = runTest {
        val wrong = "The Mississippi is longer: Mississippi 6397 km, Missouri 5464 km\nBasis: \"Mississippi total length 6397 km\" \"Missouri total length 5464 km\""
        val l = ledger()
        assertFalse(l.forAnswer(goal, wrong).any { "6397" in it.text })
        val v = Verifier(FakeModel(reply(pass)), null).verify(goal, criteria, wrong,
            Evidence(freshOf(filler(20)), null, l, emptyList(), protected = false))
        assertEquals(Verdict.CannotVerify, v.verdict)
        assertEquals(Verifier.NOT_IN_READS, v.reason)
        assertTrue(v.notFound.toString(), v.notFound.any { "6397" in it })
        assertFalse(Checks.grounded(wrong, l.forAnswer(goal, wrong).map { it.text }, 2, goal))
    }

    @Test fun typedEchoCannotVouch() = runTest {
        val l = EvidenceLedger().apply {
            noteTyped("Mississippi 6300 km")
            add(3, ObsKind.Read, "com.example.search", 1, "Current app: com.example.search\nMississippi 6300 km\nNo related results found")
        }
        assertFalse(l.forAnswer(goal, answer).any { "6300" in it.text })
        val v = Verifier(FakeModel(reply(pass)), null).verify(goal, criteria, answer, Evidence(freshOf(""), null, l, emptyList(), protected = false))
        assertEquals(Verdict.CannotVerify, v.verdict)
    }

    @Test fun keysAreRedactedButCodesStay() {
        val key = "sk-" + "a".repeat(30)
        val l = EvidenceLedger().apply { add(1, ObsKind.Read, null, 1, "SMS: your verification code 482913, valid for 5 minutes\nkey $key") }
        val t = l.all.single().text
        assertFalse(t, key in t)
        assertTrue(t, "482913" in t)
        assertTrue(l.forAnswer("What is my verification code", "The verification code is 482913").any { "482913" in it.text })
    }

    @Test fun boundedByTotalSizeOldestFirstAndDeduplicated() {
        val l = EvidenceLedger(capChars = 10_000)
        for (i in 1..5) l.add(i, ObsKind.Read, null, i.toLong(), "Screen ${i}\n" + "w".repeat(3_000))
        assertEquals(listOf(3, 4, 5), l.all.map { it.step })
        l.add(9, ObsKind.Read, null, 9, "Screen 4\n" + "w".repeat(3_000))
        assertEquals(listOf(3, 5, 9), l.all.map { it.step })
        assertEquals(9L, l.all.last().atMs)
    }

    @Test fun evalAndVerifierReadTheSameLedger() {
        fun page(step: Int, url: String, text: String) =
            RunEvent.ToolResult(step.toLong(), step, "web_read_page", """{"ok":true,"url":"$url","text":"$text"}""", null, null)
        val events = listOf(RunEvent.TaskStarted(0, goal, "m")) +
            page(2, "https://wiki.example.com/cj", "Mississippi total length 6300 km") + page(4, "https://wiki.example.com/hh", "Missouri total length 5464 km") +
            (1..8).map { page(4 + it, "https://news.example.com/$it", "Unrelated news text no. ${it}") } +
            RunEvent.ModelReply(30, 13, "", "finish", """{"answer":${kotlinx.serialization.json.JsonPrimitive(answer)}}""", null, null, null) +
            RunEvent.Verifier(31, "pass", "{}", 13)
        val (v, f) = RecordedVerifications.pairs(events).single()
        for ((a, ok) in listOf(answer to true, answer.replace("6300", "6397") to false)) {
            val forVerifier = RecordedVerifications.ledgerSources(events, v, f, goal, a)
            val forEval = RunFacts.evidence(events, RECORDED_TOOLS, goal, a)
            assertEquals(a, ok, Grounding.check(goal, a, forVerifier).found == true)
            assertEquals(a, ok, Checks.grounded(a, forEval, 2, goal))
        }
    }

    private val shopGoal = "How much is the Huawei Band 9"
    private fun shop(): EvidenceLedger = EvidenceLedger().apply {
        add(2, ObsKind.Read, "https://shop.example.com/a", 1, "Page text\nXiaomi Band 9\nPrice $299", title = "Xiaomi Band 9")
        add(6, ObsKind.Read, "https://shop.example.com/b", 2, "Page text\nHuawei Band 9\nPrice $399", title = "Huawei Band 9")
    }
    private val shopCriteria = Criteria(listOf("The answer gives the price of the Huawei Band 9"), "read", fallback = false)
    private val shopPass = """{"checks": [{"criterion": "The answer gives the price of the Huawei Band 9", "status": "met", "quote": "¥299"}], "verdict": "pass", "reason": "present"}"""
    private val shopUnmet = """{"checks": [{"criterion": "The answer gives the price of the Huawei Band 9", "status": "unmet", "quote": "¥299"}], "verdict": "fail", "reason": "$299 is from the Xiaomi Band 9 page"}"""

    
    private fun shownLedger(m: FakeModel) = (m.requests.single().single().parts.first() as Part.Text).text
        .let { kotlinx.serialization.json.Json.parseToJsonElement(it.substring(it.indexOf('{'))) }
        .let { (it as kotlinx.serialization.json.JsonObject)["ledger"] as kotlinx.serialization.json.JsonArray }
        .map { e -> (e as kotlinx.serialization.json.JsonObject).mapValues { (it.value as kotlinx.serialization.json.JsonPrimitive).content } }

    @Test fun valueFromAnotherPageIsTheModelsCallWithProvenance() = runTest {
        val wrong = "Huawei Band 9 price $299.\nBasis: \"$299\""
        assertEquals(true, Grounding.check(shopGoal, wrong, shop().forAnswer(shopGoal, wrong).map { it.text }).found)
        val m = FakeModel(reply(shopUnmet))
        val v = Verifier(m, null).verify(shopGoal, shopCriteria, wrong, Evidence(freshOf("Page title: Huawei Band 9\nPrice $399"), null, shop(), emptyList(), protected = false))
        assertEquals(Verdict.Fail, v.verdict)
        val shown = shownLedger(m)
        val a = shown.single { it["where"] == "https://shop.example.com/a" }
        assertEquals("Xiaomi Band 9", a["title"]); assertEquals("2", a["step"]); assertTrue(a["text"]!!, "Xiaomi Band 9\nPrice $299" in a["text"]!!)
        assertTrue(shown.toString(), shown.any { it["title"] == "Huawei Band 9" && "$399" in it["text"]!! })
        assertTrue(Verifier.PROMPT, "A value must belong to the thing the answer says" in Verifier.PROMPT && "where and title" in Verifier.PROMPT && "another row on the same page" in Verifier.PROMPT)
        val right = "Huawei Band 9 price $399.\nBasis: \"$399\""
        val ok = Verifier(FakeModel(reply(shopPass.replace("299", "399"))), null).verify(shopGoal, shopCriteria, right,
            Evidence(freshOf("Page title: Huawei Band 9\nPrice $399"), null, shop(), emptyList(), protected = false))
        assertEquals(Verdict.Pass, ok.verdict)
        assertTrue(Checks.grounded(right, shop().forAnswer(shopGoal, right).map { it.text }, 1, shopGoal))
    }

    @Test fun latestReadOfTheAnswersPlaceIsAlwaysIncluded() {
        val l = EvidenceLedger().apply {
            add(2, ObsKind.Read, "https://shop.example.com/b", 1, "Page title: Huawei Band 9\nPrice $299")
            for (i in 3..20) add(i, ObsKind.Read, "https://news.example.com/$i", 2, filler(i))
            add(21, ObsKind.Read, "https://shop.example.com/b", 3, "Page title: Huawei Band 9\nPrice $399 (price changed)")
            for (i in 22..24) add(i, ObsKind.Read, "https://news.example.com/$i", 4, filler(i))
        }
        val chosen = l.forAnswer(shopGoal, "Huawei Band 9 price $299\nBasis: \"$299\"")
        assertEquals(listOf(2, 21, 24), chosen.map { it.step })
    }

    @Test fun echoIsJudgedByTheFieldNotTheText() {
        val l = EvidenceLedger().apply {
            noteTyped("Mississippi length")
            add(3, ObsKind.Read, "com.example.search", 1, "Mississippi length\nThe Mississippi length is 6300 km\nMississippi length versus the Missouri", inputs = listOf("Mississippi length"), focused = "Mississippi length")
            add(5, ObsKind.Read, "com.example.search", 2, "Mississippi length\nMississippi length\nTotal 6211 km", inputs = listOf("Mississippi length"))
        }
        val texts = l.forAnswer("How long is the Mississippi", "Mississippi length 6211 km").associate { it.step to it.text }
        assertFalse(texts.toString(), texts[3].orEmpty().contains("6300"))
        assertEquals("Mississippi length\nTotal 6211 km", texts[5])
        assertFalse(Grounding.check("How long is the Mississippi", "The Mississippi is 6300 km long", l.forAnswer("How long is the Mississippi", "The Mississippi is 6300 km long").map { it.text }).found == true)
    }

    @Test fun codesNearCodeWordsAreMaskedInEitherDirection() {
        for (raw in listOf("verification code 4 8 2 9 1 3, valid for 5 minutes", "482913 is your login verification code", "SMS code: 4829", "Your OTP is 7712-3390")) {
            val t = Redactor.evidence(raw)
            assertFalse(t, Regex("\\d(?:[ \\-]?\\d){3,}").containsMatchIn(t))
        }
        assertEquals("Price $2026, 1288 in stock", Redactor.evidence("Price $2026, 1288 in stock"))
    }

    @Test fun fieldsFilledByTheUserDuringTakeoverAreNotKept() {
        val l = EvidenceLedger().apply {
            noteTyped("Berlin")
            noteTakeover()
            add(9, ObsKind.Read, "com.example.app", 1, "Phone number\n13800138000\nBoston\nSigned in", inputs = listOf("13800138000", "Berlin"))
        }
        assertEquals("Phone number\nBoston\nSigned in", l.all.single().text)
    }

    @Test fun agentAuthoredOutputCannotVouch() {
        fun reply(step: Int, tool: String, args: String) = RunEvent.ModelReply(step.toLong(), step, "", tool, args, null, null, null)
        fun result(step: Int, tool: String, json: String) = RunEvent.ToolResult(step.toLong(), step, tool, json, null, null)
        val events = listOf(
            reply(1, "run_command", """{"command":"echo 6300"}"""), result(1, "run_command", """{"ok":true,"exitCode":0,"output":"6300\n"}"""),
            reply(2, "write_file", """{"path":"out/a.txt","content":"Missouri 5464 km"}"""),
            result(2, "write_file", """{"ok":true,"path":"/workspace/out/a.txt","bytesWritten":20,"size":20}"""),
            reply(3, "read_file", """{"path":"out/a.txt"}"""), result(3, "read_file", """{"ok":true,"path":"/workspace/out/a.txt","content":"Missouri 5464 km"}"""),
        )
        val texts = RunFacts.ledger(events, RECORDED_TOOLS).all.joinToString("\n") { it.text }
        assertFalse(texts, "6300" in texts.replace("exit code 0", "") || "5464" in texts)
        assertTrue(texts, "/workspace/out/a.txt" in texts)
    }

    @Test fun nativeAppPagesAcrossStepsKeepTheirSteps() = runTest {
        val l = EvidenceLedger().apply {
            add(5, ObsKind.Read, "com.example.shop", 1, "Current app: com.example.shop\nXiaomi Band 9\nPrice $299")
            add(7, ObsKind.Read, "com.example.shop", 2, "Current app: com.example.shop\nHuawei Band 9\nPrice $399")
        }
        val fresh = "Current app: com.example.shop\nHuawei Band 9\nPrice $399"
        val wrong = "Huawei Band 9 price $299.\nBasis: \"$299\""
        val m = FakeModel(reply(shopUnmet))
        assertEquals(Verdict.Fail, Verifier(m, null).verify(shopGoal, shopCriteria, wrong, Evidence(freshOf(fresh), null, l, emptyList(), protected = false)).verdict)
        val shown = shownLedger(m)
        assertTrue(shown.toString(), shown.any { it["step"] == "5" && "Xiaomi Band 9\nPrice $299" in it["text"]!! })
        assertTrue(shown.toString(), shown.any { it["step"] == "7" && "Huawei Band 9\nPrice $399" in it["text"]!! })
    }

    @Test fun excerptKeepsTheRowAroundEachValue() {
        val rows = (1..300).joinToString("\n") { "Unrelated line $it" }
        val page = "Page text\n$rows\nXiaomi Band 9\n$299\nHuawei Band 9\n$399\n$rows"
        val e = obs(3, ObsKind.Read, "https://shop.example.com/list", page)
        val shown = Verifier.excerpts("How much are the Xiaomi Band 9 and the Huawei Band 9", "Huawei Band 9 $299\nBasis: \"$299\"", listOf(e), 2_000).single().text
        assertTrue(shown, shown.length < 2_000 && "Xiaomi Band 9\n$299\nHuawei Band 9" in shown && "lines omitted]" in shown)
        val cities = "Tomorrow\nBoston light rain 12℃/9℃\nSeattle overcast 23℃/17℃\nDenver cloudy 30℃/20℃\n" + rows
        val c = Verifier.excerpts("Tomorrow's highs for Boston, Seattle and Denver", "Boston: high 23℃\nBasis: city list", listOf(e.copy(text = cities)), 2_000).single().text
        assertTrue(c, "Boston light rain 12℃/9℃\nSeattle overcast 23℃/17℃" in c)
        val l = EvidenceLedger().apply {
            add(2, ObsKind.Read, "https://weather.example.com/bj", 1, "25 (tomorrow) light rain 12℃/9℃", title = "Boston forecast")
            add(4, ObsKind.Read, "https://weather.example.com/sh", 2, "25 (tomorrow) overcast 23℃/17℃", title = "Seattle forecast")
        }
        val chosen = l.forAnswer("Tomorrow's highs for Boston and Seattle", "Boston: high 23℃\nSeattle: high 12℃\nBasis: each city's forecast page")
        assertEquals(listOf("Boston forecast", "Seattle forecast"), chosen.map { it.title })
    }

    @Test fun excerptsNeverDropAnEntryWithAClaim() {
        val entries = (1..20).map { i -> obs(i, ObsKind.Read, "https://x.example.com/$i", "w".repeat(3_000) + "\nPrice ${1000 + i} dollars\n" + "w".repeat(3_000)) }
        val answer = (1..20).joinToString(",") { "${1000 + it} dollars" }
        val shown = Verifier.excerpts("", answer, entries, EvidenceLedger.EXCERPT_CHARS)
        assertEquals(20, shown.size)
        assertTrue(shown.sumOf { it.text.length } <= 20 * EvidenceLedger.MIN_EXCERPT + 20 * 40)
        for (i in 1..20) assertTrue(shown[i - 1].text, "Price ${1000 + i} dollars" in shown[i - 1].text)
    }

    @Test fun unknownUnitsAreTheirOwnDimension() {
        val a = "8 in total: ¥5 + $3 = 8\nBasis: \"¥5\" \"$3\""
        assertFalse(Grounding.check("", a, listOf("Ticket ¥5", "Drink $3")).found == true)
        assertTrue(Grounding.check("", "¥8 in total: ¥5 + ¥3 = ¥8\nBasis: \"Ticket ¥5\" \"Drink ¥3\"", listOf("Ticket ¥5", "Drink ¥3")).found == true)
    }

    @Test fun codeMaskingSparesQuantities() {
        assertEquals("SMS: October 2026 bill $1288, 3000 dollars in total", Redactor.evidence("SMS: October 2026 bill $1288, 3000 dollars in total"))
        assertFalse(Redactor.evidence("SMS verification code 7712").contains("7712"))
    }
}
