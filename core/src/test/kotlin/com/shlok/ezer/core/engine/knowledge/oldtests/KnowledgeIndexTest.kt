package com.shlok.ezer.core.engine.knowledge.oldtests

import com.shlok.ezer.core.engine.knowledge.*

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class KnowledgeIndexTest {
    private fun errors(vararg files: Pair<String, String>): List<String> {
        val root = Files.createTempDirectory("kn").toFile().apply { deleteOnExit() }
        files.forEach { (p, t) -> File(root, p).apply { parentFile.mkdirs() }.writeText(t) }
        return KnowledgeIndex.build(root).errors
    }

    private fun assertError(part: String, vararg files: Pair<String, String>) {
        val e = errors(*files)
        assertTrue("expected an error with '$part', got $e", e.any { part in it })
    }

    @Test fun validTreeIndexesAllKinds() {
        val loader = fixtureLoader(mapOf(
            appMd("shop", listOf("com.shop"), sites = listOf("shop.com"), extra = "package_aliases: [\"Little Shop | com.shop\"]\n"),
            siteMd("shop.com", apps = listOf("shop"), body = "See `references/a.md`", domains = listOf("shop.com", "www.shop.cn")),
            "knowledge/sites/shop.com/references/a.md" to "Attachment",
            skillMd("buy", apps = listOf("shop"), sites = listOf("shop.com"), extra = "terms: [shopping]\n"),
        ))
        val rows = GuideCatalog.loadBundled(loader).rows
        assertEquals(listOf("app:shop", "site:shop.com", "skill:buy"), rows.map { "${it.kind}:${it.name}" })
        assertEquals(mapOf("Little Shop" to "com.shop"), rows[0].packageAliases)
        assertEquals(listOf("shopping"), rows[2].terms)
        assertEquals(listOf("shop.com", "shop.cn"), rows[1].domains)
        assertEquals(listOf("references/a.md"), rows[1].files)
    }

    @Test fun requiredFieldsAndLimits() {
        assertError("Missing header", "knowledge/apps/a/APP.md" to "no header")
        assertError("must match the directory name", appMd("a", listOf("p.a")).let { (p, t) -> p.replace("/a/", "/b/") to t })
        assertError("Missing packages", appMd("a", emptyList()))
        assertError("Unknown header key assistent", appMd("a", listOf("p.a"), extra = "assistent: Helper\n"))
        listOf("risk: read", "status: draft", "updated: 2026-10-24", "verified_on: x")
            .forEach { assertError("Unknown header key ${it.substringBefore(':')}", appMd("a", listOf("p.a"), extra = "$it\n")) }
        assertError("Only skills may use terms", appMd("a", listOf("p.a"), extra = "terms: [shopping]\n"))
        assertError("Only skills may use terms", siteMd("a.com").let { (p, t) -> p to t.replace("mode: desktop\n", "mode: desktop\nterms: [shopping]\n") })
        assertError("description exceeds", appMd("a", listOf("p.a")).let { (p, t) -> p to t.replace("description: Notes for a", "description: " + "L".repeat(121)) })
        assertError("over 4000", appMd("a", listOf("p.a"), body = "w".repeat(4001)))
        assertError("mode must be", siteMd("a.com").let { (p, t) -> p to t.replace("mode: desktop\n", "") })
        assertError("pace must be", siteMd("a.com").let { (p, t) -> p to t.replace("mode: desktop\n", "mode: desktop\npace: slow\n") })
        assertError("pace must be", appMd("a", listOf("p.a"), extra = "pace: slow\n"))
        assertError("Only apps and sites may set pace", skillMd("s", extra = "pace: careful\n"))
        assertTrue(errors(appMd("a", listOf("p.a"), extra = "pace: careful\n")).isEmpty())
        val careful = siteMd("a.com").let { (p, t) -> p to t.replace("mode: desktop\n", "mode: desktop\npace: careful\n") }
        assertTrue(errors(careful).isEmpty())
        assertError("must be listed in domains", siteMd("a.com", domains = listOf("b.com")))
        assertError("missing SKILL.md", "skills/x/notes.md" to "x")
        assertError("links entry file:///sdcard/a is not allowed", appMd("a", listOf("p.a"), extra = "links: [\"File | file:///sdcard/a\"]\n"))
        assertTrue(errors(skillMd("long", body = "w".repeat(5000))).isEmpty())
    }

    @Test fun uniqueNamesPackagesAndDomains() {
        assertError("Package p.a is declared by several apps", appMd("a", listOf("p.a")), appMd("b", listOf("p.a")))
        assertError("Domain a.com is declared by several sites", siteMd("a.com"), siteMd("b.com", domains = listOf("b.com", "a.com")))
        assertError("Duplicate name dup", appMd("dup", listOf("p.a")), skillMd("dup"))
    }

    @Test fun linksMustExistBothWays() {
        assertError("site a.com listed in sites does not exist", appMd("a", listOf("p.a"), sites = listOf("a.com")))
        assertError("apps is missing a", appMd("a", listOf("p.a"), sites = listOf("a.com")), siteMd("a.com"))
        assertError("app nope listed in apps does not exist", skillMd("s", apps = listOf("nope")))
    }

    @Test fun referencedAttachmentsMustExist() {
        assertError("attachment references/x.md does not exist", appMd("a", listOf("p.a"), body = "Read `references/x.md`"))
        assertTrue(errors(appMd("a", listOf("p.a"), body = "Read `references/x.md` of `skill:s`"), skillMd("s"), "skills/s/references/x.md" to "x").isEmpty())
        assertError("referenced skill:t does not exist", appMd("a", listOf("p.a"), body = "See skill:t"))
        assertError("scripts/run.py, marked runnable in the manifest, does not exist", skillMd("s"), "skills/s/scripts/manifest.json" to """[{"file":"scripts/run.py","runnable":true}]""")
    }

    @Test fun localPathsRejectedExceptLicenseFiles() {
        assertTrue(errors(appMd("a", listOf("p.a"), body = "See /Users/me/x")).any { "local machine path" in it })
        assertTrue(errors(appMd("a", listOf("p.a")), "knowledge/apps/a/assets/LICENSE.md" to "/Users/me/x").isEmpty())
    }
}
