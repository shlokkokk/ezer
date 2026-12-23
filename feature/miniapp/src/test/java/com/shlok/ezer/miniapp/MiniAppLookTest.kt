package com.shlok.ezer.miniapp

import com.shlok.ezer.design.R as DesignR
import com.shlok.ezer.feature.miniapp.R
import com.shlok.ezer.i18n.ResFileTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MiniAppLookTest {
    private val names: Map<Int, String> =
        (R.string::class.java.fields + DesignR.string::class.java.fields).associate { it.getInt(null) to it.name }

    @Test fun ezerStringsCoverEveryFallbackKeyOfTheLibrary() {
        val js = com.shlok.ezer.core.RepoSources().findAsset("miniapp-lib/1/ezer-ui.js").readText()
        val block = Regex("""var FALLBACK = \{(.*?)\n  \};""", RegexOption.DOT_MATCHES_ALL).find(js)!!.groupValues[1]
        val keys = Regex("""^\s*(\w+):""", RegexOption.MULTILINE).findAll(block).map { it.groupValues[1] }.toSet()
        assertEquals(23, keys.size)
        assertEquals(keys, MiniAppActivity.STRINGS.keys)
    }

    
    @Test fun libraryRegistersExactlyTheContractTags() {
        val js = com.shlok.ezer.core.RepoSources().findAsset("miniapp-lib/1/ezer-ui.js").readText()
        val block = Regex("""var defs = \{(.*?)\n  \};""", RegexOption.DOT_MATCHES_ALL).find(js)!!.groupValues[1]
        val tags = Regex("""'(ezer-[a-z0-9-]+)':""").findAll(block).map { it.groupValues[1] }.toSet()
        assertTrue(tags.isNotEmpty())
        assertEquals(com.shlok.ezer.core.miniapp.ComponentLib.TAGS, tags)
    }

    @Test fun screenTextsAreTranslatedEverywhere() {
        val screen = MiniAppActivity.STRINGS.values.map { names.getValue(it) } + listOf(
            "miniapp_ask_ezer", "miniapp_edit", "miniapp_ask_about", "miniapp_suggestion", "miniapp_suggestion_yes",
            "miniapp_suggestion_no", "miniapp_unavailable",
            "miniapp_flag_title", "miniapp_new", "miniapp_list_empty", "miniapp_new_draft",
            "miniapp_add_to_home", "miniapp_shortcut_failed", "miniapp_pin_capsule", "miniapp_capsule_pick",
            "miniapp_capsule_pinned", "miniapp_capsule_already", "miniapp_capsule_deleted", "miniapp_chat_wrote",
            "miniapp_chat_undo", "miniapp_chat_undo_failed", "miniapp_chat_open",
        )
        val en = ResFileTexts.english
        assertTrue(screen.all { it in en.strings })
        val left = OTHERS.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            screen.filter { texts.strings[it] == null || texts.strings[it] == en.strings[it] }.map { "$folder/$it" }
        }
        assertEquals(emptyList<String>(), left)
    }

    @Test fun lookScriptFreezesStringsAndSetsVars() {
        val js = MiniAppWebSetup.lookScript(MiniAppWebSetup.Look(mapOf("--ezer-bg" to "#ffffff"), mapOf("undo" to "undo this one</script>")))
        assertTrue(js.contains("\"--ezer-bg\":\"#ffffff\""))
        assertTrue(js.contains("Object.freeze("))
        assertTrue(js.contains("writable: false"))
    }

    @Test fun pagesWithoutNetOnlyReachTheirOwnHosts() {
        val csp = MiniAppWebSetup.contentSecurityPolicy(net = false)
        assertFalse(csp.contains("'self'"))
        assertFalse(csp.contains("https:;") || csp.endsWith("https:") || csp.contains("https: "))
        assertTrue(csp.contains("connect-src https://app.ezer.local https://lib.ezer.local;"))
        assertTrue(csp.contains("frame-src https://app.ezer.local;"))
        assertTrue(csp.contains("child-src https://app.ezer.local;"))
        assertTrue(csp.contains("worker-src 'none'"))
        val net = MiniAppWebSetup.contentSecurityPolicy(net = true)
        assertTrue(net.contains("connect-src https://app.ezer.local https://lib.ezer.local https:;"))
        assertTrue(net.contains("frame-src https://app.ezer.local;"))
    }

    @Test fun cssColorsAreHexOrRgba() {
        assertEquals("#1a2b3c", MiniAppActivity.css(androidx.compose.ui.graphics.Color(0xFF1A2B3C)))
        assertEquals("rgba(255, 0, 0, 0.502)", MiniAppActivity.css(androidx.compose.ui.graphics.Color(0x80FF0000)))
    }

    private companion object {
        val OTHERS = ResFileTexts.languages.filter { (folder, _) -> folder != "values" }
    }
}
