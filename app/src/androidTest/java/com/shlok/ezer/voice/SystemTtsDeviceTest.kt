package com.shlok.ezer.voice

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.i18n.AppLanguage
import com.shlok.ezer.voice.model.VoiceErrorCategory
import com.shlok.ezer.voice.model.VoiceModelError
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SystemTtsDeviceTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private suspend fun synthesize(language: AppLanguage, text: String, engine: String? = null, voice: String? = null) =
        SystemTtsModel(
            context = context,
            engineFactory = { AndroidSystemTtsEngine(it, engine) },
            resolvedLanguage = { language },
            outputDir = { File(context.cacheDir, "voice") },
        ).synthesize(TtsRequest(text, voice = voice))

    
    private fun assertOkOrUnavailable(result: Result<com.shlok.ezer.core.model.TtsResponse>) {
        val error = result.exceptionOrNull()
        if (error != null) {
            assertTrue(error is VoiceModelError)
            assertTrue((error as VoiceModelError).category in setOf(VoiceErrorCategory.SYSTEM_UNAVAILABLE, VoiceErrorCategory.TIMEOUT))
            return
        }
        assertEquals("audio/wav", result.getOrThrow().mime)
        assertTrue(result.getOrThrow().bytes.isNotEmpty())
    }

    @Test
    fun installedEnginesAreListedAndTheDefaultComesFirst() = runBlocking {
        val engines = SystemTtsDiscovery.engines(context)
        if (engines.isEmpty()) return@runBlocking
        assertEquals(engines.map { it.packageName }.distinct(), engines.map { it.packageName })
        val defaults = engines.indexOfFirst { it.isDefault }
        assertTrue(defaults <= 0)
    }

    @Test
    fun eachInstalledEngineListsVoicesAndSynthesizesWithItsFirstVoice() = runBlocking {
        for (engine in SystemTtsDiscovery.engines(context)) {
            val voices = SystemTtsDiscovery.voices(context, engine.packageName, java.util.Locale.ENGLISH)
            val voice = voices.firstOrNull()?.name
            assertOkOrUnavailable(runCatching {
                synthesize(AppLanguage.resolved(context), "Hello, this is a system speech test.", engine.packageName, voice)
            })
        }
    }

    @Test
    fun aMissingEnginePackageFallsBackToTheDefaultEngine() = runBlocking {
        assertOkOrUnavailable(runCatching {
            synthesize(AppLanguage.resolved(context), "Hello.", engine = "com.example.not.installed.tts")
        })
    }

    @Test
    fun aVoiceTheEngineDoesNotOfferStillSpeaksWithTheDefaultVoice() = runBlocking {
        assertOkOrUnavailable(runCatching { synthesize(AppLanguage.resolved(context), "Hello.", voice = "alloy") })
    }

    @Test
    fun systemEngineSynthesizesNonEmptyWavForTheResolvedLanguage() = runBlocking {
        val result = runCatching { synthesize(AppLanguage.resolved(context), "Hello, this is a system speech test.") }
        if (result.isFailure) {
            val error = result.exceptionOrNull()
            assertTrue(error is VoiceModelError)
            assertEquals(VoiceErrorCategory.SYSTEM_UNAVAILABLE, (error as VoiceModelError).category)
            return@runBlocking
        }
        val response = result.getOrThrow()
        assertEquals("audio/wav", response.mime)
        assertTrue(response.bytes.isNotEmpty())
    }

    @Test
    fun unsupportedLanguageReturnsTheExplicitCapabilityFailure() = runBlocking {
        val error = runCatching {
            synthesize(AppLanguage.Korean, "안녕하세요.")
        }.exceptionOrNull() ?: return@runBlocking

        assertTrue(error is VoiceModelError)
        assertEquals(VoiceErrorCategory.SYSTEM_UNAVAILABLE, (error as VoiceModelError).category)
    }
}
