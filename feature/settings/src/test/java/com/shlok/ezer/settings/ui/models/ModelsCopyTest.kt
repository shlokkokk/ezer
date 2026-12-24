package com.shlok.ezer.settings.ui.models

import org.junit.Rule
import com.shlok.ezer.strings.EnglishStrings
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.GroupMember
import com.shlok.ezer.core.model.ListedModel
import com.shlok.ezer.core.model.ModelGroup
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.settings.Provider
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderPresets
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.settings.RoleChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsCopyTest {
    @get:Rule val texts = EnglishStrings()

    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
    private val ds = Provider("p1", "DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com",
        listOf(ListedModel("deepseek-chat"), ListedModel("deepseek-reasoner"), ListedModel("deepseek-coder")))
    private val qw = Provider("p2", "Example Model", ProviderConfig.Kind.OpenAiCompat, "https://dashscope-intl.aliyuncs.com/compatible-mode/v1",
        listOf(ListedModel("qwen-vl", vision = true)))
    private val main = ProviderConfig("c1", ds.kind, ds.baseUrl, "deepseek-reasoner", caps, ds.name, ds.id)
    private val vl = ProviderConfig("c2", qw.kind, qw.baseUrl, "qwen-vl", caps, qw.name, qw.id)

    private fun ui(roles: RoleChoices, providers: List<Provider> = listOf(ds, qw), configs: List<ProviderConfig> = listOf(main, vl),
        groups: List<ModelGroup> = emptyList()) =
        ModelSetupUi(AddForm.of(ProviderPresets.all.first()), providers = providers, configs = configs, roles = roles, groups = groups)

    @Test fun inUseModelsComeFirstAndPickedIgnoresSameAsMain() {
        val u = ui(RoleChoices(main = "c1", vision = RoleChoice.SameAsMain))
        assertEquals(listOf("deepseek-reasoner", "deepseek-chat", "deepseek-coder"), u.sortedOptions(ds).map { it.id })
        assertEquals(listOf(ModelRole.Main, ModelRole.Vision, ModelRole.Light), u.rolesOf(ds.id, "deepseek-reasoner"))
        assertTrue(u.picked(ModelRole.Main, ds.id, "deepseek-reasoner"))
        assertFalse("using the main model does not count as explicitly choosing it", u.picked(ModelRole.Vision, ds.id, "deepseek-reasoner"))
    }

    @Test fun pickerFixedChoicesPerRole() {
        assertEquals(emptyList<RoleChoice>(), fixedChoices(ModelRole.Main))
        assertEquals(listOf(RoleChoice.SameAsMain, RoleChoice.Off), fixedChoices(ModelRole.Vision))
        assertEquals(listOf(RoleChoice.SameAsMain), fixedChoices(ModelRole.Light))
    }

    @Test fun groupRoleLineShowsMemberCount() {
        val g = ModelGroup("g", "main group", members = listOf(GroupMember("c1"), GroupMember("c2")))
        val u = ui(RoleChoices(mainGroup = "g"), groups = listOf(g))
        val line = ModelsCopy.roleLine(u, ModelRole.Main)
        assertEquals("main group", line.title)
        assertEquals("2 models", line.subtitle)
    }

    @Test fun providerNameAddsNicknameThroughOneFormat() {
        assertEquals("DeepSeek", ModelsCopy.providerName(ds))
        assertEquals("DeepSeek (work)", ModelsCopy.providerName(ds.copy(nickname = "work")))
        val cf = Provider("p3", "Cloudflare Workers AI", ProviderConfig.Kind.OpenAiCompat,
            "https://api.cloudflare.com/client/v4/accounts/abcd1234efgh5678/ai/v1")
        assertEquals("Cloudflare Workers AI (abcd…5678)", ModelsCopy.providerName(cf))
        assertEquals("Cloudflare Workers AI (personal)", ModelsCopy.providerName(cf.copy(nickname = "personal")))
    }
}
