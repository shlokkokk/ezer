package com.shlok.ezer.core.agent

@kotlinx.serialization.Serializable
data class GeneratedAudio(
    val path: String,
    val durationMs: Long? = null,
    val text: String? = null,
    val atMs: Long? = null,
)
