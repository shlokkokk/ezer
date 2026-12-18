package com.shlok.ezer.core.cap.video

class VideoInfo(
    val path: String,
    val durationMs: Long?,
    val width: Int,
    val height: Int,
    val mime: String,
    val bytes: Long,
    val hasAudio: Boolean,
)

class VideoFrame(val atMs: Long, val jpeg: ByteArray)

class SavedVideo(val savedAs: String, val uri: String, val bytes: Long)

interface VideoPort {
    suspend fun info(path: String): VideoInfo

    
    suspend fun frames(path: String, count: Int): List<VideoFrame>

    suspend fun saveToMovies(path: String, name: String?): SavedVideo
}

sealed class VideoError(message: String) : Exception(message) {
    class Unsupported(message: String) : VideoError(message)
    class TooLarge(val bytes: Long) : VideoError("video is too large")
    class BadVideo(message: String) : VideoError(message)
}
