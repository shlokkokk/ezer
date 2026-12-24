package com.shlok.ezer.settings.ui

import com.shlok.ezer.strings.allEnglishTexts
import org.junit.Assert.assertTrue
import org.junit.Test
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.design

class SettingsPathTextsTest {
    @Test
    fun settingsPathsInUiTextsLeadToRealPages() {
        val problems = mutableListOf<String>()
        val pageTitles = SettingsSearchIndex.entries.map { it.title }.toSet()
        val routes = SettingsSearchIndex.entries.map { e -> (e.path.filter { it in pageTitles } + e.title).map { it() } }.toSet()
        val known = routes.flatten().toSet().sortedByDescending { it.length }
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
                if (problem != null) problems += "$name: $problem"
                start = text.indexOf(root, pos)
            }
        }
        assertTrue("the settings path in the hint text does not match settings:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    private companion object {
        const val SEP = " › "

        
        val SYSTEM_SETTINGS_PATHS = setOf("notif_footer", "heads_up_path", "phone_step_dev_body", "phone_trouble_dev")

    }
}
