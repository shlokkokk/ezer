package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.media.TranscribeError
import com.shlok.ezer.core.media.VideoError
import com.shlok.ezer.core.engine.model.BackupStopped
import com.shlok.ezer.core.model.ImageError
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.TtsError
import com.shlok.ezer.core.model.VideoModelError
import com.shlok.ezer.core.engine.model.takeWhole
import com.shlok.ezer.core.engine.model.neverSent
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.fail
import kotlinx.serialization.json.JsonPrimitive

/** What the model reads when a media service fails. The texts say what the user can do about it, so they are part of the behaviour. */
internal object MediaErrors {
    private const val DETAIL = 300

    /** The faults that every service can have. Null: the service has no text of its own, then the error speaks for itself. */
    private class Texts(
        val prefix: String,
        val auth: String,
        val quota: String,
        val busy: String,
        val refused: String,
        val missing: String,
        val blocked: String,
        val unreachable: String,
        val server: String,
        val garbled: String,
        val other: String,
    )

    private val IMAGE = Texts(
        "image",
        auth = "The image service rejected the API key or does not allow this model. Check Settings › Models › Image model.",
        quota = "The image service's quota is used up. Tell the user; do not retry.",
        busy = "The image service is rate limiting. Wait a little, then try once more if the task still needs it.",
        refused = "The image service refused this content. Rephrase the request or ask the user; do not try to bypass the filter.",
        missing = "The image service does not have this model. Check the model name in Settings › Models › Image model.",
        blocked = "This account cannot use this image model. Check Settings › Models › Image model or the provider's console.",
        unreachable = "Could not reach the image service. Check the network or proxy, then try again.",
        server = "The image service had a server error. Try again later.",
        garbled = "The image service returned something unreadable.",
        other = "Image generation failed.",
    )
    private val AUDIO = Texts(
        "audio",
        auth = "The voice service rejected the API key. Check Settings › Voice and calls › Read replies aloud.",
        quota = "The voice service's quota is used up. Tell the user; do not retry.",
        busy = "The voice service is rate limiting. Wait a little, then try once more.",
        refused = "The voice service refused this text. Rephrase it or ask the user.",
        missing = "The voice service does not have this model. Check Settings › Voice and calls › Read replies aloud.",
        blocked = "This account cannot use this voice model.",
        unreachable = "Could not reach the voice service. Check the network or proxy.",
        server = "The voice service had a server error. Try again later.",
        garbled = "The voice service returned something unreadable.",
        other = "Speech generation failed.",
    )
    private val TRANSCRIBE = Texts(
        "transcribe",
        auth = "The transcription service rejected the API key. Check Settings › Voice and calls › Voice input.",
        quota = "The transcription service's quota is used up. Tell the user; do not retry.",
        busy = "The transcription service is rate limiting. Wait a little, then try once more.",
        refused = "The transcription service refused this audio.",
        missing = "The transcription service does not have this model.",
        blocked = "This account cannot use this transcription model.",
        unreachable = "Could not reach the transcription service. Check the network or proxy.",
        server = "The transcription service had a server error. Try again later.",
        garbled = "The transcription service returned something unreadable.",
        other = "Transcription failed.",
    )
    private val VIDEO = Texts(
        "video",
        auth = "The video service rejected the API key.",
        quota = "The video service quota is used up.",
        busy = "The video service is rate limiting. Wait, then try once more.",
        refused = "The video service refused this content.",
        missing = "This account cannot use the video model.",
        blocked = "This account cannot use the video model.",
        unreachable = "Could not reach the video service.",
        server = "The video service had a server error.",
        garbled = "The video service returned something unreadable.",
        other = "Video generation failed.",
    )

    fun image(e: Throwable): ToolExecution = when (e) {
        is ImageError.Unsupported -> fail("image_unsupported", e.said("This image model does not support that request."))
        is ImageError.BadImage -> fail("image_bad_response", e.said("The image service returned something that is not an image."))
        is ImageError.NotFetched ->
            fail("image_bad_response", "The image was made, but it could not be downloaded. It is probably billed; ask the user before making it again.")
        is ImageError.TooLarge -> fail("image_too_large", "The image is larger than 20 MB; make a smaller one or choose another model.")
        is ModelError.Network, is ModelError.StreamCut ->
            if (neverSent(e)) shared(IMAGE, e)
            else fail("image_unconfirmed", "The answer was lost after the request was sent, so the image may have been made and billed. Do not try again unless the user asks.", recoverable = false)
        is ModelError.BadResponse -> fail("image_bad_response", "The image service returned something unreadable (${e.said("bad response")}).")
        is ModelError.ChainFailed -> image(e.primary)
        else -> stopped(e, "image", "image") ?: shared(IMAGE, e)
    }

    fun audio(e: Throwable): ToolExecution = when (e) {
        is TtsError.Unsupported -> fail("audio_unsupported", e.said("This voice model does not support that request."))
        is TtsError.BadAudio -> fail("audio_bad_response", e.said("The voice service returned something that is not audio."))
        is TtsError.TooLarge -> fail("audio_too_large", "The audio is larger than 20 MB.")
        is ModelError.IllegalHeader ->
            fail("audio_key_invalid", "The voice model API key contains invalid characters. Check Settings › Voice and calls › Read replies aloud.", recoverable = false)
        else -> stopped(e, "audio", "voice") ?: shared(AUDIO, e)
    }

