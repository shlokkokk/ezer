package com.shlok.ezer.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PluginSkillsProviderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val root get() = File(tmp.root, "plugins")

    private fun plugin(
        id: String,
        skills: String = """[{"name":"workchat","path":"skills/workchat","display":"chat notification"}]""",
    ): PluginRecord {
        val dir = File(root, id).apply { mkdirs() }
        File(dir, "manifest.json").writeText(
            """{"schema":1,"id":"$id","name":"$id","version":"1.0.0","kind":"capability","skills":$skills}""",
        )
        return PluginRecord(id, id, "1.0.0", enabled = true, skillNames = listOf("workchat"))
    }

    private fun writeSkill(id: String, name: String, text: String) {
        File(root, "$id/skills/$name").mkdirs()
        File(root, "$id/skills/$name/SKILL.md").writeText(text)
    }

    private fun provider(vararg records: PluginRecord) = PluginSkillsProvider({ records.toList() }, root)

    @Test fun onlyEnabledPluginsAreListed() {
        val a = plugin("com.example.a")
        val b = plugin("com.example.b")
        writeSkill("com.example.a", "workchat", "---\nname: workchat\n---\nA")
        writeSkill("com.example.b", "workchat", "---\nname: workchat\n---\nB")
        val entries = provider(a, b.copy(enabled = false)).entries()
        assertEquals(listOf("com.example.a/workchat"), entries.map { it.name })
        assertEquals("plugin", entries.single().kind)
    }

    @Test fun frontMatterBecomesSearchableMetadata() {
        val p = plugin("com.example.workchat")
        writeSkill(
            "com.example.workchat", "workchat",
            "---\nname: workchat\ndisplay: WorkChat\ndescription: send a message\naliases: [fs, lark]\napps: [WorkChat]\ndomains: [open.workchat.cn]\n---\nbody",
        )
        val info = provider(p).entries().single()
        assertEquals("chat notification", info.display)
        assertEquals("send a message", info.description)
        assertEquals(listOf("fs", "lark"), info.aliases)
        assertEquals(listOf("WorkChat", "open.workchat.cn"), info.terms)
        assertEquals(listOf("SKILL.md"), info.files)
        assertEquals("com.example.workchat/workchat", info.name)
    }

    @Test fun readReturnsBodyWithoutFrontMatter() {
        val p = plugin("com.example.workchat")
        writeSkill("com.example.workchat", "workchat", "---\nname: workchat\n---\nbody content")
        val prov = provider(p)
        val info = prov.entries().single()
        assertEquals("body content", prov.read(info, "SKILL.md"))
        assertNull(prov.read(info, "references/x.md"))
    }

    @Test fun brokenSkillIsSkippedWithoutDroppingThePlugin() {
        val p = plugin(
            "com.example.workchat",
            skills = """[{"name":"missing","path":"skills/missing"},{"name":"blank","path":"skills/blank"},{"name":"ok","path":"skills/ok"}]""",
        )
        File(root, "com.example.workchat/skills/blank").mkdirs()
        File(root, "com.example.workchat/skills/blank/SKILL.md").writeText("---\nname: blank\n---\n   ")
        writeSkill("com.example.workchat", "ok", "---\nname: ok\n---\nOK")
        assertEquals(listOf("com.example.workchat/ok"), provider(p).entries().map { it.name })
    }

    @Test fun skillPathOutsideSkillsIsIgnored() {
        val p = plugin(
            "com.example.workchat",
            skills = """[{"name":"workchat","path":"skills/../outside"}]""",
        )
        File(tmp.root, "outside").mkdirs()
        File(tmp.root, "outside/SKILL.md").writeText("---\nname: workchat\n---\noutside")
        assertTrue(provider(p).entries().isEmpty())
    }

    @Test fun duplicateSkillNamesAcrossPluginsStayNamespaced() {
        val a = plugin("com.example.a")
        val b = plugin("com.example.b")
        writeSkill("com.example.a", "workchat", "---\nname: workchat\n---\nA")
        writeSkill("com.example.b", "workchat", "---\nname: workchat\n---\nB")
        assertEquals(
            listOf("com.example.a/workchat", "com.example.b/workchat"),
            provider(a, b).entries().map { it.name },
        )
    }
}
