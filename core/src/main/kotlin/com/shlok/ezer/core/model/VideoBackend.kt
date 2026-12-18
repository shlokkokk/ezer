package com.shlok.ezer.core.model

import okhttp3.OkHttpClient

class VideoEndpoint(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val http: OkHttpClient,
    val headers: Map<String, String> = emptyMap(),
    val nextKey: (() -> String?)? = null,
    val keyLedger: KeyLedger? = null,
)

interface VideoBackend {
    
    val id: String

    
    val modelHint: String

    
    val models: List<String> get() = listOf(modelHint)

    
    val defaultBaseUrl: String? get() = null

    
    fun serves(baseUrl: String): Boolean

    
    fun capabilities(model: String): VideoCapabilities

    fun create(endpoint: VideoEndpoint): VideoModel
}

object VideoBackends {
    val all: List<VideoBackend> = listOf(OpenAiVideos, DashScopeWan, MiniMaxHailuo, ZhipuCogVideo, SiliconFlowVideo, KlingVideo)

    fun of(id: String?): VideoBackend? = all.firstOrNull { it.id == id }

    
    fun forBaseUrl(baseUrl: String): VideoBackend? = all.firstOrNull { it.serves(baseUrl) }
}
