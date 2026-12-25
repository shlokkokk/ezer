package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.put

const val TRANSCRIBE = "transcribe"

class Transcript(val text: String, val language: String? = null)

sealed class TranscribeError(message: String) : Exception(message) {
    class Unsupported(message: String) : TranscribeError(message)
    class TooLarge(val bytes: Long) : TranscribeError("audio is too large")
    class BadAudio(message: String) : TranscribeError(message)
}

interface TranscribePort {
    suspend fun transcribe(path: String, language: String?): Transcript
}

internal class TranscribeState(
    val fixedPort: TranscribePort?,
    val portProvider: (() -> TranscribePort?)?,
) {
    fun currentPort(): TranscribePort? = portProvider?.invoke() ?: fixedPort
}

internal class TranscribeCapability(
    private val fixedPort: TranscribePort? = null,
    private val portProvider: (() -> TranscribePort?)? = null,
) : Capability {
    override val id: String = TRANSCRIBE
    override val dynamicAvailability: Boolean = portProvider != null

    private fun currentPort(): TranscribePort? = portProvider?.invoke() ?: fixedPort

    override fun status(): CapabilityStatus =
        if (currentPort() != null) CapabilityStatus.Available
        else CapabilityStatus.Unavailable("transcribe_unavailable")

    override fun tools(): List<AgentTool> =
        if (currentPort() != null) TranscribeGroup.tools else emptyList()

    override fun sections(env: PromptEnv): List<String> = emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = TranscribeState(fixedPort, portProvider)
    }

    companion object {
        val KEY = CapabilityKey<TranscribeState>("engine_transcribe_state")
    }
}

private val transcribeDef = ToolDef(
    name = "audio_transcribe",
    description = "Transcribe an audio file under /workspace/ into text using the configured speech model.",
    props = mapOf(
        "path" to str("Audio file path under /workspace/ (max 500 chars)."),
        "language" to str("Optional language code hint (max 20 chars)."),
    ),
    required = listOf("path"),
)

internal object AudioTranscribeTool : AgentTool {
    override val def = transcribeDef
    override val verb = Verb.AudioTranscribe
    override val capability = TRANSCRIBE
    override val offScreen = true
    override val risk = Risk.Read

    override fun available(ctx: ToolContext): Boolean =
        ctx[TranscribeCapability.KEY]?.currentPort() != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val port = ctx[TranscribeCapability.KEY]?.currentPort()
            ?: return fail("transcribe_unavailable", "Speech transcription model is unavailable.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        val language = a.str("language", min = 1, max = 20)
        return try {
            val result = port.transcribe(path, language)
            ok {
                put("path", path)
                put("text", result.text)
                if (!result.language.isNullOrBlank()) put("language", result.language)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: TranscribeError.Unsupported) {
            fail("transcribe_unsupported", e.message ?: "Audio format is unsupported.", false)
        } catch (e: TranscribeError.TooLarge) {
            fail("transcribe_too_large", e.message ?: "Audio file exceeds 25 MB limit.", false)
        } catch (e: TranscribeError.BadAudio) {
            fail("transcribe_bad_audio", e.message ?: "Audio file could not be decoded.", true)
        } catch (e: ModelError.ContentRefused) {
            fail("transcribe_refused", e.message ?: "Transcription refused.", true)
        } catch (e: ModelError) {
            val (code, recoverable) = MediaShared.mapModelError("transcribe", e)
            fail(code, e.message ?: "Transcription failed.", recoverable)
        } catch (e: Exception) {
            fail("transcribe_failed", e.message ?: "Transcription failed.", true)
        }
    }
}

internal object TranscribeGroup {
    val tools: List<AgentTool> = listOf(AudioTranscribeTool)
}
