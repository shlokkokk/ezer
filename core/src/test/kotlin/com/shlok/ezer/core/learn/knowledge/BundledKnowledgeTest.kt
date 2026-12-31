package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.cap.sandbox.FakeSandbox
import com.shlok.ezer.core.engine.agent.context.GuideRecommender
import com.shlok.ezer.core.engine.agent.context.KNOWLEDGE_BODY_LIMIT
import com.shlok.ezer.core.engine.agent.context.KNOWLEDGE_TRUNCATED_HINT
import com.shlok.ezer.core.engine.agent.context.clipBody
import com.shlok.ezer.core.engine.assembly.toolDispatcher
import com.shlok.ezer.core.model.TokenEstimate
import com.shlok.ezer.core.tool.FakeScreen
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledKnowledgeTest {
    private val bundled by lazy { KnowledgeStore.loadBundled() }
    private val catalog by lazy { GuideCatalog.loadBundled() }
    private val resources = File("src/main/resources")

    @Test fun bundledTreesPassValidationAndIndexIsCurrent() {
        val r = KnowledgeIndex.build(resources)
        assertTrue(r.errors.joinToString("\n"), r.errors.isEmpty())
        assertEquals(mapOf("app" to 22, "site" to 9, "skill" to 8), r.entries.groupingBy { it.kind }.eachCount())
        assertEquals(r.entries, catalog.rows)
    }

    @Test fun appsCarryTheirSitesDomainsForWebLinks() {
        val yt = bundled.single { it.name == "youtube" }
        assertEquals(listOf("youtube.com", "youtu.be"), yt.webDomains)
        assertTrue(bundled.filter { it.surface == Surface.Web }.all { it.webDomains.isEmpty() })
        bundled.filter { it.surface == Surface.Android && it.related.isNotEmpty() }.forEach { assertTrue(it.name, it.webDomains.isNotEmpty()) }
    }

    @Test fun sitePaceFollowsTheSiteKnowledge() {
        val site = testCatalog(siteMd("careful.example").let { (p, t) -> p to t.replace("mode: desktop\n", "mode: desktop\npace: careful\n") })
        assertEquals("careful", site.sitePace("www.careful.example"))
        assertEquals(null, catalog.sitePace("www.instagram.com"))
        assertEquals(null, catalog.sitePace("example.com"))
    }

    @Test fun appPaceFollowsTheAppKnowledgeByPackage() {
        val careful = listOf("instagram", "tiktok")
        val apps = catalog.rows.filter { it.kind == KnowledgeIndex.APP }
        for (name in careful) {
            val row = apps.single { it.name == name }
            row.packages.forEach { assertEquals(name, "careful", catalog.appPace(it)) }
        }
        apps.filter { it.name !in careful }.flatMap { it.packages }.forEach { assertEquals(it, null, catalog.appPace(it)) }
        assertEquals(null, catalog.appPace("com.example.unknown"))
        val carefulPkgs = careful.mapNotNull { n -> apps.singleOrNull { it.name == n } }.flatMap { it.packages }.sorted()
        assertEquals(carefulPkgs, catalog.carefulApps())
    }

    @Test fun everyEntryHasABody() {
        assertEquals(31, bundled.size)
        assertTrue(bundled.all { !it.body.isNullOrBlank() && it.body!!.length <= KnowledgeIndex.BODY_LIMIT })
        assertTrue(bundled.map { it.name }.containsAll(listOf("whatsapp", "amazon", "android-settings", "github.com", "youtube.com")))
    }

    @Test fun onlyDocumentsAndManifestListedScripts() {
        val roots = listOf("knowledge/apps", "knowledge/sites", "skills").map { File(resources, it) }
        val others = roots.flatMap { r -> r.walkTopDown().filter { it.isFile && it.extension !in setOf("md", "json") }.toList() }
        assertTrue(others.toString(), others.all { it.parentFile.name == "scripts" && File(it.parentFile, "manifest.json").isFile })
        assertTrue(roots.none { r -> r.walkTopDown().any { it.name.endsWith(".en.md") } })
    }

    @Test fun longBodyTruncatedWithHint() {
        val clipped = clipBody("가".repeat(KNOWLEDGE_BODY_LIMIT * 2), KNOWLEDGE_BODY_LIMIT, KNOWLEDGE_TRUNCATED_HINT)
        assertTrue(clipped.startsWith("가".repeat(KNOWLEDGE_BODY_LIMIT)))
        assertTrue(clipped.endsWith("\n" + KNOWLEDGE_TRUNCATED_HINT))
        assertTrue("${TokenEstimate.of(clipped)}", TokenEstimate.of(clipped) in KNOWLEDGE_BODY_LIMIT - 5..KNOWLEDGE_BODY_LIMIT)
        assertEquals("Short", clipBody("Short", KNOWLEDGE_BODY_LIMIT, KNOWLEDGE_TRUNCATED_HINT))
    }

    @Test fun findSkillsMatchesTaskSkill() {
        val hits = catalog.find("Send a message")
        assertTrue(hits.size <= 10)
        assertTrue(hits.any { it.kind == "skill" && it.name == "messaging" })
        assertTrue(catalog.find("WhatsApp", kind = "app").all { it.kind == "app" })
        assertTrue("whatsapp" in catalog.items.single { it.kind == "skill" && it.name == "messaging" }.apps)
        assertTrue("youtube.com" in catalog.items.single { it.kind == "skill" && it.name == "info-research" }.sites)
    }

    @Test fun skillViewReturnsAttachment() {
        val v = catalog.view("site:mail.google.com", "references/gmail-search-syntax.md") as GuideView.Found
        assertEquals("references/gmail-search-syntax.md", v.file)
        assertTrue(v.content.isNotBlank() && !v.truncated)
        val app = catalog.view("whatsapp") as GuideView.Found
        assertEquals("APP.md", app.file)
        assertTrue(app.content.contains("WhatsApp"))
        assertTrue(app.content.startsWith(UNAVAILABLE_TOOLS_NOTE + "\n"))
        assertFalse(app.content.contains("\n---\n"))
        val site = catalog.view("site:mail.google.com") as GuideView.Found
        assertTrue("references/gmail-search-syntax.md" in site.info.files)
        assertTrue((catalog.view("mail.google.com", "references/gmail-search-syntax.md") as GuideView.Found).content.isNotBlank())
        assertEquals("SKILL.md", (catalog.view("skill:messaging") as GuideView.Found).file)
    }

    @Test fun onlyAppSiteAndSkillKindsAnywhere() {
        assertEquals(setOf("app", "site", "skill"), catalog.rows.map { it.kind }.toSet())
        val defs = toolDispatcher(FakeScreen(), skills = catalog, sandbox = FakeSandbox()).definitions().joinToString("\n")
        val index = File(GuideCatalog::class.java.classLoader.getResource(KnowledgeIndex.RESOURCE)!!.toURI()).readText()
        val lines = GuideRecommender.index(catalog, "Reply to messages for me, and check the weather too").orEmpty()
        for (text in listOf(defs, index, lines)) for (old in listOf("domain:", "domains/", "domain/", "\"domain\"", "device:", "devices/", "\"base\"")) {
            assertFalse("found $old", text.contains(old))
        }
        assertTrue(lines.contains("- skill:"))
        assertTrue(catalog.scriptFiles().keys.all { it.substringBefore('/') in setOf("apps", "sites", "skills") })
    }

    @Test fun skillViewUnknownIsError() {
        assertEquals("skill_not_found", (catalog.view("nope-nothing") as GuideView.Failed).error)
        assertEquals("skill_not_found", (catalog.view("site:whatsapp") as GuideView.Failed).error)
        assertEquals("file_not_found", (catalog.view("app:whatsapp", "../x.md") as GuideView.Failed).error)
    }

    @Test fun skillsAreNeverInjectedByTaskMatch() {
        val hit = KnowledgeStore(bundled).matchTask("Send a WhatsApp message for me", 10)
        assertTrue(hit.all { e -> catalog.items.any { it.kind in setOf("app", "site") && it.name == e.name } })
    }

    @Test fun singleAsciiLetterDoesNotMatchEveryName() {
        assertTrue(catalog.find("a").isEmpty())
        assertTrue(catalog.find("z").isEmpty())
        assertTrue(catalog.find("WhatsApp", kind = "app").any { it.name == "whatsapp" })
        assertTrue(catalog.find("Whats").any { it.name == "whatsapp" })
    }
}

