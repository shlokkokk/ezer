package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.model.VideoBackends
import com.shlok.ezer.voice.model.VoiceVendors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VendorsTest {
    @Test fun tablePointsAtRealPresetsVoiceAndVideo() {
        val labels = ProviderPresets.all.map { it.label }.toSet()
        for (v in Vendors.all) {
            v.presets.forEach { assertTrue("${v.id}: no preset $it", it in labels) }
            v.voice?.let { assertNotNull("${v.id}: no voice provider $it", VoiceVendors.byId(it)) }
            v.video.forEach { assertNotNull("${v.id}: no video API $it", VideoBackends.of(it)) }
            assertTrue("${v.id}: cannot do either", v.abilities.isNotEmpty())
        }
        assertEquals("id must not repeat", Vendors.all.size, Vendors.all.map { it.id }.toSet().size)
    }

    @Test fun everyNonCustomPresetBelongsToOneVendor() {
        val local = setOf("Ollama", "LM Studio", ProviderPresets.custom.label)
        ProviderPresets.all.filter { it.label !in local }.forEach { p ->
            assertEquals("preset ${p.label} should belong to exactly one provider", 1, Vendors.all.count { p.label in it.presets })
        }
    }

    @Test fun eachVoiceVendorBelongsToOneVendor() {
        VoiceVendors.all.forEach { vv -> assertEquals(vv.id, 1, Vendors.all.count { it.voice == vv.id }) }
    }

    @Test fun abilitiesComeFromTheTableNotTheProtocol() {
        val deepSeek = Vendors.byPreset("DeepSeek")!!
        assertFalse(deepSeek.can(Ability.Image))
        assertTrue(deepSeek.can(Ability.Search))
        val openAi = Vendors.byPreset("OpenAI")!!
        assertTrue(openAi.can(Ability.Video))
        assertTrue(openAi.sharesKey(Ability.Video))
        val azure = Vendors.all.single { it.id == "azure" }
        assertTrue(azure.can(Ability.Speak))
        assertFalse(azure.sharesKey(Ability.Speak))
    }
}
