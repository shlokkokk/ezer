package com.shlok.ezer

import android.content.SharedPreferences
import com.shlok.ezer.capsule.CapsuleDock
import com.shlok.ezer.capsule.CapsuleStyle
import com.shlok.ezer.capsule.DockSide
import com.shlok.ezer.chat.ConversationStore
import com.shlok.ezer.settings.AesGcmKeyCipher
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.KeyCipher
import com.shlok.ezer.settings.PersonaStore
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.contracts.ThemeAccent
import com.shlok.ezer.contracts.ThemeMode
import com.shlok.ezer.settings.assistant
import com.shlok.ezer.settings.providerKey
import com.shlok.ezer.task.FileTriggerStore
import java.io.File
import java.util.Base64
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Verifies that saved user data from the current version (0.1.67) loads cleanly across
 * refactors and module moves: conversations, encrypted provider keys, personas, schedules,
 * capsule position, and theme.
 */
class UpgradeCompatibilityTest {
    @Rule @JvmField val tmp = TemporaryFolder()

    @Test
    fun savedDataFromCurrentFormatLoadsAfterUpgrade() {
        val root = tmp.newFolder("upgrade-install")
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher: KeyCipher = AesGcmKeyCipher { key }
        writeSavedBaselineFiles(root, cipher)

        val conversations = ConversationStore(File(root, "conversations"))
        val summary = conversations.list().single()
        assertEquals("conv-upgrade-1", summary.id)
        assertEquals("Saved Trip Plan", summary.title)
        val turns = conversations.turns("conv-upgrade-1")
        assertEquals(1, turns.size)
        assertEquals("Find flights to Tokyo", turns.single().userText)
        assertEquals("Checking flight options now.", turns.single().outcome)

        val settingsDir = File(root, "settings")
        val providers = ProviderStore(settingsDir, cipher)
        assertEquals(1, providers.providers.value.size)
        assertEquals("prov-1", providers.providers.value.single().id)
        assertEquals("sk-upgrade-test-key", providers.providerKey("prov-1"))
        assertEquals("cfg-1", providers.roles.value.main)
        assertEquals("gpt-5.2", providers.list().single().model)

        val personas = PersonaStore(settingsDir)
        assertEquals("persona-1", personas.activeId.value)
        assertEquals("Travel Guide", personas.personas.value.single().name)
        assertEquals("Atlas", personas.personas.value.single().assistant)

        val triggers = FileTriggerStore(File(root, "triggers/triggers.json"))
        val savedTrigger = triggers.get("trig-1")
        assertNotNull(savedTrigger)
        assertEquals("conv-upgrade-1", savedTrigger!!.threadId)
        assertEquals("Summarize overnight messages", savedTrigger.goal)
        assertEquals("08:30", savedTrigger.calendarTime)

        val prefs = savedFeaturePrefs()
        val flags = FeatureFlags(prefs)
        val capsule = com.shlok.ezer.capsule.CapsulePrefs(prefs)
        assertEquals(ThemeMode.Dark, flags.themeMode())
        assertEquals(ThemeAccent.Teal, flags.themeAccent())
        assertEquals(CapsuleStyle.DynamicIsland, capsule.capsuleStyle())
        assertEquals(CapsuleDock(DockSide.Left, 0.35f), capsule.capsuleDock())
        assertEquals(0.42f, capsule.capsuleCardFraction(), 0.0001f)
    }

    @Test
    fun renamingSerializedFieldBreaksUpgradeLoad() {
        val root = tmp.newFolder("broken-rename")
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val cipher: KeyCipher = AesGcmKeyCipher { key }
        writeSavedBaselineFiles(root, cipher)

        val providersFile = File(root, "settings/providers.json")
        providersFile.writeText(providersFile.readText().replace("\"providers\":", "\"providers_renamed\":"))
        val brokenProviders = ProviderStore(File(root, "settings"), cipher)
        assertTrue(brokenProviders.list().isEmpty())

        val personasFile = File(root, "settings/personas.json")
        personasFile.writeText(personasFile.readText().replace("\"personas\":", "\"personas_renamed\":"))
        val brokenPersonas = PersonaStore(File(root, "settings"))
        assertTrue(brokenPersonas.personas.value.isEmpty())
    }

    private fun writeSavedBaselineFiles(root: File, cipher: KeyCipher) {
        val convDir = File(root, "conversations").apply { mkdirs() }
        File(convDir, "conv-upgrade-1.json").writeText(
            """
            [
              {
                "userText": "Find flights to Tokyo",
                "outcome": "Checking flight options now.",
                "status": "Done",
                "atMs": 1766000000000
              }
            ]
            """.trimIndent(),
        )
        File(convDir, "conv-upgrade-1.title").writeText("Saved Trip Plan")

        val settingsDir = File(root, "settings").apply { mkdirs() }
        File(settingsDir, "providers.json").writeText(
            """
            {
              "services": [
                {
                  "id": "prov-1",
                  "kind": "OpenAiCompat",
                  "name": "OpenAI",
                  "baseUrl": "https://api.openai.com/v1"
                }
              ],
              "providers": [
                {
                  "id": "cfg-1",
                  "kind": "OpenAiCompat",
                  "baseUrl": "https://api.openai.com/v1",
                  "model": "gpt-5.2",
                  "toolCalls": true,
                  "vision": true,
                  "contextTokens": 128000,
                  "reasoning": true,
                  "name": "OpenAI",
                  "providerId": "prov-1"
                }
              ],
              "uses": {
                "Main": {
                  "use": "model",
                  "config": "cfg-1"
                }
              }
            }
            """.trimIndent(),
        )
        val encryptedKey = Base64.getEncoder().encodeToString(cipher.encrypt("sk-upgrade-test-key".toByteArray(Charsets.UTF_8)))
        File(settingsDir, "provider-keys.json").writeText("""{"prov-1":"$encryptedKey"}""")

        File(settingsDir, "personas.json").writeText(
            """
            {
              "version": 1,
              "personas": [
                {
                  "id": "persona-1",
                  "name": "Travel Guide",
                  "nickname": "Atlas",
                  "prompt": "Be concise."
                }
              ],
              "active": "persona-1"
            }
            """.trimIndent(),
        )

        val triggerDir = File(root, "triggers").apply { mkdirs() }
        File(triggerDir, "triggers.json").writeText(
            """
            {
              "triggers": [
                {
                  "id": "trig-1",
                  "threadId": "conv-upgrade-1",
                  "goal": "Summarize overnight messages",
                  "nextAtMs": 1766003600000,
                  "calendarTime": "08:30",
                  "calendarZone": "Asia/Kolkata",
                  "enabled": true
                }
              ],
              "windows": []
            }
            """.trimIndent(),
        )
    }

    private fun savedFeaturePrefs(): SharedPreferences = MemorySharedPreferences(
        mutableMapOf(
            "theme_mode" to "Dark",
            "theme_accent" to "Teal",
            "capsule_style" to "DynamicIsland",
            "capsule_side" to "Left",
            "capsule_height" to 0.35f,
            "capsule_card_height" to 0.42f,
        ),
    )

    private class MemorySharedPreferences(
        private val data: MutableMap<String, Any?>,
    ) : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = data[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = key != null && key in data
        override fun edit(): SharedPreferences.Editor = error("read-only test prefs")
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}
