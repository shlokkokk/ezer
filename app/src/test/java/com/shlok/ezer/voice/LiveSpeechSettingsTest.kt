package com.shlok.ezer.voice

import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.i18n.EnglishTexts
import com.shlok.ezer.settings.AesGcmKeyCipher
import com.shlok.ezer.settings.FeatureFlagsCapsuleTest.MemoryPrefs
import com.shlok.ezer.settings.KeyCipher
import java.io.IOException
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LiveSpeechSettingsTest {
    @get:Rule val texts = EnglishTexts()

    private fun cipher(): KeyCipher {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return AesGcmKeyCipher { key }
    }

    @Test fun choicesSurviveARestart() {
        for (c in listOf(
            SpeechChoice.FunAsr("ws://192.168.1.10:10095"), SpeechChoice.Bailian(),
            SpeechChoice.Bailian("paraformer-realtime-v2", BailianRegion.Singapore), SpeechChoice.Bailian(workspace = "llm-abc123"),
            SpeechChoice.FunAsr("ws://h:1", AsrLanguage.Japanese), SpeechChoice.Bailian(language = AsrLanguage.Cantonese),
        )) {
            val prefs = MemoryPrefs()
            SpeechSettings(prefs).set(c)
            assertEquals(c, SpeechSettings(prefs).choice.value)
        }
    }

    @Test fun brokenStoredChoicesFallBackToAuto() {
        for (raw in listOf(
            """{"type":"funasr","url":"ftp://x"}""", """{"type":"funasr"}""",
            """{"type":"bailian","model":"fun-asr-realtime","region":"Mars"}""", """{"type":"bailian","model":"bad model","region":"Singapore"}""",
            """{"type":"bailian","model":"fun-asr-realtime","region":"Singapore","workspace":"a.b"}""",
        )) {
            val prefs = MemoryPrefs().also { it.edit().putString("speech_choice", raw).apply() }
            assertEquals(raw, SpeechChoice.Auto, SpeechSettings(prefs).choice.value)
        }
    }

    @Test fun unknownLanguageIsAuto() {
        val prefs = MemoryPrefs().also { it.edit().putString("speech_choice", """{"type":"funasr","url":"ws://h:1","language":"xx"}""").apply() }
        assertEquals(SpeechChoice.FunAsr("ws://h:1"), SpeechSettings(prefs).choice.value)
    }

    @Test fun languagesAreRememberedPerTab() {
        val s = SpeechSettings(MemoryPrefs(), cipher())
        assertEquals(AsrLanguage.Auto, s.funAsrLanguage)
        s.saveFunAsr("h", AsrLanguage.English)
        assertEquals(AsrLanguage.English, s.funAsrLanguage)
        assertEquals(SpeechChoice.FunAsr("ws://h:10095", AsrLanguage.English), s.lastLive)
        s.saveBailian("k", SpeechChoice.Bailian(region = BailianRegion.Singapore, language = AsrLanguage.Korean))
        assertEquals(AsrLanguage.Korean, s.bailianLanguage(BailianRegion.Singapore))
        assertEquals(
            SpeechEngineSpec.Bailian("fun-asr-realtime", BailianRegion.Singapore, "", AsrLanguage.Korean),
            SpeechResolver.resolve(s.choice.value, SystemCapability(false, false), emptyList()),
        )
        s.clearBailian(BailianRegion.Singapore)
        assertEquals(AsrLanguage.Auto, s.bailianLanguage(BailianRegion.Singapore))
    }

    @Test fun funAsrAddressIsNormalizedAndRemembered() {
        val prefs = MemoryPrefs(); val s = SpeechSettings(prefs)
        assertNull(s.funAsrUrl)
        s.saveFunAsr("192.168.1.10")
        assertEquals(SpeechChoice.FunAsr("ws://192.168.1.10:10095"), s.choice.value)
        s.set(SpeechChoice.Off)
        assertEquals("ws://192.168.1.10:10095", SpeechSettings(prefs).funAsrUrl)
        assertThrows(IllegalArgumentException::class.java) { s.saveFunAsr("ftp://nope") }
        assertEquals(SpeechChoice.Off, s.choice.value)
    }

    @Test fun bailianKeysAreEncryptedKeptAndRemoved() {
        val prefs = MemoryPrefs(); val cipher = cipher()
        val s = SpeechSettings(prefs, cipher)
        val sg = SpeechChoice.Bailian("paraformer-realtime-v2", BailianRegion.Singapore, "llm-abc123")
        assertThrows(IllegalArgumentException::class.java) { s.saveBailian("", sg) }
        s.saveBailian(" sk-test-only ", sg)
        assertFalse(prefs.all.toString().contains("sk-test-only"))
        val again = SpeechSettings(prefs, cipher)
        assertEquals(sg, again.choice.value)
        assertEquals("sk-test-only", again.bailianKey(BailianRegion.Singapore))
        assertTrue(again.hasBailianKey(BailianRegion.Singapore))
        assertEquals("paraformer-realtime-v2", again.bailianModel(BailianRegion.Singapore))
        assertEquals("llm-abc123", again.bailianWorkspace(BailianRegion.Singapore))
        again.set(SpeechChoice.Off)
        again.saveBailian("", SpeechChoice.Bailian("fun-asr-realtime", BailianRegion.Singapore))
        assertEquals("sk-test-only", again.bailianKey(BailianRegion.Singapore))
        assertEquals(SpeechChoice.Bailian("fun-asr-realtime", BailianRegion.Singapore), again.choice.value)
        assertNull(SpeechSettings(prefs, cipher()).bailianKey(BailianRegion.Singapore))
        assertThrows(IllegalArgumentException::class.java) { again.saveBailian("k", SpeechChoice.Bailian("bad model")) }
        assertThrows(IllegalArgumentException::class.java) { again.saveBailian("k", SpeechChoice.Bailian(workspace = "abc")) }
        again.clearBailian(BailianRegion.Singapore)
        assertFalse(again.hasBailianKey(BailianRegion.Singapore)); assertNull(again.bailianKey(BailianRegion.Singapore))
        assertEquals(SpeechChoice.Off, again.choice.value)
        assertEquals("", again.bailianWorkspace(BailianRegion.Singapore))
    }

    @Test fun clearingBailianKeepsAnotherActiveChoice() {
        val s = SpeechSettings(MemoryPrefs(), cipher())
        s.saveBailian("k", SpeechChoice.Bailian())
        s.set(SpeechChoice.System)
        s.clearBailian(BailianRegion.Singapore)
        assertEquals(SpeechChoice.System, s.choice.value)
        assertNull(s.bailianKey(BailianRegion.Singapore))
    }

    @Test fun lastLiveFollowsTheLastSavedKind() {
        val prefs = MemoryPrefs(); val cipher = cipher()
        val s = SpeechSettings(prefs, cipher)
        assertNull(s.lastLive); assertFalse(s.hasLive)
        s.saveFunAsr("192.168.1.10")
        assertEquals(SpeechChoice.FunAsr("ws://192.168.1.10:10095"), s.lastLive)
        s.saveBailian("k", SpeechChoice.Bailian(region = BailianRegion.Singapore))
        s.set(SpeechChoice.Off)
        assertEquals(SpeechChoice.Bailian(region = BailianRegion.Singapore), SpeechSettings(prefs, cipher).lastLive)
        s.clearBailian(BailianRegion.Singapore)
        assertNull(s.lastLive)
        assertEquals("ws://192.168.1.10:10095", s.funAsrUrl)
    }

    @Test fun resolverGivesTheLiveEnginesWithoutTouchingSystemSpeech() {
        val none = SystemCapability(false, false)
        assertEquals(SpeechEngineSpec.FunAsr("ws://h:1"), SpeechResolver.resolve(SpeechChoice.FunAsr("ws://h:1"), none, emptyList()))
        assertEquals(
            SpeechEngineSpec.Bailian("fun-asr-realtime", BailianRegion.Singapore, "llm-abc"),
            SpeechResolver.resolve(SpeechChoice.Bailian(workspace = "llm-abc"), SystemCapability(true, true), emptyList()),
        )
    }

    @Test fun summariesNameTheService() {
        val none = SystemCapability(false, false)
        assertEquals(SpeechOptions.Summary("Qwen (self-hosted)", "192.168.1.10:10095", false), SpeechOptions.summary(SpeechChoice.FunAsr("ws://192.168.1.10:10095"), none, emptyList()))
        assertEquals(SpeechOptions.Summary("fun-asr-realtime", "Alibaba Cloud Bailian · Singapore", false), SpeechOptions.summary(SpeechChoice.Bailian(), none, emptyList()))
        assertEquals(
            SpeechOptions.Summary("paraformer-realtime-v2", "Alibaba Cloud Bailian · Singapore", false),
            SpeechOptions.summary(SpeechChoice.Bailian("paraformer-realtime-v2", BailianRegion.Singapore), none, emptyList()),
        )
    }

    @Test fun probeFailuresAreExplainedWithoutServerText() {
        assertEquals("The service rejected the key. Check the key and that it belongs to the chosen region.", SpeechOptions.probeFailure(ModelError.Auth()))
        assertEquals("The service rejected the key. Check the key and that it belongs to the chosen region.", SpeechOptions.probeFailure(LiveAsrError("InvalidApiKey", auth = true)))
        assertEquals("The service refused the request (ModelNotFound).", SpeechOptions.probeFailure(LiveAsrError("ModelNotFound")))
        assertEquals("Couldn't reach the service. Check the address and that the service is running.", SpeechOptions.probeFailure(IOException("refused")))
        assertEquals("Couldn't reach the service. Check the address and that the service is running.", SpeechOptions.probeFailure(ModelError.Network()))
    }
}
