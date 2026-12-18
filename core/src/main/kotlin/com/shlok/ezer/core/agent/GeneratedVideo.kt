package com.shlok.ezer.core.agent

@kotlinx.serialization.Serializable
data class GeneratedVideo(
    val path: String,
    val durationMs: Long? = null,
    val width: Int = 0,
    val height: Int = 0,
    val prompt: String? = null,
    val atMs: Long? = null,
)