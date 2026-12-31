package com.shlok.ezer.settings

import com.shlok.ezer.core.engine.model.VideoBackends
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSelectionTest {
    private val OpenAiVideos = VideoBackends.of("openai-videos")!!
    private val openai = Provider("openai", "OpenAI", ProviderConfig.Kind.OpenAiResponses, "https://api.openai.com/v1")
    private val deepseek = Provider("ds", "DeepSeek", ProviderConfig.Kind.OpenAiCompat, "https://api.deepseek.com")
    private val relay = Provider("relay", "Relay", ProviderConfig.Kind.OpenAiCompat, "https://relay.example.com/api/v3")
    private val openaiHttp = Provider("openai-http", "OpenAI http", ProviderConfig.Kind.OpenAiCompat, "http://api.openai.com/v1")

    @Test fun onlyProvidersThatDeclareVideoGenerationAreOffered() {
        val offered = VideoProviders.compatible(listOf(deepseek, openai, relay, openaiHttp))
        assertEquals(listOf("openai"), offered.map { it.provider.id })
        assertEquals(OpenAiVideos, offered.single().backend)
    }

    @Test fun aCompatibleChoiceResolvesWithTheModelsDeclaredCapabilities() {
        val selection = VideoProviders.resolve(VideoChoice("openai", " sora-2-pro ", OpenAiVideos.id), listOf(openai))
        selection as VideoSelection.Ready
        assertEquals("sora-2-pro", selection.model)
        assertEquals(4..12, selection.capabilities.durations)
        assertTrue("1080p" in selection.capabilities.resolutions)
    }

    @Test fun aChoiceWithoutAModelIsNotReady() {
        val selection = VideoProviders.resolve(VideoChoice("openai", "  ", OpenAiVideos.id), listOf(openai))
        assertEquals(VideoSelection.NoModel(VideoTarget.of(VideoProvider(openai, OpenAiVideos))), selection)
    }

    @Test fun aRemovedProviderMakesTheChoiceStale() {
        assertEquals(
            VideoSelection.Stale(VideoSelection.Reason.ProviderRemoved),
            VideoProviders.resolve(VideoChoice("gone", "m", OpenAiVideos.id), listOf(openai)),
        )
    }

    @Test fun aProviderWhoseAddressChangedIsNoLongerUsed() {
        val moved = openai.copy(baseUrl = "https://relay.example.com/api/v3")
        assertEquals(
            VideoSelection.Stale(VideoSelection.Reason.NoLongerCompatible),
            VideoProviders.resolve(VideoChoice("openai", "sora-2", OpenAiVideos.id), listOf(moved)),
        )
    }

    @Test fun aChoiceSavedForANonVideoProviderIsStale() {
        assertEquals(
            VideoSelection.Stale(VideoSelection.Reason.NoLongerCompatible),
            VideoProviders.resolve(VideoChoice("ds", "m", OpenAiVideos.id), listOf(deepseek)),
        )
    }

    @Test fun anAddedServiceResolvesWithAnyAddressAndTheChosenProtocol() {
        val service = VideoService("video-service-1", "Relay", "https://relay.example.com/v1", OpenAiVideos.id)
        val selection = VideoProviders.resolve(VideoChoice(service.id, "my-sora", OpenAiVideos.id), listOf(deepseek), listOf(service))
        selection as VideoSelection.Ready
        assertEquals(VideoTarget(service.id, service.baseUrl, OpenAiVideos), selection.target)
        assertEquals(OpenAiVideos.capabilities("my-sora"), selection.capabilities)
    }
}
