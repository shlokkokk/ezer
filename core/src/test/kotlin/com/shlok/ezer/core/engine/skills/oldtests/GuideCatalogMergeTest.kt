package com.shlok.ezer.core.engine.skills.oldtests

import com.shlok.ezer.core.engine.skills.*

import com.shlok.ezer.core.engine.knowledge.PERSONAL_KIND
import com.shlok.ezer.core.engine.knowledge.RECOMMEND_MIN_SCORE
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.GuideView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideCatalogMergeTest {
    private val bundled = GuideCatalog.loadBundled()
    private fun merged(vararg s: PersonalSkill) = GuideCatalog.withPersonal(bundled, InMemoryPersonalSkills(*s))

    @Test fun personalOverridesBundled() {
        val c = merged(personalSkill("amazon", body = "## Entry point\nMy Amazon way", display = "My Amazon"))
        val amazons = c.items.filter { it.name == "amazon" }
        assertEquals(listOf(PERSONAL_KIND), amazons.map { it.kind })
        val v = c.view("amazon") as GuideView.Found
        assertEquals(PERSONAL_KIND, v.info.kind)
        assertEquals("## Entry point\nMy Amazon way", v.content)
        assertTrue(c.view("personal:amazon") is GuideView.Found)
        assertEquals("skill_not_found", (c.view("app:amazon") as GuideView.Failed).error)
        assertTrue(c.view("app:whatsapp") is GuideView.Found)
        assertEquals(bundled.items.size, c.items.size)
    }

    @Test fun invalidPersonalFailsLoudly() {
        val broken = PersonalSkill("amazon", "Garbage with no header", SkillStatus.active, null, null, 0L, emptyList())
        val c = merged(broken)
        assertEquals("personal_skill_invalid", (c.view("amazon") as GuideView.Failed).error)
        assertNull(c.fullText(c.items.first { it.name == "amazon" }))
        assertEquals("personal_skill_invalid", (merged(personalSkill("amazon").copy(name = "amazon2")).view("amazon2") as GuideView.Failed).error)
        assertEquals("personal_skill_invalid", (merged(personalSkill("my-x", body = "  ")).view("my-x") as GuideView.Failed).error)
    }

    @Test fun pendingAndSuspendedHidden() {
        val store = InMemoryPersonalSkills(personalSkill("amazon", status = SkillStatus.suspended), personalSkill("my-trip"))
        store.putPending("d1", personalSkill("my-draft"))
        val c = GuideCatalog.withPersonal(bundled, store)
        assertTrue(c.find("my-draft").isEmpty())
        assertEquals("skill_not_found", (c.view("my-draft") as GuideView.Failed).error)
        assertEquals(listOf("app"), c.items.filter { it.name == "amazon" }.map { it.kind })
        assertEquals(listOf("my-trip"), c.find("my-trip").map { it.name })
        store.approve("d1")
        assertEquals(listOf("my-draft"), c.find("my-draft").map { it.name })
    }

    @Test fun minScoreFilters() {
        val c = merged(personalSkill("group-msg", description = "Message family"))
        assertEquals(listOf("group-msg"), c.find("Family", kind = PERSONAL_KIND).map { it.name })
        assertTrue(c.find("Family", kind = PERSONAL_KIND, minScore = RECOMMEND_MIN_SCORE).isEmpty())
        assertTrue("amazon" in c.find("Use Amazon to find the route to the office for me", minScore = RECOMMEND_MIN_SCORE).map { it.name })
        assertFalse(bundled.find("Check what tomorrow's weather is like for me", minScore = RECOMMEND_MIN_SCORE).any { it.name == "amazon" })
    }
}
