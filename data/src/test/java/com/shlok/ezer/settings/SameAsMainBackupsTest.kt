package com.shlok.ezer.settings

import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.ChatModel
import com.shlok.ezer.core.model.Message
import com.shlok.ezer.core.model.ModelReply
import com.shlok.ezer.core.model.StopReason
import com.shlok.ezer.core.model.ToolSpec
import com.shlok.ezer.core.model.Usage
import com.shlok.ezer.core.model.ModelRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

/** A role that is the same as Main falls back to the backups of Main. */
class SameAsMainBackupsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val built = mutableListOf<String>()

    private val s by lazy {
        ProviderStore(tmp.root, AesGcmKeyCipher { key }, userAgent = "Ezer/1.2.3") { cfg, _, _, _ -> built += cfg.id; Fake(cfg.capabilities) }
    }

    private fun save(id: String, vision: Boolean = false, main: Boolean = false) {
        val cfg = ProviderConfig(
            id = id, kind = ProviderConfig.Kind.OpenAiCompat, baseUrl = "https://example.test/v1", model = "m-$id", name = "P $id",
            capabilities = Capabilities(toolCalls = true, vision = vision, contextTokens = 64_000, reasoning = false),
        )
        s.save(cfg, "sk-$id")
        if (main) assertTrue(s.choose(ModelRole.Main, RoleChoice.Model(id)))
    }

    private fun chain(role: ModelRole): List<String> {
        built.clear()
        s.fallbackChain(role)
        return built.toList()
    }

    private fun mainWithBackups() {
        save("main", vision = true, main = true)
        // A model nobody uses is dropped, so each is put to use at once.
        save("blind")
        assertTrue(s.setFallback(ModelRole.Main, 0, "blind"))
        save("sees", vision = true)
        assertTrue(s.setFallback(ModelRole.Main, 1, "sees"))
    }

    @Test fun lightUsesTheBackupsOfMain() {
        mainWithBackups()
        assertEquals(RoleChoice.SameAsMain, s.roles.value.light)
        assertEquals(listOf("blind", "sees"), chain(ModelRole.Light))
    }

    @Test fun visionOnlyUsesThoseThatSeeImages() {
        mainWithBackups()
        assertTrue(s.choose(ModelRole.Vision, RoleChoice.SameAsMain))
        assertEquals(listOf("sees"), chain(ModelRole.Vision))
    }

    @Test fun aRoleWithItsOwnModelKeepsItsOwnBackups() {
        mainWithBackups()
        save("own")
        assertTrue(s.setFallback(ModelRole.Light, 0, "own"))
        assertEquals("waits while Light is the same as Main", listOf("blind", "sees"), chain(ModelRole.Light))
        assertTrue(s.choose(ModelRole.Light, RoleChoice.Model("sees")))
        assertEquals(listOf("own"), chain(ModelRole.Light))
    }

    @Test fun aRoleThatIsOffHasNone() {
        mainWithBackups()
        assertTrue(s.choose(ModelRole.Vision, RoleChoice.Off))
        assertEquals(emptyList<String>(), chain(ModelRole.Vision))
    }

    private class Fake(override val capabilities: Capabilities) : ChatModel {
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) =
            ModelReply(emptyList(), StopReason.EndTurn, Usage(3, 2))
    }
}
