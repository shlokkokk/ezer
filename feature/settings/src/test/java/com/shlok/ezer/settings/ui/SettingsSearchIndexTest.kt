package com.shlok.ezer.settings.ui

import com.shlok.ezer.feature.settings.R as SettingsR
import com.shlok.ezer.i18n.ResFileTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchIndexTest {
    private val entries = SettingsSearchIndex.entries

    @Test
    fun everySettingsPageIsSearchableOrExplicitlyLeftOut() {
        val indexed = entries.mapNotNull { (it.destination as? SettingsDestination.Page)?.takeIf { d -> d.item == null }?.page }.toSet()
        val leftOut = SettingsSearchIndex.unindexedPages.keys
        val missing = SettingsPage.entries.filter { it !in indexed && it !in leftOut }
        assertTrue("settings subpage has no search entry,and did not state why it is not registered: $missing", missing.isEmpty())
        val both = indexed intersect leftOut
        assertTrue("both registered and marked not registered: $both", both.isEmpty())
        for ((page, reason) in SettingsSearchIndex.unindexedPages) assertTrue("$page not registering needs a reason", reason.isNotBlank())
    }

    @Test
    fun inPageItemsUseKnownFocusKeys() {
        val keyed = entries.mapNotNull { it.destination as? SettingsDestination.Page }.filter { it.item != null }
        val items = keyed.map { it.item!! }
        assertTrue("unknown anchor id: ${items.filterNot { it in SettingsFocusKey.ALL }}", items.all { it in SettingsFocusKey.ALL })
        assertEquals("SettingsFocusKey there are items not in the search index", SettingsFocusKey.ALL, items.toSet())
        val pairs = keyed.map { it.page to it.item }
        assertEquals("duplicate anchor ids under one subpage", pairs.distinct(), pairs)
    }

    @Test
    fun entryIdsAreUniqueAndStable() {
        val ids = entries.map { it.id }
        assertEquals(ids.distinct(), ids)
        assertTrue(ids.all { it.matches(Regex("[a-z_]+")) })
    }

    
    @Test
    fun entriesNeedingAMissingCapabilityAreHidden() {
        val none = SettingsSearchIndex.available(emptySet()).map { it.id }.toSet()
        val all = SettingsSearchIndex.available(SettingsRequirement.entries.toSet()).map { it.id }.toSet()
        assertEquals(entries.map { it.id }.toSet(), all)
        for (e in entries) assertEquals(e.id, e.requires == null, e.id in none)
        for (id in listOf(
            "developer", "run_stats", "root", "sandbox", "sandbox_network", "sandbox_usage", "sandbox_reset",
            "self_check", "mcp_servers", "personas", "memory", "skills",
            "usage", "voice_stt", "voice_tts", "call_mode", "voice_services", "image_model", "video_model",
            "live_task_updates", "shizuku", "helper",
        )) {
            assertFalse("$id should not appear unconditionally", id in none)
        }
        assertTrue("device_directories" in none)
        val devOnly = SettingsSearchIndex.available(setOf(SettingsRequirement.Developer)).map { it.id }
        assertTrue("developer" in devOnly && "run_stats" in devOnly && "root" !in devOnly)
        val modelOnly = SettingsSearchIndex.available(setOf(SettingsRequirement.ModelSubPages)).map { it.id }
        assertTrue("usage" in modelOnly && "voice_tts" in modelOnly && "live_task_updates" !in modelOnly)
    }

    
    @Test
    fun everyEntryIsFoundByItsLocalizedTitleInEveryLanguage() {
        for ((folder, locale) in LANGUAGES) {
            val texts = ResFileTexts(folder, locale)
            val items = SettingsSearchIndex.resolve(entries) { texts.string(it, emptyArray()) }
            for (item in items) {
                assertTrue("$folder ${item.entry.id} the title is empty", item.title.isNotBlank())
                val hits = SettingsSearch.search(items, item.title)
                assertTrue("$folder: find it“${item.title}”not found ${item.entry.id}", hits.any { it.item.entry.id == item.entry.id })
                for (alias in item.aliases) {
                    assertTrue("$folder ${item.entry.id} synonyms are empty", alias.isNotBlank())
                    val aliasHits = SettingsSearch.search(items, alias)
                    assertTrue("$folder: find it“$alias”not found ${item.entry.id}", aliasHits.any { it.item.entry.id == item.entry.id })
                }
            }
        }
    }

    @Test
    fun englishUiMatchesTitlesAndAliases() {
        val items = SettingsSearchIndex.resolve(entries) { ResFileTexts.english.string(it, emptyArray()) }
        assertEquals("plans", SettingsSearch.search(items, "scheduled").first().item.entry.id)
        assertEquals("proxy", SettingsSearch.search(items, "proxy").first().item.entry.id)
        assertEquals("appearance", SettingsSearch.search(items, "dark").first().item.entry.id)
        assertTrue(entries.none { it.id == "task_token_budget" || it.id == "show_task_cost" })
        assertEquals("helper", SettingsSearch.search(items, "Wireless debugging").first().item.entry.id)
        assertEquals("helper", SettingsSearch.search(items, "built-in helper").first().item.entry.id)
        assertEquals("voice_tts", SettingsSearch.search(items, "read aloud").first().item.entry.id)
        assertEquals("lock_screen_credential", SettingsSearch.search(items, "lock screen").first().item.entry.id)
        assertTrue(SettingsSearch.search(items, "lock screen").any { it.item.entry.id == "lock_screen_tasks" })
        assertTrue(SettingsSearch.search(items, "\u5b9a\u65f6").isEmpty())
        val sandbox = items.single { it.entry.id == "sandbox" }
        assertTrue(sandbox.path.startsWith(ResFileTexts.english.strings.getValue("settings_advanced")))
    }

    
    @Test
    fun workItemsLiveInPhoneOpsAndModels() {
        val e = entries.single { it.id == SettingsFocusKey.OPERATING_PACE }
        assertEquals(SettingsDestination.Page(SettingsPage.PhoneOps, SettingsFocusKey.OPERATING_PACE), e.destination)
        assertTrue(entries.none { it.id == "autonomous" || it.id == "pocket_guard" })
    }

    
    @Test
    fun permissionsLiveInPermissionsPage() {
        for (key in listOf(
            SettingsFocusKey.ACCESSIBILITY, SettingsFocusKey.PERM_NOTIFICATIONS, SettingsFocusKey.SCREEN_OFF_BATTERY,
            SettingsFocusKey.SCREEN_OFF_ALARM, SettingsFocusKey.PERM_NOTIFICATION_ACCESS, SettingsFocusKey.PERM_PHONE, SettingsFocusKey.PERM_CONTACTS,
        )) assertEquals(key, SettingsDestination.Page(SettingsPage.Permissions, key), entries.single { it.id == key }.destination)
    }

    
    @Test
    fun sidebarFeaturesAreFoundUnderTheSidebar() {
        val sidebar = listOf("plans", "miniapps", "files", "recommendations")
        for (id in sidebar) {
            val e = entries.single { it.id == id }
            assertEquals(id, SettingsR.string.settings_path_sidebar, e.path.first())
        }
        assertTrue(entries.filter { it.id !in sidebar }.none { it.path.firstOrNull() == SettingsR.string.settings_path_sidebar })
    }

    
    @Test
    fun pathsNeverNameHomeGroups() {
        val groupNames = setOf("Capabilities", "Remote", "Preferences", "System", "Data and privacy")
        for (e in entries) for (id in e.path) {
            val text = ResFileTexts.english.string(id, emptyArray())
            assertFalse("${e.id}: $text", text in groupNames)
        }
    }

    private companion object {
        val LANGUAGES = ResFileTexts.languages
    }
}
