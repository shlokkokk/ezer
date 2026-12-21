package com.shlok.ezer.voice

import com.shlok.ezer.core.model.StreamingTtsModel
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsModel
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import com.shlok.ezer.settings.FeatureFlagsCapsuleTest.MemoryPrefs
import com.shlok.ezer.settings.TtsProtocol
import com.shlok.ezer.settings.VoiceChoice
import com.shlok.ezer.settings.VoiceSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudTest {
    @Test fun disabledVoiceNeverResolvesAModelOrSynthesizes() = runTest {
        val prefs = MemoryPrefs()
        val settings = VoiceSettings(prefs)
        settings.setChoice(VoiceChoice("p", "m", TtsProtocol.OpenAiSpeech, "alloy"))
        settings.setAutoRead(true)
        settings.setEnabled(false)
        val restored = VoiceSettings(prefs)

        readAloud("answer", restored,
            model = { _, _ -> error("disabled voice must not resolve a provider") },
            play = { _, _, _ -> error("disabled voice must not play audio") },
        )
    }

    @Test fun enabledVoiceUsesSettingsAndDisablingBlocksTheNextCall() = runTest {
        val settings = VoiceSettings(MemoryPrefs())
        settings.setChoice(VoiceChoice("p", "m", TtsProtocol.OpenAiSpeech, "alloy", 1.2f))
        val requests = mutableListOf<TtsRequest>()
        var resolved = 0
        val streamingChoices = mutableListOf<Boolean>()
        val model = object : TtsModel {
            override val name = "test"
            override val capabilities = TtsCapabilities()
            override suspend fun synthesize(request: TtsRequest): TtsResponse {
                requests += request
                return TtsResponse(byteArrayOf(1, 2), "audio/wav")
            }
        }
        suspend fun speak() = readAloud("answer", settings,
            model = { _, _ -> resolved++; model },
            play = { selected, request, streaming ->
                selected.synthesize(request.single())
                streamingChoices += streaming
            },
        )

        speak()
        settings.setEnabled(false)
        speak()

        assertEquals(1, resolved)
        assertEquals(listOf(false), streamingChoices)
        assertEquals(listOf(TtsRequest("answer", "alloy", 1.2f, "wav")), requests)
    }

    @Test fun longStreamingReplyKeepsShortParagraphsAndCompleteListItemsTogether() = runTest {
        val intro = "\u53e5".repeat(24) + "\u3002\n\n"
        val firstItems = "- ${"\u7532".repeat(30)}\n- ${"\u4e59".repeat(16)}\n"
        val remainingItems = "- ${"\u4e19".repeat(16)}\n- ${"\u4e01".repeat(16)}\n\n"
        val closing = "${"\u5c3e".repeat(18)}\uff1f"

        val requests = streamingRequests(intro + firstItems + remainingItems + closing)

        assertEquals(listOf(intro + firstItems, remainingItems + closing).map { TtsRequest(it, "alloy", 1f, "wav") }, requests)
    }

    @Test fun splittingPreservesWholeGraphemes() = runTest {
        val beforeEmoji = "\u7532".repeat(75) + "aa"
        val first = beforeEmoji + "👩‍💻"
        val text = first + "\u4e59".repeat(77)

        val requests = streamingRequests(text)

        assertEquals(first, requests.first().text)
        assertEquals(text, requests.joinToString("") { it.text })
    }

    
    @Test fun longReplyIsReadInFullInSegmentsForEveryModel() = runTest {
        val text = ("\u8fd9\u662f\u4e00\u53e5\u5f88\u666e\u901a\u7684\u8bdd\uff0c\u7528\u6765\u51d1\u957f\u5ea6\u3002".repeat(4) + "\n\n").repeat(60) + "Plain English sentences follow here. ".repeat(80)
        for (model in listOf(streamingModel(), wholeModel())) {
            val requests = streamingRequests(text, model)
            assertTrue(text.length > 4000)
            assertTrue(requests.size > 10)
            assertEquals(text.replace(Regex("\\s+"), ""), requests.joinToString("") { it.text }.replace(Regex("\\s+"), ""))
            assertTrue(requests.all { it.text.length <= 228 })
        }
    }

    @Test fun longLatinReplySplitsBetweenWords() = runTest {
        val text = "ordinary words ".repeat(28)
        val requests = streamingRequests(text)

        assertEquals(text, requests.joinToString("") { it.text })
        assertEquals(true, requests.dropLast(1).all { it.text.endsWith(" ") })
        assertEquals(true, requests.all { it.text.trim().length <= 228 })
    }

    @Test fun blankTextAndWhitespaceBetweenParagraphsNeverBecomeRequests() = runTest {
        val text = "\u9996\u6bb5\u3002\n\n" + " ".repeat(400) + "\u672b\u6bb5\u3002"

        assertEquals(emptyList<TtsRequest>(), streamingRequests(" \n\t "))
        assertEquals(listOf("\u9996\u6bb5\u3002", "\u672b\u6bb5\u3002"), streamingRequests(text).map { it.text.trim() })
    }

    private fun streamingModel() = object : StreamingTtsModel {
        override val name = "test"
        override val capabilities = TtsCapabilities()
        override suspend fun synthesize(request: TtsRequest) = error("playback is injected")
        override fun streamAudio(request: TtsRequest) = error("playback is injected")
    }

    private fun wholeModel() = object : TtsModel {
        override val name = "whole"
        override val capabilities = TtsCapabilities()
        override suspend fun synthesize(request: TtsRequest) = error("playback is injected")
    }

    private suspend fun streamingRequests(text: String, model: TtsModel = streamingModel()): List<TtsRequest> {
        val settings = VoiceSettings(MemoryPrefs())
        settings.setChoice(VoiceChoice("p", "m", TtsProtocol.OpenAiSpeech, "alloy"))
        val requests = mutableListOf<List<TtsRequest>>()
        readAloud(text, settings,
            model = { _, _ -> model },
            play = { _, batch, streaming ->
                assertEquals(true, streaming)
                requests += batch
            },
        )
        return requests.flatten()
    }
}
