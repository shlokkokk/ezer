package com.shlok.ezer.core.engine.general

import com.shlok.ezer.core.assembly.toolDispatcher
import com.shlok.ezer.core.engine.knowledge.GuideCatalog
import com.shlok.ezer.core.engine.skills.InMemoryPersonalSkills
import com.shlok.ezer.core.engine.skills.SkillStatus
import com.shlok.ezer.core.engine.skills.personalSkill
import com.shlok.ezer.core.tool.FakeScreen
import com.shlok.ezer.core.engine.memory.UserUtterances
import kotlinx.coroutines.test.runTest
import com.shlok.ezer.core.engine.skills.PersonalSkill
import com.shlok.ezer.core.engine.skills.PersonalSkills
import com.shlok.ezer.core.engine.skills.SkillFetch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class SkillsOldNewTest {
    private val bundled = GuideCatalog.loadBundled()

    @Test fun `looking up gives the same answers`() = runTest {
        val own = InMemoryPersonalSkills(personalSkill("order-coffee", description = "Order coffee"), personalSkill("long", body = "## Steps\n" + "x".repeat(20_000)), personalSkill("trial", status = SkillStatus.trial), personalSkill("off", status = SkillStatus.suspended))
        val library = GuideCatalog.withPersonal(bundled, own)
        for (store in listOf(own, null)) {
            val b = OldNew(toolDispatcher(FakeScreen(), skills = library, utterances = UserUtterances(), personalSkills = store),
                listOf(ShelfSearch.knowledge(library), ShelfRead.knowledge(library) { false }, ShelfSearch.skills(library), ShelfRead.skills(library, store) { false }))
            b.sheets()
            for (q in listOf("coffee", "whatsapp", "document", "mail", " maps ", "zz", "a", "", " ", "q".repeat(201))) for (tool in listOf("knowledge_search", "skill_search")) for (kind in listOf(null, "app", "site", "zz"))
                b.call(tool, """{"query":"$q"${kind?.let { ",\"kind\":\"$it\"" } ?: ""}}""")
            b.call("skill_search", "{}"); b.call("skill_read", "{}"); b.call("knowledge_read", """{"name":" "}""")
            for (name in library.items.map { it.name } + library.items.map { "${it.kind}:${it.name}" } + listOf("nothing", " documents ", "off", "app:", "'<b>")) for (tool in listOf("knowledge_read", "skill_read")) for (file in listOf(null, "SKILL.md", "./APP.md", "no.md", " ", "../x"))
                b.call(tool, """{"name":"$name"${file?.let { ",\"file_path\":\"$it\"" } ?: ""}}""")
            b.expect()
        }
    }

    private fun md(name: String = "order-coffee", steps: String = "1. Open the coffee app", extra: String = "", head: String = "display: Order coffee\ndescription: Use when the user wants coffee") =
        "---\nname: $name\n$head\n$extra---\n## Entry point\nOpen it.\n## Steps\n$steps\n## Common pitfalls\nNone.\n## What counts as done\nIt shows.\n## When to stop and hand over to the user\nBefore payment."

    @Test fun `saving gives the same answers`() = runTest {
        fun store() = InMemoryPersonalSkills(personalSkill("mine", description = "Mine").copy(outcomes = listOf("ok"), baseHash = "h", replacesDraftOf = "r"), personalSkill("from-web").copy(source = "imported")).apply { putPending("d1", personalSkill("order-tea")) }
        val before = store(); val now = store()
        fun said() = UserUtterances().apply { add("Create a skill for me: when ordering coffee, check coupons") }
        val old = toolDispatcher(FakeScreen(), skills = GuideCatalog.withPersonal(bundled, before), utterances = said(), personalSkills = before)
        val names = old.index.names
        val b = OldNew(old, listOf(SkillSaveTool(now, GuideCatalog.withPersonal(bundled, now), said()) { names }))
        b.sheets()
        fun call(markdown: String?, quote: String? = "Create a skill for me", version: String? = null) =
            "{" + listOfNotNull(markdown?.let { "\"markdown\":${JsonPrimitive(it)}" }, quote?.let { "\"quote\":${JsonPrimitive(it)}" }, version?.let { "\"version\":${JsonPrimitive(it)}" }).joinToString(",") + "}"
        val v = PersonalSkills.version(before.get("mine")!!.markdown)
        val docs = listOf(null, "", " ", "x", "---\nname: a\n---", md(), md("Order Coffee"), md("mine"), md("order-tea"), md("documents"), md("from-web"), md("messaging"), md(steps = "1. " + "x".repeat(4_001)), md("tool", "1. Use `phone_fly`"), md("tool", "1. Use `web_navigate`"),
            md("script", "1. Run `scripts/extract_pdf.py`"), md("script", "1. Use `run_bundled_script` with skills/documents/scripts/extract_pdf.py"), md("script", "1. Run scripts/none.py"), md("secret", "1. Type password 123456"), md("nodesc", head = "display: x"), md("learned", extra = "source: learned\nlearned_from: r\nupdates: x\n"),
            md("crlf").replace("\n", "\r\n"), md("nosec").replace("## Steps", "## Stepz"), "\n\n" + md("lead") + "\n\n", "```markdown\n" + md("fence") + "\n```", md("late", steps = "```\n## Steps\n```"))
        for (d in docs) for (q in listOf("Create a skill for me", "never said", null, " ")) for (ver in listOf(null, "000000000000", v, " ")) b.call("skill_save", call(d, q, ver))
        b.expect()
        fun state(s: InMemoryPersonalSkills) = s.list().map { it.copy(createdAt = it.createdAt.coerceAtMost(1)) }.toString() + s.pending()
        assertEquals(state(before), state(now))
    }

    private fun zip(files: Map<String, String>) = java.io.ByteArrayOutputStream().also { out -> java.util.zip.ZipOutputStream(out).use { z -> files.forEach { (n, t) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()) } } }.toByteArray()
    private fun other(name: String, more: String = "") = "---\nname: $name\ndescription: Makes $name ${"d".repeat(3000)}\n$more---\n# $name\nDo it."
    private val shelf: Map<String, ByteArray> = mapOf(
        "/one.md" to other("one").toByteArray(), "/ezer.md" to md("ezer-form").toByteArray(), "/builtin.md" to other("documents", "display: Docs\n").toByteArray(), "/none.txt" to ByteArray(0), "/mine.md" to other("mine").toByteArray(),
        "/three.zip" to zip(mapOf("r/skills/a/SKILL.md" to other("a"), "r/skills/a/scripts/x.py" to "import requests\nprint(1)", "r/skills/b/SKILL.md" to other("b"), "r/skills/c/SKILL.md" to other("c", "title: See\nallowed-tools: Bash\n"))),
        "/many.zip" to zip((1..31).associate { "r/skills/s$it/SKILL.md" to other("s$it") }), "/empty.zip" to zip(mapOf("r/readme.txt" to "x")),
        "/gh" to zip(mapOf("repo-1/skills/g/SKILL.md" to other("g"), "repo-1/skills/h/SKILL.md" to other("h"))))
    private val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
        val u = chain.request().url
        val body = if (u.host == "codeload.github.com") shelf["/gh"] else if (u.host == "api.github.com") null else shelf[u.encodedPath]
        if (u.encodedPath == "/down") throw java.io.IOException("no route")
        okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(if (body == null) 404 else 200).message("m").body(okhttp3.ResponseBody.create(null, body ?: ByteArray(0))).build()
    }.build()
    private val sources = shelf.keys.map { "https://x.example$it" } + listOf("https://x.example/down", "https://x.example/404", "owner/repo", "https://github.com/owner/repo/tree/main/skills/g", "ftp://x", "word")

    private fun both(before: PersonalSkills, now: PersonalSkills): OldNew {
        fun said() = UserUtterances().apply { add("Import these skills please: " + sources.joinToString(" ")) }
        val fetch = SkillFetch(http)
        val old = toolDispatcher(FakeScreen(), skills = GuideCatalog.withPersonal(bundled, before), utterances = said(), personalSkills = before, skillFetch = fetch)
        return OldNew(old, listOf(SkillImportTool(now, GuideCatalog.withPersonal(bundled, now), fetch, said()) { old.index.names }))
    }
    private fun state(s: PersonalSkills) = s.list().map { it.copy(createdAt = 0, origin = it.origin?.copy(importedAt = 0)) }.joinToString("\n") + s.list().map { s.files(it.name) }

    @Test fun `importing gives the same answers`() = runTest {
        val before = InMemoryPersonalSkills(personalSkill("mine")); val now = InMemoryPersonalSkills(personalSkill("mine"))
        val b = both(before, now)
        b.sheets()
        for (s in sources + "https://x.example/other" + " ") for (which in listOf(null, "[]", "[\"a\"]", "[\"b\",\"zz\"]", "[\"s1\",\"s2\"]", "\"a\"", "[1]")) b.call("skill_import", """{"source":"$s"${which?.let { ",\"skills\":$it" } ?: ""}}""")
        b.call("skill_import", "{}")
        b.expect()
        assertEquals(state(before), state(now))
    }

    @Test fun `one skill that cannot be kept does not hide the others`() = runTest {
        class Half(private val inner: InMemoryPersonalSkills) : PersonalSkills by inner {
            override fun putImported(s: PersonalSkill, files: Map<String, ByteArray>, pendingId: String?) = if (s.name == "b") error("disk full") else inner.putImported(s, files, pendingId)
        }
        val now = Half(InMemoryPersonalSkills())
        val r = both(InMemoryPersonalSkills(), now).new("skill_import", """{"source":"https://x.example/three.zip"}""").content
        assertEquals(listOf("a", "c"), now.list().map { it.name }.sorted())
        assertEquals("[\"b\"]", r["notImported"].toString())
        assertEquals("save_failed", both(InMemoryPersonalSkills(), now).new("skill_import", """{"source":"https://x.example/three.zip","skills":["b"]}""").content.getValue("error").jsonPrimitive.content)
    }
}
