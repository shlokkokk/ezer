package com.shlok.ezer.core.engine.skills.oldtests

import com.shlok.ezer.core.engine.assembly.knownTools
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.knowledge.SkillPlaces
import com.shlok.ezer.core.engine.skills.*
import com.shlok.ezer.core.run.record.RunEvent
import com.shlok.ezer.core.screen.observation.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkillFollowTest {
    private val tools = knownTools()
    private fun read(name: String, at: Long) = RunEvent.SkillUsed(at, name, "viewed")
    private fun act(at: Long, tool: String = "phone_tap", ok: Boolean = true) =
        RunEvent.ToolResult(at, 1, tool, if (ok) """{"ok":true}""" else """{"ok":false}""", ok, null)
    private fun saw(at: Long, place: Place) = RunEvent.Observed(at, 1, "Screens", place = place)
    private fun followed(events: List<RunEvent>, places: Map<String, SkillPlaces> = emptyMap()) =
        SkillFollow.followed(events, events.filterIsInstance<RunEvent.SkillUsed>(), tools) { places[it] }

    @Test fun readThenActedCountsWhenNoAppsAreDeclared() {
        assertEquals(setOf("s"), followed(listOf(read("s", 10), act(20))))
    }

    @Test fun readingAfterTheWorkOrOnlyFailedActionsDoNotCount() {
        assertTrue(followed(listOf(act(5), read("s", 10))).isEmpty())
        assertTrue(followed(listOf(read("s", 10), act(20, ok = false))).isEmpty())
        assertTrue(followed(listOf(read("s", 10), act(20, tool = "phone_observe"), act(21, tool = "skill_read"))).isEmpty())
    }

    @Test fun actionMustMatchDeclaredAppAfterReading() {
        val whatsapp = mapOf("s" to SkillPlaces(packages = setOf("com.whatsapp")))
        val inWechat = act(20).copy(resultJson = """{"ok":true,"actionApp":"com.whatsapp"}""")
        assertEquals(setOf("s"), followed(listOf(read("s", 10), inWechat), whatsapp))
        assertTrue(followed(listOf(read("s", 10), act(20), saw(21, Place.app("com.whatsapp"))), whatsapp).isEmpty())
        assertTrue(followed(listOf(saw(5, Place.app("com.whatsapp")), read("s", 10), act(20)), whatsapp).isEmpty())
    }

    @Test fun visitingSkillAppDoesNotAttributeAnActionInAnotherApp() {
        val whatsapp = mapOf("s" to SkillPlaces(packages = setOf("com.whatsapp")))
        val unrelated = act(20).copy(resultJson = """{"ok":true,"screen":{"currentApp":"com.android.settings"}}""")
        assertTrue(followed(listOf(read("s", 10), saw(15, Place.app("com.whatsapp")), unrelated), whatsapp).isEmpty())
    }

    @Test fun declaredSiteMatchesSubdomainsAndPages() {
        val bili = mapOf("s" to SkillPlaces(domains = setOf("bilibili.com")))
        val page = act(20, "web_navigate").copy(resultJson = """{"ok":true,"url":"https://m.bilibili.com/video/1"}""")
        assertEquals(setOf("s"), followed(listOf(read("s", 10), page), bili))
        val unrelated = page.copy(resultJson = """{"ok":true,"url":"https://notbilibili.com/video/1"}""")
        assertTrue(followed(listOf(read("s", 10), unrelated), bili).isEmpty())
    }

    @Test fun eachSkillIsJudgedOnItsOwn() {
        val places = mapOf("wx" to SkillPlaces(packages = setOf("com.whatsapp")), "dy" to SkillPlaces(packages = setOf("com.ss.android.ugc.aweme")))
        val tap = act(20).copy(resultJson = """{"ok":true,"actionApp":"com.whatsapp","screen":{"currentApp":"com.ss.android.ugc.aweme"}}""")
        val events = listOf(read("dy", 10), read("wx", 11), tap)
        assertEquals(setOf("wx"), followed(events, places))
    }

    @Test fun currentAppInToolResultsCountsAsVisiting() {
        val whatsapp = mapOf("s" to SkillPlaces(packages = setOf("com.whatsapp")))
        val result = RunEvent.ToolResult(20, 1, "phone_tap", """{"ok":true,"screen":{"currentApp":"com.whatsapp","full":false}}""", true, null)
        assertEquals(setOf("s"), followed(listOf(read("s", 10), result), whatsapp))
        val bili = mapOf("s" to SkillPlaces(domains = setOf("bilibili.com")))
        val page = RunEvent.ToolResult(20, 1, "web_navigate", """{"ok":true,"currentSite":"m.bilibili.com"}""", true, null)
        assertEquals(setOf("s"), followed(listOf(read("s", 10), page), bili))
        assertTrue(followed(listOf(result.copy(atMs = 5), read("s", 10), act(20)), whatsapp).isEmpty())
    }

    @Test fun catalogResolvesKnowledgeNamesAliasesAndKeepsRawPackages() {
        val skills = InMemoryPersonalSkills(
            personalSkill("by-name", extraMeta = "apps: [\"whatsapp\"]\nsites: [\"bilibili.com\"]\n"),
            personalSkill("by-alias", extraMeta = "apps: [\"WhatsApp\", \"WhatsApp\"]\n"),
            personalSkill("by-package", extraMeta = "apps: [com.example.app]\n"),
            personalSkill("unknown", extraMeta = "apps: [\"An app that does not exist\", \"whatsappt\"]\n"),
            personalSkill("plain"),
        )
        val catalog = GuideCatalog.withPersonal(GuideCatalog.loadBundled(), skills)
        val byName = catalog.skillPlaces("by-name")!!
        assertTrue("com.whatsapp" in byName.packages)
        assertTrue("bilibili.com" in byName.domains)
        assertEquals(setOf("com.whatsapp"), catalog.skillPlaces("by-alias")!!.packages)
        assertTrue("com.example.app" in catalog.skillPlaces("by-package")!!.packages)
        assertEquals(false, catalog.skillPlaces("unknown")!!.declared)
        assertEquals(false, catalog.skillPlaces("plain")!!.declared)
        assertNull(catalog.skillPlaces("missing"))
    }

    @Test fun appAndSiteKnowledgeAreLinked() {
        val skills = InMemoryPersonalSkills(personalSkill("bili", extraMeta = "sites: [\"amazon.com\"]\n"))
        val places = GuideCatalog.withPersonal(GuideCatalog.loadBundled(), skills).skillPlaces("bili")!!
        val biliApp = GuideCatalog.loadBundled().rows.first { it.name == "amazon" && it.packages.isNotEmpty() }.packages.first()
        assertTrue(biliApp in places.packages)
        val events = listOf(read("bili", 10), act(20).copy(resultJson = """{"ok":true,"actionApp":"$biliApp"}"""))
        assertEquals(setOf("bili"), SkillFollow.followed(events, events.filterIsInstance<RunEvent.SkillUsed>(), tools) { places })
    }
}
