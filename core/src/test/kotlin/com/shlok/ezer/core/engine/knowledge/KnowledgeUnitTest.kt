package com.shlok.ezer.core.engine.knowledge

import com.shlok.ezer.core.agent.RunOutcome
import com.shlok.ezer.core.agent.TaskState
import com.shlok.ezer.core.learn.knowledge.GuideInfo as LegacyGuideInfo
import com.shlok.ezer.core.learn.skills.ActionLine
import com.shlok.ezer.core.learn.skills.PersonalSkill
import com.shlok.ezer.core.learn.skills.PersonalSkills
import com.shlok.ezer.core.learn.skills.PluginSkills
import com.shlok.ezer.core.learn.skills.SkillStatus
import com.shlok.ezer.core.learn.teach.TeachSkill
import com.shlok.ezer.core.tool.ToolIndex
import com.shlok.ezer.core.tool.ToolInfo
import com.shlok.ezer.core.tool.Verb
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeUnitTest {

    @Test
    fun `bug 4 channel advisor uses colon separator instead of em dash`() {
        val entry = KnowledgeEntry(
            name = "notes",
            display = "Notes",
            surface = Surface.Android,
            packages = listOf("com.example.notes"),
            domains = listOf("notes.example.com"),
            aliases = listOf("memo"),
            open = "com.example.notes",
            description = "Notes app",
            body = "Tap plus to add.",
        )
        val line = ChannelAdvisor.line(
            entries = listOf(entry),
            skills = null,
            facts = ChannelFacts(
                installed = setOf("com.example.notes"),
                loggedInSites = setOf("notes.example.com"),
                webAvailable = true,
            ),
        )
        assertNotNull(line)
        assertFalse("Must not contain U+2014 em dash: $line", line!!.contains('\u2014'))
        assertTrue(line.contains("Notes: app: installed (com.example.notes)"))
    }

    @Test
    fun `site match picks most specific domain`() {
        assertEquals(11, SiteMatch.score("www.sub.example.com", listOf("example.com")))
        assertNull(SiteMatch.score("other.org", listOf("example.com")))
        val best = SiteMatch.best(
            "mail.example.com",
            listOf("a" to listOf("example.com"), "b" to listOf("mail.example.com")),
        ) { it.second }
        assertEquals(listOf("b"), best.map { it.first })
    }

    @Test
    fun `front matter parses strings lists and preserves body`() {
        val md = """
            ---
            name: demo
            aliases: ["one, two", 'three']
            # comment
            display: "Demo App"
            ---
            Hello body.
        """.trimIndent()
        val (meta, body) = FrontMatter.parse(md)
        assertEquals("demo", meta["name"])
        assertEquals("Demo App", meta["display"])
        assertEquals(listOf("one, two", "three"), meta["aliases"])
        assertEquals("Hello body.", body)
    }

    @Test
    fun `script manifest filters unsafe paths and checks network`() {
        val raw = ScriptManifest.encode(
            listOf(
                ScriptEntry("scripts/ok.py", runnable = true, network = false),
                ScriptEntry("../../escape.py", runnable = true, network = false),
                ScriptEntry("scripts/net.py", runnable = true, network = true),
            ),
        )
        val parsed = ScriptManifest.parse(raw)
        assertEquals(listOf("scripts/ok.py", "scripts/net.py"), parsed.map { it.file })
        assertEquals(false to ScriptManifest.NEEDS_NETWORK, ScriptManifest.effectiveRunnable(parsed[1], false))
        assertEquals(true to null, ScriptManifest.effectiveRunnable(parsed[1], true))
    }

    @Test
    fun `site command parser validates header and args`() {
        val src = """
            /* ezer-command
            name: search_items
            description: Search items
            returns: array of items
            arg: query string required - search text
            */
            return [];
        """.trimIndent()
        val parsed = SiteCommandFile.parse("scripts/search_items.js", src)
        assertTrue(parsed.errors.isEmpty())
        assertNotNull(parsed.decl)
        assertNull(SiteCommandFile.checkArgs(parsed.decl!!, JsonObject(mapOf("query" to JsonPrimitive("shoes")))))
        assertNotNull(SiteCommandFile.checkArgs(parsed.decl, JsonObject(mapOf("extra" to JsonPrimitive(1)))))
    }

    @Test
    fun `app candidates disambiguates named and kind spans`() = runBlocking {
        val installed = listOf("Sky Mail" to "com.sky.mail", "Clock" to "com.sys.clock")
        val hits = AppCandidates.resolve("open sky mail and clock", installed, lookup = null)
        assertTrue(hits.any { it.pkg == "com.sky.mail" })
        assertNotNull(AppCandidates.line(hits))
    }

    @Test
    fun `app knowledge trial transitions match state machine`() {
        val draft = AppKnowledgeDraft(
            id = "d1",
            appName = "notes",
            packageName = "com.example.notes",
            markdown = "- Entry is bottom tab.",
            sourceRun = "r1",
            stage = AppKnowledgeStage.Trial,
            createdAt = 1L,
            lesson = true,
        )
        val afterBad1 = AppKnowledgeTrial.next(draft, false)
        assertEquals(AppKnowledgeStage.Trial, afterBad1.stage)
        val afterBad2 = AppKnowledgeTrial.next(afterBad1, false)
        assertEquals(AppKnowledgeStage.Archived, afterBad2.stage)
        val verified = AppKnowledgeTrial.next(draft, true)
        assertEquals(AppKnowledgeStage.Verified, verified.stage)

        val kind = AppKnowledgeDrafter.kind(
            end = TaskState.Succeeded("ok"),
            outcome = RunOutcome.Done,
            lines = (1..5).map { ActionLine(it, "tap", "Btn", "com.example.notes", true, null, false) },
            tools = ToolIndex(emptyList()),
        )
        assertEquals(AppRunKind.Done, kind)
    }

    @Test
    fun `app knowledge valid allows known backticked tool and rejects unknown tool`() {
        val tapTool = object : ToolInfo {
            override val name = "tap_text"
            override val verb = Verb.Tap
            override val capability: String? = null
            override val batchable = false
            override val routable = true
            override val label: String? = null
        }
        val tools = ToolIndex(listOf(tapTool))
        assertTrue(AppKnowledgeDrafter.valid("- Known tool `tap_text` appears here.", tools))
        assertFalse(AppKnowledgeDrafter.valid("- Unknown tool `fake_tool` appears here.", tools))
    }

    @Test
    fun `guide catalog prepends teach use note, detects invalid utf8 binary, and emits plugin id`() {
        val demo = PersonalSkill(
            name = "demo-skill",
            markdown = "---\nname: demo-skill\ndisplay: Demo\ndescription: Demo desc\nsource: demonstrated\n---\nBody.",
            status = SkillStatus.active,
            learnedFrom = "teach:0123456789abcdef0123456789abcdef",
            replacesDraftOf = null,
            createdAt = 1L,
            outcomes = emptyList(),
            source = TeachSkill.SOURCE,
        )
        val imported = PersonalSkill(
            name = "imp-skill",
            markdown = "---\nname: imp-skill\ndisplay: Imp\ndescription: Imp desc\n---\nBody.",
            status = SkillStatus.active,
            learnedFrom = null,
            replacesDraftOf = null,
            createdAt = 1L,
            outcomes = emptyList(),
            source = PersonalSkill.SOURCE_IMPORTED,
        )
        val badUtf8 = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x80.toByte())
        val personal = object : PersonalSkills {
            override fun list(): List<PersonalSkill> = listOf(demo, imported)
            override fun get(name: String): PersonalSkill? = list().firstOrNull { it.name == name }
            override fun put(s: PersonalSkill) = Unit
            override fun remove(name: String) = Unit
            override fun update(name: String, transform: (PersonalSkill) -> PersonalSkill?): PersonalSkill? = null
            override fun pending(): List<PersonalSkill> = emptyList()
            override fun drafts(): Map<String, PersonalSkill> = emptyMap()
            override fun putPending(id: String, s: PersonalSkill) = Unit
            override fun approve(id: String, editedMarkdown: String?): PersonalSkill? = null
            override fun reject(id: String) = Unit
            override fun files(name: String): List<String> = if (name == "imp-skill") listOf("data.bin") else emptyList()
            override fun readFile(name: String, rel: String): ByteArray? = if (name == "imp-skill" && rel == "data.bin") badUtf8 else null
            override fun putImported(s: PersonalSkill, files: Map<String, ByteArray>, pendingId: String?) = Unit
        }
        val pluginInfo = LegacyGuideInfo(
            kind = "plugin",
            name = "acme-plugin/helper",
            display = "Friendly Helper Name",
            description = "Helps",
            aliases = emptyList(),
            terms = emptyList(),
            files = listOf("SKILL.md"),
        )
        val plugins = object : PluginSkills {
            override fun entries(): List<LegacyGuideInfo> = listOf(pluginInfo)
            override fun read(info: LegacyGuideInfo, file: String): String? = "Plugin body"
        }
        val catalog = GuideCatalog.withPersonal(GuideCatalog.loadBundled(), personal, plugins = plugins)

        val demoView = catalog.view("personal:demo-skill", among = SKILL_KINDS) as GuideView.Found
        assertTrue(demoView.content.startsWith(TeachSkill.USE_NOTE))

        val binView = catalog.view("personal:imp-skill", file = "data.bin", among = SKILL_KINDS) as GuideView.Found
        assertEquals(0, binView.totalChars)
        assertTrue(binView.content.startsWith("(Binary file, 3 bytes,"))

        val pluginView = catalog.view("plugin:acme-plugin/helper", among = SKILL_KINDS) as GuideView.Found
        assertTrue(pluginView.content.startsWith("(third-party plugin skill: acme-plugin)\n"))
    }
}
