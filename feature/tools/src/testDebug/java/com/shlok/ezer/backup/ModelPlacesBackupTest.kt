package com.shlok.ezer.backup

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.shlok.ezer.core.model.Capabilities
import com.shlok.ezer.core.model.GroupMember
import com.shlok.ezer.core.model.ModelGroup
import com.shlok.ezer.core.model.ModelRole
import com.shlok.ezer.core.model.decision.DecisionConfig
import com.shlok.ezer.core.model.decision.DecisionProtocol
import com.shlok.ezer.core.person.Chosen
import com.shlok.ezer.core.person.Person
import com.shlok.ezer.core.search.WebSearchProvider
import com.shlok.ezer.settings.AesGcmKeyCipher
import com.shlok.ezer.settings.ChosenPeople
import com.shlok.ezer.settings.DecisionSettings
import com.shlok.ezer.settings.FeatureFlags
import com.shlok.ezer.settings.ImageChoice
import com.shlok.ezer.settings.ImageModelSettings
import com.shlok.ezer.settings.ImageProtocol
import com.shlok.ezer.settings.KeyCipher
import com.shlok.ezer.settings.ProviderConfig
import com.shlok.ezer.settings.ProviderStore
import com.shlok.ezer.settings.RoleChoice
import com.shlok.ezer.settings.RoleChoices
import com.shlok.ezer.settings.VideoChoice
import com.shlok.ezer.settings.VideoSettings
import com.shlok.ezer.settings.WebSearchConfig
import com.shlok.ezer.settings.WebSearchEntry
import com.shlok.ezer.settings.WebSearchSettings
import com.shlok.ezer.settings.addProviderKey
import com.shlok.ezer.settings.choose
import com.shlok.ezer.settings.providerKeys
import com.shlok.ezer.settings.save
import com.shlok.ezer.settings.saveGroup
import com.shlok.ezer.settings.setFallback
import com.shlok.ezer.voice.model.CallEngine
import com.shlok.ezer.voice.model.RealtimeBinding
import com.shlok.ezer.voice.model.RealtimeProtocol
import com.shlok.ezer.voice.model.SttBinding
import com.shlok.ezer.voice.model.SttProtocol
import com.shlok.ezer.voice.model.SttSelection
import com.shlok.ezer.voice.model.ThinkModel
import com.shlok.ezer.voice.model.TtsBinding
import com.shlok.ezer.voice.model.TtsProtocol
import com.shlok.ezer.voice.model.VoiceAccount
import com.shlok.ezer.voice.model.VoiceCapability
import com.shlok.ezer.voice.model.VoiceCatalogBackend
import com.shlok.ezer.voice.model.VoiceCatalogSnapshot
import com.shlok.ezer.voice.model.VoiceCatalogStore
import com.shlok.ezer.voice.model.VoiceCredentialBackend
import com.shlok.ezer.voice.model.VoiceCredentialStore
import com.shlok.ezer.voice.model.VoiceCredentials
import com.shlok.ezer.voice.model.VoiceModel
import com.shlok.ezer.voice.model.VoiceModelRef
import com.shlok.ezer.voice.model.VoiceSelections
import com.shlok.ezer.voice.model.VoiceService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Modifier
import javax.crypto.KeyGenerator

