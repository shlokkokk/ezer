package com.shlok.ezer.settings.ui

import com.shlok.ezer.strings.allEnglishTexts
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design
import com.shlok.ezer.strings.device
import com.shlok.ezer.strings.settings
import com.shlok.ezer.strings.voiceEngine
import com.shlok.ezer.contracts.SettingsFocusKey
import org.junit.Assert.assertEquals

class SettingsPathTextsTest {
    @Test
    fun settingsPathsInUiTextsLeadToRealPages() {
        val problems = mutableListOf<String>()
        val pageTitles = SettingsSearchIndex.entries.map { it.title }.toSet()
        val routes = SettingsSearchIndex.entries.map { e -> (e.path.filter { it in pageTitles } + e.title).map { it() } }.toSet()
        val known = routes.flatten().toSet().sortedByDescending { it.length }
        val ways = SettingsFinder.ways(emptyList(), personas = true)
        val root = S.design.settingsTitle + SEP
        for ((name, text) in allEnglishTexts) {
            if (name.substringAfter('.') in SYSTEM_SETTINGS_PATHS) continue
            var start = text.indexOf(root)
            while (start >= 0) {
                var pos = start + root.length
                val segments = mutableListOf<String>()
                var problem: String? = null
                while (true) {
                    if (text.startsWith("{", pos)) { segments.clear(); break }
                    val hit = known.firstOrNull { text.startsWith(it, pos) }
                    if (hit == null) { problem = "“${text.substring(pos).take(20)}” is not a page name in settings"; break }
                    segments += hit
                    pos += hit.length
                    if (text.startsWith(SEP, pos)) pos += SEP.length else break
                }
                if (problem == null && pos < text.length && text[pos].isLetterOrDigit()) {
                    problem = "“${segments.last()}${text.substring(pos).takeWhile { it.isLetterOrDigit() }}” is not a page name in settings"
                }
                if (problem == null && segments.isNotEmpty() && segments !in routes) {
                    problem = "${segments.joinToString(SEP)} not a path in settings"
                }
                if (problem == null && segments.isNotEmpty()) {
                    val id = ways[root + segments.joinToString(SEP)]
                    if (id == null || SettingsFinder.target(id, emptyList()) == null) problem = "${segments.joinToString(SEP)} cannot be tapped"
                }
                if (problem != null) problems += "$name: $problem"
                start = text.indexOf(root, pos)
            }
        }
        assertTrue("the settings path in the hint text does not match settings:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun aWayLeadsToThePlaceItNames() {
        val ways = SettingsFinder.ways(emptyList(), personas = false)
        fun to(vararg names: String) = SettingsFinder.target(ways.getValue((listOf(S.design.settingsTitle) + names).joinToString(SEP)), emptyList())
        assertEquals(
            SettingsFinder.Target.Page(SettingsPage.PhoneOps, SettingsFocusKey.LOCK_SCREEN_TASKS), to(S.device.settingsPhoneOps, S.design.deviceLocalTitle),
        )
        assertEquals(SettingsFinder.Target.Page(SettingsPage.Safety, null), to(S.settings.sectionSafety))
        assertEquals(SettingsFinder.Target.Page(SettingsPage.Capsule, null), to(S.design.capsuleSettingsTitle))
        assertEquals(SettingsFinder.Target.Route(SettingsRoute.Models), to(S.settings.model))
        assertEquals(SettingsFinder.Target.Route(SettingsRoute.ModelRoute(SettingsModelRoute.Speech)), to(S.settings.sectionVoice, S.voiceEngine.hubStt))
        assertEquals(SettingsFinder.Target.Asked, to(S.settings.sectionApp, S.settings.netProxy))
        assertEquals("what this phone does not have cannot be tapped", null, ways[listOf(S.design.settingsTitle, S.settings.sectionAssistant, S.design.personaTitle).joinToString(SEP)])
    }

    private companion object {
        const val SEP = " › "

        
        val SYSTEM_SETTINGS_PATHS = setOf("notif_footer", "heads_up_path", "phone_step_dev_body", "phone_trouble_dev")

    }
}
