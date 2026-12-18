package com.shlok.ezer.calls.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonaPromptTest {
    private val cfg = CallPersonaConfig(enabled = true, ownerName = "Ms Li",
        owner = listOf(OwnerItem("phone", "13800000000", true), OwnerItem("common address", "a road 1 no.", false), OwnerItem("license plate", "", true)))

    @Test
    fun blockCarriesPersonaRulesAndOnlyTheDetailsThatAreOn() {
        val block = PersonaPrompt.systemBlock(cfg, standard = true, outgoing = true)
        assertTrue("Ms Li's AI assistant" in block)
        assertFalse(PersonaDefaults.OWNER in block)
        assertTrue("- phone: 13800000000" in block)
        assertFalse("a road" in block)
        assertFalse("license plate" in block)
        assertTrue(PersonaPrompt.FOCUS_RULE in block)
    }

    @Test
    fun focusRuleStaysOutOfRealtimeCalls() {
        assertFalse(PersonaPrompt.FOCUS_RULE in PersonaPrompt.systemBlock(cfg, standard = false, outgoing = true))
    }

    @Test
    fun unnamedOwnerIsCalledTheClientInThePromptButNotOutLoud() {
        val unnamed = cfg.copy(ownerName = "")
        assertTrue("my client's AI assistant" in PersonaPrompt.systemBlock(unnamed, standard = true, outgoing = true))
        assertNull(PersonaPrompt.spoken("I'm ${PersonaDefaults.OWNER}'s AI assistant", unnamed))
        assertEquals("mm, OK.", PersonaPrompt.spoken("mm, OK.", unnamed))
        assertNull(PersonaPrompt.spoken("  ", cfg))
    }

    @Test
    fun incomingCallsGetThePersonaButNotTheOwnerDetails() {
        val block = PersonaPrompt.systemBlock(cfg, standard = true, outgoing = false)
        assertTrue("Ms Li's AI assistant" in block)
        assertFalse("13800000000" in block)
        assertFalse("Owner profile" in block)
    }

    @Test
    fun emptyProfileSaysSo() {
        assertEquals("(none)", PersonaPrompt.profile(cfg.copy(owner = emptyList())))
    }

    @Test
    fun defaultsNameNoRealPeopleOrPlaces() {
        val text = PersonaDefaults.cards.joinToString { "${it.who}${it.examples}${it.whoami}" }
        listOf("Wang", "Grandma's", "138").forEach { assertFalse(it, it in text) }
    }
}
