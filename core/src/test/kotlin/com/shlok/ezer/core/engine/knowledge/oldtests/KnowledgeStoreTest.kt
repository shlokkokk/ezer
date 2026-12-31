package com.shlok.ezer.core.engine.knowledge.oldtests

import com.shlok.ezer.core.engine.knowledge.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun entry(
    name: String, display: String = name, pkgs: List<String> = emptyList(), domains: List<String> = emptyList(),
    aliases: List<String> = emptyList(), body: String? = "Body $name", surface: Surface = Surface.Android,
) = KnowledgeEntry(name, display, surface, pkgs, domains, aliases, null, "", body)

class KnowledgeStoreTest {
    private val bundled by lazy { KnowledgeStore.loadBundled() }

    @Test fun byPackageFindsWechat() {
        val e = KnowledgeStore(bundled).byPackage("com.whatsapp")
        assertNotNull(e); assertEquals("WhatsApp", e!!.display)
        assertTrue(e.body!!.contains("Contacts"))
    }

    @Test fun trialComesOnlyFromLearnedDraft() {
        val bundledA = listOf(entry("a", pkgs = listOf("p.a")))
        assertTrue(!KnowledgeStore(bundledA).byPackage("p.a")!!.trial)
        val trial = KnowledgeStore(bundledA, learnedNotes = mapOf("a" to LearnedNote("- Draft", trial = true))).byPackage("p.a")!!
        assertTrue(trial.trial)
        assertTrue(trial.body!!.contains("- Draft") && trial.body!!.contains("on trial"))
        val verified = KnowledgeStore(bundledA, learnedNotes = mapOf("a" to LearnedNote("- Verified addition", trial = false))).byPackage("p.a")!!
        assertTrue(!verified.trial && verified.body!!.contains("- Verified addition"))
        assertEquals(KnowledgeStore(bundledA).byPackage("p.a")!!.body, KnowledgeStore(bundledA, learnedNotes = mapOf("a" to LearnedNote("- x", true))).builtIn("a"))
    }

    @Test fun matchTaskByAlias() {
        val hit = KnowledgeStore(bundled).matchTask("Message Sam on whatsapp for me")
        assertEquals("whatsapp", hit.first().name)
    }

    @Test fun matchTaskUsesWordBoundariesForAscii() {
        assertTrue(KnowledgeStore(listOf(entry("mm", aliases = listOf("mm")))).matchTask("run command now").isEmpty())
    }

    @Test fun matchTaskByDomainAndBodyFirst() {
        val store = KnowledgeStore(listOf(
            entry("stub", "Some site", domains = listOf("example.com"), body = null, surface = Surface.Web),
            entry("full", "Some site", domains = listOf("example.com"), surface = Surface.Web),
        ))
        assertEquals(listOf("full", "stub"), store.matchTask("Open https://www.example.com/a", 5).map { it.name })
    }

    @Test fun appWithoutHandwrittenProfileUsesSkillBody() {
        val e = KnowledgeStore(bundled).byPackage("com.amazon.mShop.android.shopping")
        assertNotNull(e); assertTrue(e!!.body!!.contains("Amazon"))
    }

    @Test fun handwrittenProfileBodyComesFirst() {
        val body = KnowledgeStore(bundled).byPackage("com.whatsapp")!!.body!!
        assertTrue(body.startsWith("## What it is"))
        assertTrue(body.contains("## Layout"))
    }

    @Test fun appAndSiteAreCrossLinked() {
        val store = KnowledgeStore(bundled)
        val app = store.byPackage("com.google.android.youtube")!!
        val site = store.byDomain("www.youtube.com")!!
        assertEquals(Surface.Android, app.surface); assertEquals(listOf("youtube.com"), app.related)
        assertEquals(Surface.Web, site.surface); assertEquals(listOf("youtube"), site.related)
        assertEquals("youtube", site.service)
        assertEquals(1, store.matchTask("Use YouTube to check today's popular list", 5).count { it.service == "youtube" })
    }

    @Test fun profileMergesStubAliases() {
        val e = KnowledgeStore(bundled).byPackage("com.instagram.android")!!
        assertNotNull(e.body); assertTrue("insta" in e.aliases); assertEquals("android", e.surface.name.lowercase())
    }

