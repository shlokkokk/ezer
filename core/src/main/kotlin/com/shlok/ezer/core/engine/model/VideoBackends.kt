package com.shlok.ezer.core.engine.model

import com.shlok.ezer.core.model.VideoBackend
import com.shlok.ezer.core.model.VideoCapabilities
import com.shlok.ezer.core.model.VideoEndpoint
import com.shlok.ezer.core.model.VideoModel
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** All services that make videos. The ids are saved in the settings. */
object VideoBackends {
    private const val SLOW_MS = 10_000L
    private val WIDE = setOf("16:9", "9:16")
    private val THREE = WIDE + "1:1"
    private val FIVE = THREE + "4:3" + "3:4"

    val all: List<VideoBackend> = listOf(
        Backend("openai-videos", listOf("sora-2", "sora-2-pro"), "api.openai.com", make = ::OpenAiVideo) { model ->
            VideoCapabilities(4..12, WIDE, if (model == "sora-2-pro") setOf("720p", "1080p") else setOf("720p"), supportsFirstFrame = true)
        },
        Backend("dashscope-wan", listOf("wan2.7-t2v", "wan2.7-i2v"), "dashscope-intl.aliyuncs.com", SLOW_MS, make = ::WanVideo) { model ->
            val fromPicture = model == "wan2.7-i2v"
            VideoCapabilities(2..15, if (fromPicture) THREE else FIVE, setOf("720p", "1080p"), fromPicture, firstFrameKeepsAspect = fromPicture, supportsAudio = model.startsWith("wan2.7"))
        },
        Backend("minimax-hailuo", listOf("MiniMax-Hailuo-2.3", "MiniMax-Hailuo-02"), "api.minimax.io", SLOW_MS, make = ::HailuoVideo) {
            VideoCapabilities(6..10, setOf("16:9"), setOf("768p", "1080p"), true, firstFrameKeepsAspect = true, durationsByResolution = mapOf("768p" to setOf(6, 10), "1080p" to setOf(6)))
        },
        Backend("zhipu-cogvideo", listOf("cogvideox-3", "cogvideox-flash"), "api.z.ai", path = "/api/paas/", make = ::CogVideo) { model ->
            if (model != "cogvideox-3") VideoCapabilities(5..6, THREE, setOf("720p"), true)
            else VideoCapabilities(5..10, THREE, setOf("720p", "1080p"), true, supportsAudio = true, durationsByResolution = mapOf("720p" to setOf(5, 10), "1080p" to setOf(5, 10)))
        },
        Backend("siliconflow-video", listOf("Wan-AI/Wan2.2-T2V-A14B", "Wan-AI/Wan2.2-I2V-A14B"), "api.siliconflow.com", make = ::SiliconFlowVideo) { model ->
            VideoCapabilities(5..5, THREE, setOf("720p"), supportsFirstFrame = "I2V" in model)
        },
        Backend("kling", listOf("kling-4.0"), ".klingai.com", SLOW_MS, defaultBaseUrl = "https://api-singapore.klingai.com", make = ::KlingVideo) {
            VideoCapabilities(3..30, FIVE + "21:9", setOf("720p", "1080p"), true, firstFrameKeepsAspect = true)
        },
    )

    fun of(id: String?): VideoBackend? = all.find { it.id == id }
    fun forBaseUrl(baseUrl: String): VideoBackend? = all.find { it.serves(baseUrl) }

    /** A [host] with a point in front means every host below it. Only these addresses ever get a key. */
    private class Backend(
        override val id: String, override val models: List<String>, private val host: String, private val pollMs: Long = 5_000, private val path: String = "/",
        override val defaultBaseUrl: String? = null, private val make: (HttpUrl, String) -> VideoService, private val able: (String) -> VideoCapabilities,
    ) : VideoBackend {
        override val modelHint: String get() = models.first()

        override fun serves(baseUrl: String): Boolean {
            val url = baseUrl.trim().toHttpUrlOrNull() ?: return false
            return url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() && "${url.encodedPath}/".startsWith(path) &&
                if (host.startsWith(".")) url.host.endsWith(host) else url.host == host
        }

        override fun capabilities(model: String): VideoCapabilities = able(model)

        override fun create(endpoint: VideoEndpoint): VideoModel = VideoJobModel(endpoint, able(endpoint.model), make(MediaLine.url(endpoint.baseUrl), endpoint.model), pollMs)
    }
}
