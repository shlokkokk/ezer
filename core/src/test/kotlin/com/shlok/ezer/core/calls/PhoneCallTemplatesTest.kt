package com.shlok.ezer.core.calls

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneCallTemplatesTest {
    @Test fun sceneIsParsedOnlyFromKnownIds() {
        val task = parsePhoneCallTask(buildJsonObject { put("goal", "Book a table for Friday evening"); put("scene", "restaurant") })
        assertEquals(PhoneCallScene.Restaurant, task?.scene)
        assertNull(parsePhoneCallTask(buildJsonObject { put("goal", "Check opening hours") })?.scene)
    }

    @Test fun noTemplatesMeansNoPromptSection() {
        assertNull(PhoneCallsCapability.templatesSection(emptyList()))
        assertNull(PhoneCallsCapability.templatesSection(listOf(PhoneCallTemplate(" ", "Task"), PhoneCallTemplate("Empty task", " "))))
    }

    @Test fun templatesListSceneAndOnlyTheirOwnSavedNumber() {
        val section = PhoneCallsCapability.templatesSection(listOf(
            PhoneCallTemplate("Book a table", "Book a table for two\nby the window", PhoneCallScene.Restaurant, "13800000000", "Bistro"),
            PhoneCallTemplate("Ask the landlord", "Ask when the heating will be fixed"),
        ))!!
        assertTrue(section.contains("- Book a table [scene: restaurant] (number: 13800000000, contact: Bistro): Book a table for two by the window"))
        assertTrue(section.contains("- Ask the landlord: Ask when the heating will be fixed"))
        assertFalse(section.contains("Ask the landlord [scene"))
    }
}
