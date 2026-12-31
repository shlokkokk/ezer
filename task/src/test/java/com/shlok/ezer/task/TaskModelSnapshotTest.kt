package com.shlok.ezer.task

import com.shlok.ezer.chat.ConversationSettings
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.core.engine.agent.model.GroupPool
import com.shlok.ezer.core.engine.model.ModelSession
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.GroupMember
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelGroup
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.settings.AesGcmKeyCipher
import com.shlok.ezer.settings.ModelChoice
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.settings.choose
import com.shlok.ezer.settings.connect
import com.shlok.ezer.settings.ensureConfig
import com.shlok.ezer.settings.removeProvider
import com.shlok.ezer.settings.saveGroup
import com.shlok.ezer.settings.setFallback
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskModelSnapshotTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun providers() = ProviderStore(tmp.newFolder("providers"), AesGcmKeyCipher { key }) { cfg, _, _, _ ->
        FakeModel(cfg.model, cfg.capabilities)
    }

    private fun ProviderStore.connectOne(name: String, vararg models: String, untested: Boolean = false): Provider =
        connect(name, ProviderConfig.Kind.OpenAiCompat, "https://${name.lowercase()}.test/v1", "k",
            if (untested) emptyList() else models.map { ListedModel(it) }, untested = untested)

    private fun ProviderStore.member(p: Provider, model: String): String = ensureConfig(p.id, model,
        Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false))!!

    @Test fun snapshotFreezesOverrideFallbacksAndRetestMetadata() {
        val s = providers()
        val global = s.connectOne("Global", "global")
        val selected = s.connectOne("Selected", "selected", untested = true)
        val backup = s.connectOne("Backup", "backup")
        val globalId = s.member(global, "global")
        assertTrue(s.choose(ModelRole.Main, RoleChoice.Model(globalId)))
        val selectedId = s.member(selected, "selected")
        assertTrue(s.setFallback(ModelRole.Main, 0, selectedId))
        val backupId = s.member(backup, "backup")
        assertTrue(s.setFallback(ModelRole.Main, 1, backupId))
        val choice = ModelChoice.Model(selectedId)

        val snapshot = TaskModelSnapshot.capture(s, ModelSession.of("chat"), choice)
        val frozenMain = snapshot.main
        val frozenFallbacks = snapshot.mainFallbacks
        assertEquals("selected", frozenMain!!.name)
        assertEquals(listOf("backup"), frozenFallbacks.map { it.name })
        assertEquals(selected.id, snapshot.retestProvider?.id)
        assertFalse(snapshot.routeLightSeparately)

        s.removeProvider(selected.id)
        assertSame(frozenMain, snapshot.main)
        assertSame(frozenFallbacks, snapshot.mainFallbacks)
        assertEquals(selected.id, snapshot.retestProvider?.id)

        val next = TaskModelSnapshot.capture(s, ModelSession.of("chat"), choice)
        assertEquals("global", next.main!!.name)
        assertNull(next.retestProvider)
    }

    @Test fun captureReadsTheLatestConversationChoice() {
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val s = providers()
        val global = s.connectOne("Global", "global")
        val selected = s.connectOne("Selected", "selected")
        val globalId = s.member(global, "global")
        assertTrue(s.choose(ModelRole.Main, RoleChoice.Model(globalId)))
        val selectedId = s.member(selected, "selected")
        val id = "scheduled-or-channel"

        assertEquals("global", TaskModelSnapshot.capture(s, ModelSession.of(id), conversations.settings(id).main).main!!.name)
        conversations.setSettings(id, ConversationSettings(ModelChoice.Model(selectedId)))
        assertEquals("selected", TaskModelSnapshot.capture(s, ModelSession.of(id), conversations.settings(id).main).main!!.name)
        conversations.setSettings(id, ConversationSettings(ModelChoice.Model("deleted")))
        assertEquals("global", TaskModelSnapshot.capture(s, ModelSession.of(id), conversations.settings(id).main).main!!.name)
    }

    @Test fun directModelLightSameAsMainExcludesTheConversationPrimaryFromFallbacks() {
        val s = providers()
        val p = s.connectOne("P", "global", "selected")
        val globalId = s.member(p, "global")
        assertTrue(s.choose(ModelRole.Main, RoleChoice.Model(globalId)))
        val selectedId = s.member(p, "selected")
        assertTrue(s.setFallback(ModelRole.Light, 0, selectedId))

        val snapshot = TaskModelSnapshot.capture(s, ModelSession.of("chat"), ModelChoice.Model(selectedId))

        assertEquals("selected", snapshot.light!!.name)
        assertEquals(emptyList<String>(), snapshot.lightFallbacks.map { it.name })
    }

    @Test fun directModelVisionSameAsMainExcludesTheConversationPrimaryFromFallbacks() {
        val s = providers()
        val p = s.connectOne("P", "global", "selected")
        val globalId = s.member(p, "global")
        assertTrue(s.choose(ModelRole.Main, RoleChoice.Model(globalId)))
        assertTrue(s.choose(ModelRole.Vision, RoleChoice.SameAsMain))
        val selectedId = s.member(p, "selected")
        assertTrue(s.setFallback(ModelRole.Vision, 0, selectedId))

        val snapshot = TaskModelSnapshot.capture(s, ModelSession.of("chat"), ModelChoice.Model(selectedId))

        assertEquals("selected", snapshot.vision!!.name)
        assertEquals(emptyList<String>(), snapshot.visionFallbacks.map { it.name })
    }

    @Test fun explicitDifferentLightStillUsesStepRouting() {
        val s = providers()
        val p = s.connectOne("P", "main", "override", "light")
        val main = s.member(p, "main")
        assertTrue(s.choose(ModelRole.Main, RoleChoice.Model(main)))
        val light = s.member(p, "light")
        assertTrue(s.choose(ModelRole.Light, RoleChoice.Model(light)))
        val override = s.member(p, "override")

        val snapshot = TaskModelSnapshot.capture(s, ModelSession.of("chat"), ModelChoice.Model(override))
        assertEquals("override", snapshot.main!!.name)
        assertEquals("light", snapshot.light!!.name)
        assertTrue(snapshot.routeLightSeparately)
    }

    @Test fun mainGroupWithLightSameAsMainSkipsStepRouting() {
        val s = providers()
        val p = s.connectOne("P", "m1", "m2", "light")
        val a = s.member(p, "m1")
        val b = s.member(p, "m2")
        assertTrue(s.saveGroup(ModelGroup("g", "g", members = listOf(GroupMember(a, 0), GroupMember(b, 1)))))
        assertTrue(s.choose(ModelRole.Main, RoleChoice.Group("g")))

        val same = TaskModelSnapshot.capture(s, ModelSession.of("chat"))
        assertTrue(same.main is GroupPool)
        assertTrue(same.light is GroupPool)
        assertFalse(same.routeLightSeparately)

        val light = s.member(p, "light")
        assertTrue(s.choose(ModelRole.Light, RoleChoice.Model(light)))
        val split = TaskModelSnapshot.capture(s, ModelSession.of("chat"))
        assertTrue(split.main is GroupPool)
        assertEquals("light", split.light!!.name)
        assertTrue(split.routeLightSeparately)
    }

    private class FakeModel(override val name: String, override val capabilities: Capabilities) : ChatModel {
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            ModelReply(emptyList(), StopReason.EndTurn, Usage(1, 1))
    }
}
