package com.shlok.ezer.core.engine.safety.oldtests

import com.shlok.ezer.core.safety.verify.*
import com.shlok.ezer.core.engine.safety.verify.EvidenceLedger
import com.shlok.ezer.core.engine.safety.verify.Grounding
import com.shlok.ezer.core.engine.safety.verify.Verifier
import com.shlok.ezer.core.engine.safety.verify.Evidence

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.Part
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroundingClaimsTest {
    private fun reply(s: String) = ModelReply(listOf(Part.Text(s)), StopReason.EndTurn, null)
    private val criteria = Criteria(listOf("The answer gives the top question and its heat"), "read", fallback = false)
    private val pass = """{"checks": [{"criterion": "The answer gives the top question and its heat", "status": "met", "quote": "1561 thousand heat"}], "verdict": "pass", "reason": "On screen"}"""
    private val hot = "Current app: com.example.qa\nTrending\nWhy is the autumn sky so blue\n1561 thousand heat\nCan you still see the Milky Way in cities\n982 thousand heat\n" +
        "What does staying up late cost you\n655 thousand heat\nWhy do cats like cardboard boxes\n431 thousand heat\nHow to choose a first job\n307 thousand heat"
    private fun screen(fresh: String = hot, shot: ByteArray? = null) =
        Evidence(freshOf(fresh), shot, EvidenceLedger(), listOf("Step 1 phone_launch_app(com.example.qa) took effect"), protected = false)

    @Test fun narrativeCountsAndRanksInBasisAreNotRequired() = runTest {
        val answer = "Top five trending:\n1. Why is the autumn sky so blue (1561 thousand heat)\n2. Can you still see the Milky Way in cities\n3. What does staying up late cost you\n4. Why do cats like cardboard boxes\n5. How to choose a first job\n" +
            "Basis: the trending page shows the list ranked 1 to 5, item 1 with 1561 thousand heat"
        assertEquals(true, Grounding.found("What are the top five trending", answer, listOf(hot)))
        assertEquals(Verdict.Pass, Verifier(FakeModel(reply(pass)), null).verify("What are the top five trending", criteria, answer, screen()).verdict)
        assertEquals(true, Grounding.found("What is the top trending question", "Step 3 showed the trending list, the top one is \"Why is the autumn sky so blue\"\nBasis: trending page", listOf(hot)))
    }

    @Test fun citationRefsGluedToChineseAreStripped() {
        val styles = listOf(
            "The top one is \"Why is the autumn sky so blue\", 1561 thousand heat\nBasis: @e46 shows \"Why is the autumn sky so blue\", @e47 shows 1561 thousand heat",
            "The top one is \"Why is the autumn sky so blue\" @e46, heat 1561 thousand @e47.\nBasis: the trending page (@e46) shows this title",
            "The top one is \"Why is the autumn sky so blue\" [@e46, @e47]\nBasis: @v2 says \"1561 thousand heat\"",
        )
        for (a in styles) assertEquals(a, true, Grounding.found("What is the top trending question", a, listOf(hot)))
        assertEquals("  shows", Grounding.stripRefs("@e46 shows"))
    }

    @Test fun madeUpNumberWithUnitIsCaught() = runTest {
        val answer = "The top one is \"Why is the autumn sky so blue\", heat 1800 thousand\nBasis: trending page item 1"
        val g = Grounding.check("What is the top trending question", answer, listOf(hot))
        assertEquals(false, g.found)
        assertEquals(listOf("1800thousand"), g.unmatched.map { it.text })
        val v = Verifier(FakeModel(reply(pass)), null).verify("What is the top trending question", criteria, answer, screen())
        assertEquals(Verdict.CannotVerify, v.verdict)
        assertEquals(Verifier.NOT_IN_READS, v.reason)
        assertEquals(listOf("1800thousand"), v.notFound)
        val seen = Verifier(FakeModel(reply(pass)), FakeModel(reply(pass))).verify("What is the top trending question", criteria, answer, screen(shot = byteArrayOf(1)))
        assertEquals(Verdict.CannotVerify, seen.verdict)
        assertEquals(false, Grounding.found("How much is it", "Now $39\nBasis: product page", listOf("Product page\nNow $49")))
        assertEquals(false, Grounding.found("Approval rate", "Approval rate 97%\nBasis: product page", listOf("Product page\nApproval rate 96%")))
    }

    @Test fun madeUpQuotedTitleIsCaught() = runTest {
        val answer = "The top one is \"Why does autumn make you sleepy\"\nBasis: trending page item 1 \"Why does autumn make you sleepy\""
        assertEquals(false, Grounding.found("What is the top trending question", answer, listOf(hot)))
        val v = Verifier(FakeModel(reply(pass)), null).verify("What is the top trending question", criteria, answer, screen())
        assertEquals(Verdict.CannotVerify, v.verdict)
        assertEquals(listOf("Why does autumn make you sleepy"), v.notFound)
        val detail = listOf("Title: Why is the autumn sky so blue\nAuthor Sam")
        assertEquals(false, Grounding.found("Article title", "Title: \"Why does autumn make you sleepy\"\nBasis: details page", detail))
        assertEquals(true, Grounding.found("Article title", "Title: \"Why is the autumn sky so blue\"\nBasis: details page", detail))
        assertTrue(Verifier.PROMPT, "name, title" in Verifier.PROMPT)
        assertEquals(true, Grounding.found("Top trending", "Conclusion: the first one is the hottest, \"Why is the autumn sky so blue\"\nBasis: trending page", listOf(hot)))
    }

    @Test fun datesAndTimesAreClaims() {
        val s = listOf("Order details\nOrdered at 2026-10-23 14:05\nShipped")
        assertEquals(true, Grounding.found("When was the order placed", "Ordered 10/23 14:05\nBasis: order details \"Shipped\"", s))
        assertEquals(false, Grounding.found("When was the order placed", "Ordered 10/22 14:05\nBasis: order details \"Shipped\"", s))
        assertEquals(false, Grounding.found("When was the order placed", "Ordered 10/23 15:05\nBasis: order details \"Shipped\"", s))
    }

    @Test fun visualStateIsGroundedByImageOnlyWhenAnImageWasSent() = runTest {
        val shown = "Delivery\nStandard delivery\nExpress delivery\n$12"
        val answer = "Now chosen is \"Standard delivery\" \"Selected\", shipping $12\nBasis: the delivery section"
        val crit = Criteria(listOf("The answer gives the currently selected delivery"), "read", fallback = false)
        val ok = """{"checks": [{"criterion": "The answer gives the currently selected delivery", "status": "met", "quote": "Standard delivery"}], "verdict": "pass", "reason": "Standard delivery is selected in the screenshot"}"""
        val v = Verifier(FakeModel(reply(ok)), FakeModel(reply(ok))).verify("Which delivery is chosen now", crit, answer, screen(shown, shot = byteArrayOf(1)))
        assertEquals(Verdict.Pass, v.verdict)
        assertEquals(Verifier.IMAGE, v.groundedBy)
        assertEquals(listOf("Selected"), v.notFound)
        val noImage = Verifier(FakeModel(reply(ok)), null).verify("Which delivery is chosen now", crit, answer, screen(shown))
        assertEquals(Verdict.CannotVerify, noImage.verdict)
        val plain = Verifier(FakeModel(reply(ok)), FakeModel(reply(ok))).verify("Which delivery is chosen now", crit, "Chosen is \"Standard delivery\"\nBasis: the delivery section", screen(shown, byteArrayOf(1)))
        assertEquals(null, plain.groundedBy)
    }

    @Test fun timeoutGrowsWithEvidenceAndIsCapped() {
        assertEquals(Verifier.TIMEOUT_MS, Verifier.timeoutMs(500, 0))
        assertTrue(Verifier.timeoutMs(40 * 1024, 1) > Verifier.timeoutMs(500, 1))
        assertTrue(Verifier.timeoutMs(500, 1) > Verifier.timeoutMs(500, 0))
        assertEquals(Verifier.MAX_TIMEOUT_MS, Verifier.timeoutMs(10_000_000, 3))
    }

    @Test fun timeoutRetriesOnceWithTrimmedEvidence() = runTest {
        val bodies = mutableListOf<String>()
        val slowOnce = object : ChatModel {
            override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                bodies += (messages.single().parts.first() as Part.Text).text
                if (bodies.size == 1) delay(Verifier.MAX_TIMEOUT_MS + 1_000)
                return reply(pass)
            }
        }
        val old = (1..5).map { "Old screen read $it\n" + "w".repeat(1_500) + "\n" + "w".repeat(1_500) + "\n1561 thousand heat\n" + "w".repeat(1_500) }
        val e = Evidence(freshOf(hot), null, ledgerOf(old), (1..30).map { "Step ${it} tap took effect" }, protected = false)
        val v = Verifier(slowOnce, null).verify("What is the top trending question", criteria, "The top one is \"Why is the autumn sky so blue\", 1561 thousand heat\nBasis: trending page", e)
        assertEquals(Verdict.Pass, v.verdict)
        assertEquals(2, bodies.size)
        assertTrue("Step 1" in bodies[0] && bodies[0].length < 12_000)
        assertFalse(bodies[1], "Step 1 tap" in bodies[1])
        assertTrue("Step 30" in bodies[1] && bodies[1].length < bodies[0].length)
        // the fresh screen, the five ledger entries and the answer itself
        assertEquals(7, Regex("1561 thousand heat").findAll(bodies[1]).count())
    }
}
