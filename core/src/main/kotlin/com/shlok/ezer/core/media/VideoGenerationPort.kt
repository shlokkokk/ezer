package com.shlok.ezer.core.media

import com.shlok.ezer.core.model.VideoCapabilities
import com.shlok.ezer.core.model.VideoJobStage

class VideoTake(
    val path: String,
    val durationMs: Long?,
    val width: Int,
    val height: Int,
    val poster: ByteArray? = null,
)

class VideoGenerationRequest(
    val prompt: String,
    val durationSec: Int,
    val aspect: String,
    val resolution: String,
    val firstFramePath: String? = null,
    /** What the file is to be called. Null: after the [prompt]. */
    val name: String? = null,
)

interface VideoGenerationPort {
    val modelName: String
    val capabilities: VideoCapabilities

    
    suspend fun generate(request: VideoGenerationRequest, onStage: suspend (VideoJobStage) -> Unit = {}): VideoTake
}