    fun transcribe(e: Throwable): ToolExecution = when (e) {
        is TranscribeError.Unsupported -> fail("transcribe_unsupported", e.said("No file transcription model is configured."))
        is TranscribeError.TooLarge -> fail("transcribe_too_large", "The audio is larger than 25 MB; split it into parts first.")
        is TranscribeError.BadAudio -> fail("transcribe_bad_audio", e.said("The file is not an audio file Ezer can read."))
        is ModelError.ContentRefused -> fail("transcribe_refused", TRANSCRIBE.refused)
        else -> stopped(e, "transcribe", "speech") ?: shared(TRANSCRIBE, e)
    }

    /** Reading or saving a video that is already there. */
    fun videoFile(e: Throwable): ToolExecution = when (e) {
        is VideoError.Unsupported -> fail("video_unsupported", e.said("This video cannot be read."))
        is VideoError.TooLarge -> fail("video_too_large", "The video is too large; use a shorter clip or compress it first.")
        is VideoError.BadVideo -> fail("video_bad_media", e.said("The file is not a video Ezer can decode."))
        else -> fail("video_failed", e.said("Video operation failed."))
    }

    /** [ordered]: the service took the job. Only one that it calls failed costs nothing, so any other end must not lead to a second order. */
    fun videoJob(e: Throwable, ordered: Boolean = false): ToolExecution {
        val said = videoJobSaid(e)
        if (!ordered || e is VideoModelError.Failed || e is VideoModelError.Unconfirmed || e is BackupStopped) return said
        val why = (said.content["message"] as? JsonPrimitive)?.content.orEmpty()
        return fail((said.content["error"] as JsonPrimitive).content, "$why The video was already ordered and may be billed. Do not order it again unless the user asks.", recoverable = false)
    }

    private fun videoJobSaid(e: Throwable): ToolExecution = when (e) {
        is VideoModelError.Unsupported -> fail("video_unsupported", e.said("This video model does not support that request."))
        is VideoModelError.BadResponse -> fail("video_bad_response", e.said(VIDEO.garbled))
        is VideoModelError.Timeout -> fail("video_timeout", e.said("The video job timed out."))
        is VideoModelError.Failed -> fail("video_generation_failed", e.said("The video job failed."))
        is VideoModelError.Unconfirmed -> fail(
            "video_submit_unconfirmed",
            "The connection dropped after the request was sent, so the job may exist and be billed. Do not retry; tell the user to check the service console.",
            recoverable = false,
        )
        is ModelError.ModelNotFound, is ModelError.ModelNotAvailable -> fail("video_model_unavailable", e.said(VIDEO.blocked), recoverable = false)
        is ModelError.Server ->
            if (e.status in 400..499) fail("video_request_rejected", e.said("The video service rejected the request.")) else shared(VIDEO, e)
        else -> stopped(e, "video", "video") ?: shared(VIDEO, e)
    }

    private fun stopped(e: Throwable, prefix: String, kind: String): ToolExecution? = (e as? BackupStopped)?.let {
        fail("${prefix}_stopped_by_user", "The $kind model ${it.failed} failed and the user stopped the backup model. Do not try again unless the user asks.", recoverable = false)
    }

    private fun shared(t: Texts, e: Throwable): ToolExecution {
        fun say(code: String, text: String, again: Boolean = true) = fail("${t.prefix}_$code", text, recoverable = again)
        return when (e) {
            is ModelError.Auth -> say("auth_failed", t.auth, again = false)
            is ModelError.QuotaExceeded -> say("quota_exceeded", t.quota, again = false)
            is ModelError.RateLimited -> say("rate_limited", t.busy)
            is ModelError.ContentRefused -> say("content_filtered", t.refused)
            is ModelError.ModelNotFound -> say("model_missing", t.missing, again = false)
            is ModelError.ModelNotAvailable -> say("model_unavailable", t.blocked, again = false)
            is ModelError.Network, is ModelError.Proxy -> say("network_failed", t.unreachable)
            is ModelError.Server -> say("server_error", t.server)
            is ModelError.BadResponse -> say("bad_response", t.garbled)
            // A sign-in or a plan needs the user. Their own texts say what to do.
            is ModelError.SignInExpired -> say("auth_failed", e.said(t.auth), again = false)
            is ModelError.ChatGptLimitReached -> say("quota_exceeded", e.said(t.quota), again = false)
            is ModelError.AccountPlanNotAllowed, is ModelError.ChatGptNotEligible -> say("model_unavailable", e.said(t.blocked), again = false)
            is ModelError.ChainFailed -> shared(t, e.primary)
            else -> say("failed", e.said(t.other))
        }
    }

    private fun Throwable.said(otherwise: String): String = message?.takeIf { it.isNotBlank() }?.takeWhole(DETAIL) ?: otherwise
}
