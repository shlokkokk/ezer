package com.shlok.ezer.core.engine.skills.oldtests

import com.shlok.ezer.core.engine.skills.*

import com.shlok.ezer.core.miniapp.PageValues
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.core.testing.TOOLS
import com.shlok.ezer.core.tool.Verb

class SkillRedactorTest {
    @Test fun literalsFromQuotesDigitsAmountsAndCriteria() {
        val lits = SkillRedactor.literals(
            "Send \"Max\" \"Coming home for dinner tomorrow\", also transfer 5 dollars, order no. 2024",
            listOf("The chat shows “Coming home for dinner tomorrow”", "Saved as «Family group»"),
        )
        assertEquals(setOf("Max", "Coming home for dinner tomorrow", "5 dollars", "2024", "Family group"), lits)
        assertTrue(SkillRedactor.literals("Open WhatsApp and take a look", emptyList()).isEmpty())
        assertFalse("5" in SkillRedactor.literals("Buy 5", emptyList()))
        assertEquals(setOf("Max"), SkillRedactor.literals("Send one each to \"M\" and \"Max\"", emptyList()))
        assertEquals("Send <param>", SkillRedactor.redact("Send Max", setOf("Max", "Ma")))
        assertEquals("Make <param> tea", SkillRedactor.redact("Make Ma tea", setOf("Ma")))
    }

    @Test fun nfkcAndNumberScrub() {
        assertEquals("Order no. <param>, price <param>, open Amtrak", SkillRedactor.scrubNumbers("Order no. \uFF12\uFF10\uFF12\uFF14\uFF11\uFF10\uFF12\uFF13, price 35 dollars, open Amtrak", setOf("12306")))
        val front = "---\napps: [com.a1b2]\nlearned_from: run-2024\n---\nlearned_from: 2024"
        assertEquals("---\napps: [com.a1b2]\nlearned_from: run-2024\n---\nlearned_from: <param>", SkillRedactor.scrubNumbers(front, emptySet()))
        assertEquals("Total <param>, phone <param>, ID <param>", SkillRedactor.scrubNumbers("Total 1,234 dollars, phone 138 0013 8000, ID 13800138000", emptySet()))
        assertEquals(setOf("Sam Wang: See you tomorrow", "Sam Wang", "See you tomorrow", "2024"), SkillRedactor.textLiterals(listOf(" Sam Wang: See you tomorrow ", "2024")))
    }

    @Test fun redactLongestFirstAndWholeDigitRuns() {
        val md = "Open Amtrak, send Max Coming home for dinner tomorrow, item 12"
        val out = SkillRedactor.redact(md, setOf("12", "Max", "Coming home", "Coming home for dinner tomorrow"))
        assertEquals("Open Amtrak, send <param> <param>, item <param>", out)
    }
}

class SkillValidateTest {
    private val ok = "---\nname: a-b\ndescription: d\n---\n## Entry point\nx\n## Steps\nUse `phone_tap`\n## Common pitfalls\nx\n## What counts as done\nx\n## When to stop and hand over to the user\nx"

    @Test fun sharedValidation() {
        assertEquals(null, SkillDrafter.validate(ok, setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("unknown_tool", SkillDrafter.validate(ok, emptySet(), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("invalid_name", SkillDrafter.validate(ok.replace("a-b", "A B"), setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("missing_description", SkillDrafter.validate(ok.replace("description: d", "description:"), setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("missing_section", SkillDrafter.validate(ok.replace("## Entry point", "## Opening"), setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("sensitive", SkillDrafter.validate(ok.replace("Use `phone_tap`", "Payment password is 123456"), setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
        assertEquals("too_long", SkillDrafter.validate(ok + "v".repeat(4000), setOf("phone_tap"), TOOLS.nameOf(Verb.RunBundledScript)))
    }

    
    @Test fun quotedPageValueIsRedactedInTheModelsCopy() {
        val lits = SkillRedactor.literals("Send \"" + PageValues.mark("Sam Wang") + "\" a message", emptyList())
        assertEquals(setOf("Sam Wang"), lits)
        assertEquals("Send to ${SkillRedactor.PLACEHOLDER}", SkillRedactor.redact("Send to Sam Wang", lits))
    }
}
