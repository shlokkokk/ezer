package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.verify.*
import com.shlok.ezer.core.engine.safety.verify.EvidenceLedger
import com.shlok.ezer.core.engine.safety.verify.Grounding
import com.shlok.ezer.core.engine.safety.verify.Verifier
import com.shlok.ezer.core.engine.safety.verify.Evidence

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundingFormatsTest {
    private val screen = listOf("Current app: com.example.notes\nJetpack Compose basics\nReads 5.3 million\nPrice $128")

    @Test fun citationStylesAreNotPartOfTheAnswer() {
        val styles = listOf(
            "The latest is \"Jetpack Compose basics\" (@e16)\nBasis: on-screen title \"Jetpack Compose basics\" (@e16)",
            "The latest is \"Jetpack Compose basics\" [@e16, @e17]\nBasis: \"Jetpack Compose basics\"",
            "The latest is “Jetpack Compose basics”[1]\nBasis: “Jetpack Compose basics”[^1]",
            "The latest is Jetpack Compose basics @e16.\nBasis: Jetpack Compose basics\u30102\u3011",
            "The latest is \"\uFF2A\uFF45\uFF54\uFF50\uFF41\uFF43\uFF4B Compose basics\"\nBasis: \"\uFF2A\uFF45\uFF54\uFF50\uFF41\uFF43\uFF4B Compose basics\"",
        )
        for (a in styles) assertEquals(a, true, Grounding.found("What is the latest one", a, screen))
    }

    @Test fun numbersWithUnitsCompareByValue() {
        assertEquals(true, Grounding.found("How many reads", "Reads 5300000\nBasis: Reads 5.3 million", screen))
        assertEquals(true, Grounding.found("How many reads", "5.3 million reads\nBasis: \"Reads 5.3 million\"", screen))
        assertEquals(true, Grounding.found("How much is it", "Price 128 dollars\nBasis: Price $128", screen))
        assertEquals(false, Grounding.found("How many reads", "Reads 6.3 million\nBasis: Reads 6.3 million", screen))
        assertEquals(false, Grounding.found("How much is it", "128.5 dollars (@e3)\nBasis: Price 128.5", screen))
    }

    
    @Test fun emptyQuotesAreSkipped() {
        val withEmpty = "```json\n{\"title\": \"Jetpack Compose basics\", \"recent\": \"\", \"price\": \"$128\"}\n```"
        val without = "```json\n{\"title\": \"Jetpack Compose basics\", \"price\": \"$128\"}\n```"
        assertEquals(Grounding.found("Title, recent and price", without, screen), Grounding.found("Title, recent and price", withEmpty, screen))
        assertEquals(true, Grounding.found("Title", "The title is \"Jetpack Compose basics\", tag \"\"", screen))
        assertEquals(false, Grounding.found("Price", "{\"price\": \"¥256\", \"recent\": \"\"}", screen))
    }

    @Test fun refsInQuotesStillMatch() {
        assertTrue(Grounding.quoteInReads("Jetpack Compose basics (@e16)", screen))
        assertFalse(Grounding.quoteInReads("Kotlin coroutines (@e16)", screen))
    }

    
    @Test fun toolFactsAreEvidence() = runTest {
        val criteria = Criteria(listOf("The answer gives the main heading of the page"), "read", fallback = false)
        val pass = """{"checks": [{"criterion": "The answer gives the main heading of the page", "status": "met", "quote": "Example Domain"}], "verdict": "pass", "reason": "The title matches"}"""
        val m = FakeModel(ModelReply(listOf(Part.Text(pass)), StopReason.EndTurn, null))
        val e = Evidence(freshOf("Current page: https://example.com/\nThis domain is for use in documentation examples"), null,
            ledgerOf(facts = listOf("web_navigate: URL https://example.com/, page title \"Example Domain\", HTTP status 200")), listOf("Step 1 web_navigate(https://example.com) took effect"),
            protected = false, appOpened = false)
        val v = Verifier(m, null).verify("Open example.com and tell me the main heading", criteria, "The page title is \"Example Domain\"\nBasis: page title \"Example Domain\"", e)
        assertEquals(Verdict.Pass, v.verdict)
        val body = (m.requests.single().single().parts.single() as Part.Text).text
        assertTrue(body, "\"kind\":\"fact\"" in body && "Example Domain" in body)
    }

    @Test fun truncatedTextIsPartialEvidence() = runTest {
        val shown = listOf("Current app: com.example.jobs\nAndroid engineer · Kotlin + Jetpack…\nSalary 25-40K")
        assertTrue(Grounding.builtOnTruncated("Requirement \"…Kotlin + Jetpack ...\"\nBasis: first item in the list", shown))
        assertTrue(Grounding.builtOnTruncated("Requires Kotlin + Jetpack...\nBasis: first item in the list", shown))
        assertTrue(Grounding.builtOnTruncated("Requires \"Kotlin + Jetpack\"\nBasis: first item in the list", shown))
        assertFalse(Grounding.builtOnTruncated("Salary \"25-40K\"\nBasis: first item in the list", shown))
        assertFalse(Grounding.builtOnTruncated("Requires \"Kotlin + Jetpack\"\nBasis: details page", shown + "Job requires Kotlin + Jetpack Compose"))

        val criteria = Criteria(listOf("The answer gives the job requirement"), "read", fallback = false)
        val pass = """{"checks": [{"criterion": "The answer gives the job requirement", "status": "met", "quote": "Kotlin + Jetpack…"}], "verdict": "pass", "reason": "present"}"""
        val v = Verifier(FakeModel(ModelReply(listOf(Part.Text(pass)), StopReason.EndTurn, null)), null).verify("What does the job require", criteria,
            "Requires \"Kotlin + Jetpack…\"\nBasis: first item in the list \"Kotlin + Jetpack…\"",
            Evidence(freshOf(shown.single()), null, EvidenceLedger(), emptyList(), protected = false))
        assertEquals(Verdict.CannotVerify, v.verdict)
        assertEquals(Verifier.TRUNCATED, v.reason)
        assertTrue("is truncated" in Verifier.PROMPT)
    }
}