/**
 * Fills every place where a model or its key can be chosen, saves a backup, wipes the phone and restores with other encryption keys.
 * [everyFieldIsFilled] makes this fail when a new place is added and nobody thought of the backup.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ModelPlacesBackupTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val settingsDir = File(app.filesDir, "settings")
    private val prefsDir = File(app.applicationInfo.dataDir, "shared_prefs")
    private fun phoneKeys(): (String) -> KeyCipher {
        val keys = HashMap<String, KeyCipher>()
        return { alias -> keys.getOrPut(alias) { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().let { k -> AesGcmKeyCipher { k } } } }
    }
    private fun prefs(name: String) = app.getSharedPreferences(name, Context.MODE_PRIVATE)

    private inner class Phone(cipher: (String) -> KeyCipher) {
        val providers = ProviderStore(settingsDir, cipher("ezer-provider-keys"), externalConfigReferences = { setOf("own", "own-backup") })
        val image = ImageModelSettings(prefs(FeatureFlags.PREFS), cipher("ezer-provider-keys"))
        val video = VideoSettings(prefs(FeatureFlags.PREFS), cipher("ezer-provider-keys"))
        val decision = DecisionSettings(settingsDir, cipher("ezer-decision-key"))
        val search = WebSearchSettings(prefs("web_search"), cipher("ezer-web-search-key"))
        val voice = VoiceCatalogStore(object : VoiceCatalogBackend {
            override fun read() = prefs("ezer_voice_model_catalog").getString("snapshot", null)
            override fun write(value: String) = prefs("ezer_voice_model_catalog").edit().putString("snapshot", value).commit()
        })
        val voiceKeys = VoiceCredentialStore(object : VoiceCredentialBackend {
            private val p: SharedPreferences get() = prefs("ezer_voice_model_accounts")
            override fun read(secretId: String) = p.getString("voice_owned_$secretId", null)
            override fun write(secretId: String, value: String) = p.edit().putString("voice_owned_$secretId", value).commit()
            override fun delete(secretId: String) { p.edit().remove("voice_owned_$secretId").commit() }
        }, cipher("ezer-voice-model-accounts"))
        val people = ChosenPeople(File(settingsDir, "people.json"))

        /** Everything the user sees on the model pages, with the keys. */
        fun all() = listOf(
            "accounts" to providers.providers.value, "models" to providers.configs.value.toSet(), "groups" to providers.groups.value,
            "main, vision, light and their backups" to providers.roles.value,
            "account keys" to providers.providers.value.associate { it.id to providers.providerKeys(it.id) },
            "pictures" to image.state.value, "video" to video.state.value, "video key" to video.state.value.services.associate { it.id to video.serviceKey(it.id) },
            "decision" to decision.state.value, "decision key" to decision.apiKey(), "decision backups" to decision.backupsWithKeys(),
            "search" to search.get(), "listening, speaking, live calls, phone calls" to voice.state.value,
            "voice key" to voiceKeys.read("mine")?.apiKey, "people" to people.all(),
        )
    }

    private val sees = Capabilities(toolCalls = true, vision = true, contextTokens = 100_000, reasoning = false)

    private fun fill(p: Phone, groups: Boolean) = with(p) {
        val url = "https://models.example/v1"
        // A model nobody uses is dropped at once, so each is added right before it gets its place.
        fun model(id: String) = id.also { providers.save(ProviderConfig(id, ProviderConfig.Kind.entries.first(), url, "model-$id", sees, "Example"), "key-one") }
        model("own"); model("own-backup")
        for (role in ModelRole.entries) {
            val name = role.name.lowercase()
            assertTrue(name, providers.choose(role, RoleChoice.Model(model(name))))
            assertTrue(name, providers.setFallback(role, 0, model("$name-2")))
        }
        val account = providers.providers.value.single().id
        providers.addProviderKey(account, "key-two")
        if (groups) {
            assertTrue(providers.saveGroup(ModelGroup("team", "Team", members = listOf(GroupMember(model("main")), GroupMember(model("vision"), weight = 3)))))
            ModelRole.entries.forEach { assertTrue(it.name, providers.choose(it, RoleChoice.Group("team"))) }
        }
        image.setChoice(ImageChoice(account, "paint", ImageProtocol.GeminiImage))
        image.setBackups(listOf(ImageChoice(account, "paint-2", ImageProtocol.Xai)))
        video.addService("Films", "https://video.example", "video-key", "backend", "film")
        video.setBackups(listOf(VideoChoice(account, "film-2", "backend-2")))
        decision.save(DecisionConfig(true, "https://decide.example/v1", "judge", DecisionProtocol.SystemOne), "decision-key")
        decision.saveBackups(listOf(DecisionConfig(true, "https://decide-2.example/v1", "judge-2", DecisionProtocol.SystemOne) to "decision-key-2"))
        search.set(WebSearchConfig(true, WebSearchProvider.You, mapOf(WebSearchProvider.You to WebSearchEntry(apiKey = "search-key"))))
        voiceKeys.save("mine", VoiceCredentials(apiKey = "voice-key"))
        people.remember("nora", "com.whatsapp", Chosen(Person("Nora -", listOf("+91 91234 56789"), "2"), listOf(Person("Nora"))))
        voice.replaceAfterMigration(voiceChoices())
    }

    private fun voiceChoices(): VoiceCatalogSnapshot {
        fun ref(n: Int, c: VoiceCapability) = VoiceModelRef("service", "m$n", c)
        val stt = VoiceCapability.STT; val tts = VoiceCapability.TTS; val live = VoiceCapability.REALTIME
        return VoiceCatalogSnapshot(
            services = listOf(VoiceService("service", "Mine", VoiceAccount.VoiceOwned("mine"))),
            models = (1..3).map {
                VoiceModel("service", "m$it", "Model $it", SttBinding(SttProtocol.AudioTranscriptions, "https://voice.example"),
                    TtsBinding(TtsProtocol.OpenAiSpeech, "https://voice.example"), RealtimeBinding(RealtimeProtocol.OpenAiRealtime, "https://voice.example"))
            },
            selections = VoiceSelections(
                stt = SttSelection.Model(ref(1, stt)), tts = ref(1, tts), realtime = ref(1, live),
                sttFallbacks = listOf(ref(2, stt)), ttsFallbacks = listOf(ref(2, tts)), realtimeFallbacks = listOf(ref(2, live)), realtimeThenStandard = true,
                callRealtime = ref(3, live), callSpeaker = "Ash", engine = CallEngine.Realtime, think = ThinkModel.Own, thinkUseFallbackChain = false,
                thinkOwnConfigId = "own", thinkOwnFallbacks = listOf("own-backup"), silenceMs = VoiceSelections.MIN_SILENCE_MS, bargeIn = false,
                idleMinutes = VoiceSelections.MAX_IDLE_MINUTES, callEngine = CallEngine.Standard, callStt = ref(3, stt), callTts = ref(3, tts), callTtsVoice = "Coral",
            ),
            legacyMigrationComplete = true,
        )
    }

    private fun engine(cipher: (String) -> KeyCipher) = BackupEngine(app.filesDir, prefsDir, cipher, reloadPrefs = { names ->
        @Suppress("DEPRECATION") names.forEach { app.getSharedPreferences(it, Context.MODE_MULTI_PROCESS) }
    })

    private fun wipe() {
        prefsDir.listFiles().orEmpty().forEach { prefs(it.name.removeSuffix(".xml")).edit().clear().commit() }
        app.filesDir.listFiles().orEmpty().forEach(File::deleteRecursively)
    }

    private fun roundTrip(groups: Boolean) {
        val old = phoneKeys()
        val before = Phone(old).also { fill(it, groups) }.all()
        val zip = ByteArrayOutputStream()
        prefsDir.listFiles().orEmpty().forEach { prefs(it.name.removeSuffix(".xml")).edit().commit() }
        engine(old).export { zip }
        wipe()
        val new = phoneKeys()
        assertTrue("The new phone starts empty", Phone(new).providers.configs.value.isEmpty())
        engine(new).import(ByteArrayInputStream(zip.toByteArray()), replace = true)
        val after = Phone(new).all()
        before.zip(after).forEach { (b, a) -> assertEquals(b.first, b.second, a.second) }
    }

    @Test fun everyModelEveryBackupAndEveryKeyComesBack() = roundTrip(groups = false)

    @Test fun groupsComeBackToo() = roundTrip(groups = true)

    /** A new field in one of these that is still at its default means: a new place for a model that the test above does not cover yet. */
    @Test fun everyFieldIsFilled() {
        val single = Phone(phoneKeys()).also { fill(it, false) }
        val roles = stillDefault(single.providers.roles.value, RoleChoices())
        stillDefault(single.image.state.value, com.shlok.ezer.settings.ImageSettingsState()).let { assertEquals("services belong to an older version", setOf("services"), it) }
        assertEquals(emptySet<String>(), stillDefault(single.video.state.value, com.shlok.ezer.settings.VideoSettingsState()))
        assertEquals(emptySet<String>(), stillDefault(single.voice.state.value.selections, VoiceSelections()))
        wipe()
        val grouped = Phone(phoneKeys()).also { fill(it, true) }
        val missing = roles intersect stillDefault(grouped.providers.roles.value, RoleChoices())
        assertEquals("How hard a model thinks depends on its list of levels and is saved in the same file", setOf("reasoningEfforts"), missing)
        assertFalse(single.decision.backups.value.isEmpty())
    }

    /** The names of the fields that still have their default. */
    private fun <T : Any> stillDefault(value: T, default: T): Set<String> = value.javaClass.declaredFields
        .filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }.onEach { it.isAccessible = true }
        .filter { it.get(value) == it.get(default) }.map { it.name }.toSet()
}
