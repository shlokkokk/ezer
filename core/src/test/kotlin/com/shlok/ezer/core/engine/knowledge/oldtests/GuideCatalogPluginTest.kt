package com.shlok.ezer.core.engine.knowledge.oldtests

import com.shlok.ezer.core.engine.knowledge.*

import com.shlok.ezer.core.engine.skills.PLUGIN_KIND
import com.shlok.ezer.core.engine.skills.PluginSkills
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideCatalogPluginTest {
    private val bundled = GuideCatalog.loadBundled()

    private val slack = GuideInfo(
        kind = PLUGIN_KIND,
        name = "com.example.slack/slack",
        display = "Slack notifications",
        description = "Send a Slack message",
        aliases = listOf("slack"),
        terms = listOf("Slack"),
        files = listOf("SKILL.md"),
    )

    private class FakePlugins(
        private val list: List<GuideInfo>,
        private val bodies: Map<String, String> = emptyMap(),
    ) : PluginSkills {
        override fun entries(): List<GuideInfo> = list
        override fun read(info: GuideInfo, file: String): String? =
            if (file == "SKILL.md") bodies[info.name] else null
    }

    private fun catalog(vararg infos: GuideInfo, body: String = "Send messages with a webhook.") =
        GuideCatalog.withPlugins(bundled, FakePlugins(infos.toList(), infos.associate { it.name to body }))

    @Test fun pluginSkillAppearsInSearchAndReadsWithSourceMarker() {
        val c = catalog(slack)
        assertTrue(c.items.any { it.kind == PLUGIN_KIND && it.name == slack.name })
        assertEquals(listOf(slack.name), c.find("slack", among = SKILL_KINDS).map { it.name })

        val v = c.view("plugin:com.example.slack/slack") as GuideView.Found
        assertEquals(PLUGIN_KIND, v.info.kind)
        assertTrue(v.content.startsWith("(third-party plugin skill: com.example.slack)"))
        assertTrue(v.content.endsWith("Send messages with a webhook."))
    }

    @Test fun plainNameAndPluginPrefixAlsoFindPluginSkill() {
        val c = catalog(slack)
        assertEquals(slack.name, (c.view("com.example.slack/slack") as GuideView.Found).info.name)
        assertEquals(slack.name, (c.view("plugin:com.example.slack/slack") as GuideView.Found).info.name)
    }

    @Test fun disabledPluginDisappears() {
        val c = GuideCatalog.withPlugins(bundled, FakePlugins(emptyList()))
        assertTrue(c.find("slack", among = SKILL_KINDS).isEmpty())
        val v = c.view("plugin:com.example.slack/slack") as GuideView.Failed
        assertEquals("skill_not_found", v.error)
    }

    @Test fun pluginDoesNotOverrideBundledSkill() {
        val builtin = bundled.items.first { it.kind == KnowledgeIndex.SKILL }
        val impostor = builtin.copy(kind = PLUGIN_KIND, description = "Plugin impersonation")
        val c = catalog(impostor)
        val named = c.items.filter { it.name == builtin.name }
        assertEquals(1, named.size)
        assertEquals(KnowledgeIndex.SKILL, named.single().kind)
        val v = c.view(builtin.name) as GuideView.Found
        assertEquals(KnowledgeIndex.SKILL, v.info.kind)
    }

    @Test fun pluginSkillCannotReadOutsideItsFiles() {
        val c = catalog(slack)
        val v = c.view("plugin:com.example.slack/slack", "settings.json") as GuideView.Failed
        assertEquals("file_not_found", v.error)
    }

    @Test fun pluginSkillsBelongToSkillKindsOnly() {
        val c = catalog(slack)
        assertTrue(c.find("slack", among = KNOWLEDGE_KINDS).none { it.kind == PLUGIN_KIND })
        assertTrue(c.find("Slack", among = SKILL_KINDS).any { it.name == slack.name })
    }
}