    @Test fun genericAndNumericAliasesDoNotOverMatch() {
        val store = KnowledgeStore(bundled)
        assertTrue(store.matchTask("Set an alarm for me", 5).none { it.name == "android-settings" })
        assertTrue(store.matchTask("Pay 58 dollars", 5).none { it.name == "58.com" })
        assertEquals("instagram", store.matchTask("Open Instagram").first().name)
        assertTrue(store.matchTask("Open Settings and report the Android version", 5).any { it.name == "android-settings" })
    }

    @Test fun brandWordFollowedByAnotherAppNameDoesNotPickTheBrandsShopDoc() {
        val store = KnowledgeStore(bundled + listOf(
            entry("mi.com", "Xiaomi Store", domains = listOf("mi.com"), aliases = listOf("Xiaomi Store", "Xiaomi website", "Xiaomi"), surface = Surface.Web),
            entry("market", "App Store", pkgs = listOf("com.example.market"), aliases = listOf("App Store")),
        ))
        val goal = "Open the Xiaomi app store, search \"YouTube\" and tell me the rating"
        assertTrue(store.matchTask(goal, 5).none { it.name == "mi.com" })
        assertTrue(store.matchTask(goal, 5, installed = listOf("com.example.market" to "App Store")).none { it.name == "mi.com" })
        assertTrue(store.matchTask("How much is a fitness band on the Xiaomi Store", 5).any { it.name == "mi.com" })
        assertTrue(store.matchTask("How much is a Xiaomi phone", 5).any { it.name == "mi.com" })
    }

    @Test fun installedLabelsAlsoCountAsAnotherAppName() {
        val store = KnowledgeStore(listOf(entry("brand", "Somebrand Store", aliases = listOf("Somebrand"), surface = Surface.Web)))
        assertTrue(store.matchTask("Open Somebrand Park and take a look", 5).isNotEmpty())
        assertTrue(store.matchTask("Open Somebrand Park and take a look", 5, installed = listOf("com.brand.fun" to "Park")).isEmpty())
    }

    @Test fun installedAppsDocsComeFirst() {
        val store = KnowledgeStore(listOf(
            entry("a", "A", pkgs = listOf("p.a"), aliases = listOf("Shopping Helper A")),
            entry("b", "BeeBee", pkgs = listOf("p.b"), aliases = listOf("BeeBee")),
        ))
        val text = "Use BeeBee to compare prices on Shopping Helper A"
        assertEquals("a", store.matchTask(text, 1).single().name)
        assertEquals("b", store.matchTask(text, 1, installed = listOf("p.b" to "BeeBee")).single().name)
    }

    @Test fun linksComeFromTheIndex() {
        val loader = fixtureLoader(mapOf(appMd("demo", listOf("com.example.app"),
            extra = "links: [\"Scan | someapp://scan\", \"Promo page | https://m.example.com/a | com.example.app\"]\n")))
        val e = KnowledgeStore(KnowledgeStore.loadBundled(loader)).byPackage("com.example.app")!!
        assertEquals(listOf(Link("Scan", "someapp://scan"), Link("Promo page", "https://m.example.com/a", "com.example.app")), e.links)
        assertEquals("Body demo", e.body)
    }

    @Test fun bundledProfilesKeepTheirLinks() {
        bundled.forEach { e -> e.links.forEach { assertNull(com.shlok.ezer.core.engine.tool.LinkRules.check(null, it.uri, it.packageName)) } }
    }

    @Test fun domainMatchesRespectWordBoundaries() {
        val x = KnowledgeStore(listOf(entry("x", domains = listOf("x.com"))))
        assertTrue(x.matchTask("Open https://x.com/home").any { it.name == "x" })
        assertTrue(x.matchTask("Compare xx.com and xxx.com").none { it.name == "x" })
        val reddit = KnowledgeStore(listOf(entry("reddit", domains = listOf("reddit.com"))))
        assertTrue(reddit.matchTask("Look at nreddit.com").none { it.name == "reddit" })
        assertTrue(reddit.matchTask("Open https://www.reddit.com/r/1").any { it.name == "reddit" })
    }
}
