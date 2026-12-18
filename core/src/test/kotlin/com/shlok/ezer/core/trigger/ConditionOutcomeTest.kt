package com.shlok.ezer.core.trigger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConditionOutcomeTest {
    @Test fun parsesCheckedResultAndRejectsUnclearReply() {
        assertEquals(ConditionOutcome.Checked(true, "Found a new message"),
            ConditionOutcome.parse("""{"met":true,"evidence":"Found a new message"}"""))
        assertEquals(ConditionOutcome.Checked(false, null),
            ConditionOutcome.parse("```json\n{\"met\":false}\n```"))
        assertTrue(ConditionOutcome.parse("Not yet") is ConditionOutcome.Error)
        assertTrue(ConditionOutcome.parse("""{"met":"false"}""") is ConditionOutcome.Error)
    }

    @Test fun readsObservedValueForNextComparison() {
        assertEquals(ConditionOutcome.Checked(false, "Lowest price on the flight page", "Lowest ¥620"),
            ConditionOutcome.parse("""{"met":false,"value":"  Lowest ¥620 ","evidence":"Lowest price on the flight page"}"""))
        assertEquals("620", (ConditionOutcome.parse("""{"met":true,"value":620}""") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":null}""") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":"  "}""") as ConditionOutcome.Checked).value)
        val long = ConditionOutcome.parse("""{"met":true,"value":"${"P".repeat(200)}"}""") as ConditionOutcome.Checked
        assertEquals(ConditionOutcome.VALUE_MAX, long.value!!.length)
    }

    @Test fun nullEvidenceIsAbsent() {
        assertEquals(ConditionOutcome.Checked(true, null), ConditionOutcome.parse("""{"met":true,"evidence":null}"""))
    }

    @Test fun observedValueIsFlattenedAndStripped() {
        assertEquals("Lowest ¥620 (tax included)", (ConditionOutcome.parse("{\"met\":true,\"value\":\"Lowest\\n¥620\\t(tax included)\"}") as ConditionOutcome.Checked).value)
        assertEquals("620", (ConditionOutcome.parse("{\"met\":true,\"value\":\"\\u202E620\\u200B\"}") as ConditionOutcome.Checked).value)
        assertEquals("Lowest ¥620 tax included", (ConditionOutcome.parse("{\"met\":true,\"value\":\"Lowest\\u3000¥620\\u2028tax included\\u00A0\"}") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":{"a":1}}""") as ConditionOutcome.Checked).value)
        assertEquals(null, (ConditionOutcome.parse("""{"met":true,"value":[1]}""") as ConditionOutcome.Checked).value)
    }

    @Test fun observedValueIsCutByCharactersNotCodeUnits() {
        val v = (ConditionOutcome.parse("{\"met\":true,\"value\":\"${"😀".repeat(100)}\"}") as ConditionOutcome.Checked).value!!
        assertEquals(ConditionOutcome.VALUE_MAX, v.codePointCount(0, v.length))
        assertFalse(Character.isHighSurrogate(v.last()))
    }

    @Test fun evidenceIsCutByCharactersNotCodeUnits() {
        val e = (ConditionOutcome.parse("{\"met\":true,\"evidence\":\"${"a".repeat(499)}${"😀".repeat(3)}\"}") as ConditionOutcome.Checked).evidence!!
        assertEquals(500, e.codePointCount(0, e.length))
        assertEquals("a".repeat(499) + "😀", e)
        assertFalse(Character.isHighSurrogate(e.last()))
    }
}
