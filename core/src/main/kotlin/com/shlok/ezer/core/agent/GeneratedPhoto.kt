package com.shlok.ezer.core.agent

@kotlinx.serialization.Serializable
data class GeneratedPhoto(
    val path: String,
    val width: Int = 0,
    val height: Int = 0,
    val prompt: String? = null,
    val atMs: Long? = null,
)
