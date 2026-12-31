package com.shlok.ezer.core.engine.knowledge.oldtests

import com.shlok.ezer.core.engine.knowledge.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

fun entry(name: String, display: String = name, packages: List<String> = emptyList(), domains: List<String> = emptyList(), body: String? = "Body $name") =
    KnowledgeEntry(name, display, Surface.Android, packages, domains, emptyList(), null, "", body)

class ChannelAdvisorTest {
    private val insta = entry("insta", "Instagram", listOf("com.instagram.android"), listOf("www.instagram.com"))
    private val skills = testCatalog(appMd("insta", listOf("com.instagram.android"), sites = listOf("instagram.com")), siteMd("instagram.com", apps = listOf("insta")))

    @Test fun bothRoutesListed() {
        assertEquals(
            "Available channels: Instagram: app: installed (com.instagram.android), known way to do it in the app; web: instagram.com, known way to do it on the web",
            ChannelAdvisor.line(listOf(insta), skills, ChannelFacts(setOf("com.instagram.android"), emptySet(), true)),
        )
        assertEquals(
            "Available channels: Instagram: app: installed (com.instagram.android); web: instagram.com",
            ChannelAdvisor.line(listOf(insta), testCatalog(), ChannelFacts(setOf("com.instagram.android"), emptySet(), true)),
        )
    }

    @Test fun appEntryBringsItsLinkedSite() {
        val app = entry("insta", "Instagram", listOf("com.instagram.android")).copy(related = listOf("instagram.com"))
        val site = entry("instagram.com", "Instagram", domains = listOf("instagram.com")).copy(surface = Surface.Web, related = listOf("insta"))
        assertEquals(
            "Available channels: Instagram: app: installed (com.instagram.android), known way to do it in the app; web: instagram.com, known way to do it on the web",
            ChannelAdvisor.line(listOf(app, site), skills, ChannelFacts(setOf("com.instagram.android"), emptySet(), true)),
        )
        assertEquals("Available channels: Instagram: web: instagram.com, known way to do it on the web",
            ChannelAdvisor.line(listOf(site.copy(related = emptyList())), skills, ChannelFacts(emptySet(), emptySet(), true)))
    }

    @Test fun notInstalledSaysSo() {
        val l = ChannelAdvisor.line(listOf(insta), skills, ChannelFacts(emptySet(), emptySet(), true))!!
        assertTrue(l, "app: not installed" in l)
        assertFalse(l, "app: installed" in l)
    }

    @Test fun webUnavailableOmitsWeb() {
        assertEquals("Available channels: Instagram: app: installed (com.instagram.android), known way to do it in the app",
            ChannelAdvisor.line(listOf(insta), skills, ChannelFacts(setOf("com.instagram.android"), emptySet(), false)))
        assertNull(ChannelAdvisor.line(listOf(entry("web", domains = listOf("example.com"))), skills, ChannelFacts(emptySet(), emptySet(), false)))
    }

    @Test fun loggedInMarked() {
        val l = ChannelAdvisor.line(listOf(insta), skills, ChannelFacts(emptySet(), setOf("m.instagram.com"), true))!!
        assertTrue(l, l.endsWith("web: instagram.com, known way to do it on the web, signed in within Ezer (m.instagram.com)"))
        val other = ChannelAdvisor.line(listOf(insta), skills, ChannelFacts(emptySet(), setOf("example.com"), true))!!
        assertFalse(other, "signed in" in other)
    }

    @Test fun challengedMarked() {
        val l = ChannelAdvisor.line(listOf(insta), skills, ChannelFacts(emptySet(), emptySet(), true, challengedSites = setOf("www.instagram.com")))!!
        assertTrue(l, l.endsWith("web: instagram.com, known way to do it on the web, recently hit a verification or block here (www.instagram.com); the user can clear this site's data in settings"))
        val other = ChannelAdvisor.line(listOf(insta), skills, ChannelFacts(emptySet(), emptySet(), true, challengedSites = setOf("example.com")))!!
        assertFalse(other, "block" in other)
    }

    @Test fun cappedToFirstChannels() {
        val many = (1..6).map { entry("s$it", "Site$it", domains = listOf("s$it.example.com")) }
        val l = ChannelAdvisor.line(many, skills, ChannelFacts(emptySet(), emptySet(), true))!!
        assertEquals(3, l.split(" | ").size)
        assertTrue(l, l.startsWith("Available channels: Site1: ")); assertFalse(l, "Site4" in l)
    }

    @Test fun noEntriesNoLine() {
        assertNull(ChannelAdvisor.line(emptyList(), skills, ChannelFacts(emptySet(), emptySet(), true)))
        assertNull(ChannelAdvisor.line(listOf(entry("bare")), skills, ChannelFacts(emptySet(), emptySet(), true)))
    }
}
