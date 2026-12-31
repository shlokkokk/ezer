package com.shlok.ezer.core.model

import com.shlok.ezer.core.agent.FakeModel
import com.shlok.ezer.core.model.ModelJson.field
import com.shlok.ezer.core.safety.verify.Criteria
import com.shlok.ezer.core.engine.safety.verify.Evidence
import com.shlok.ezer.core.safety.verify.Verdict
import com.shlok.ezer.core.engine.safety.verify.Verifier
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelJsonTest {
    private val verdict = """{"checks": [{"criterion": "Battery", "status": "met", "quote": "86%"}], "verdict": "pass", "reason": "On screen"}"""

    @Test fun readsObjectsInTheShapesModelsReplyIn() {
        val shapes = listOf(
            verdict,
            "```json\n$verdict\n```",
            "OK, the check results are:\n$verdict\nThat is all.",
            "$verdict\nNote: quotes use the format {original text}.",
            "Answering in the {checks, verdict} format: $verdict",
            """{"checks": [{"criterion": "The title contains } and {", "status": "met", "quote": "a}b{"}], "verdict": "pass", "reason": "x"}""",
        )
        for (s in shapes) assertTrue(s, Verifier.parse(s)?.verdict == Verdict.Pass)
        assertNull(ModelJson.firstObject("No JSON"))
        assertNull(ModelJson.firstObject("{broken"))
    }

    @Test fun keyVariantsAreAccepted() {
        val o = ModelJson.firstObject("""{"Final_Verdict": "x", "VERDICT": "pass"}""")!!
        assertEquals("pass", o.field("verdict")!!.jsonPrimitive.content)
        val v = Verifier.parse("""{"Checks": [{"Criterion": "Battery", "Status": "MET", "Quote": "86%"}], "Verdict": "Pass", "Reason": "ok"}""")!!
        assertEquals(Verdict.Pass, v.verdict)
        assertEquals("met", v.checks.single().status)
    }

    @Test fun verifierRetriesOnceAskingForJsonOnly() = runTest {
        val criteria = Criteria(listOf("Battery"), "read", fallback = false)
        val ev = Evidence(com.shlok.ezer.core.safety.verify.freshOf("Current app: Settings\nBattery 86%"), null, com.shlok.ezer.core.engine.safety.verify.EvidenceLedger(), emptyList(), protected = false)
        fun reply(s: String) = ModelReply(listOf(Part.Text(s)), StopReason.EndTurn, null)
        val m = FakeModel(reply("I think it passed."), reply(verdict))
        val v = Verifier(m, null).verify("Check the battery", criteria, "Battery 86%\nBasis: \"Battery 86%\"", ev)
        assertEquals(Verdict.Pass, v.verdict)
        assertEquals(2, m.requests.size)
        assertEquals(ModelJson.JSON_ONLY, (m.requests[1].last().parts.single() as Part.Text).text)
        val bad = Verifier(FakeModel(reply("Passed"), reply("Still passed")), null).verify("Check the battery", criteria, "Battery 86%\nBasis: \"Battery 86%\"", ev)
        assertEquals(Verdict.CannotVerify, bad.verdict)
        assertEquals("The verifier's reply could not be parsed", bad.reason)
    }
}
