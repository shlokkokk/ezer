package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.SavedAudio
import com.shlok.ezer.core.model.StoredAudio
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsError
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.num
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

const val AUDIO = "audio"

interface AudioPort {
    val modelName: String
    val capabilities: TtsCapabilities
    suspend fun synthesize(request: TtsRequest): TtsResponse
    suspend fun store(response: TtsResponse, nameHint: String?, text: String): StoredAudio
    suspend fun saveToMusic(path: String, name: String?): SavedAudio
    suspend fun speak(request: TtsRequest)
}

internal class AudioState(
    val port: AudioPort,
    val saveEnabled: Boolean,
    val askBeforeSave: Boolean,
    val speakTool: Boolean,
)

internal class AudioCapability(
    private val port: AudioPort,
    private val saveEnabled: Boolean = true,
    private val askBeforeSave: Boolean = false,
    private val speakTool: Boolean = false,
) : Capability {
    override val id: String = AUDIO

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = buildList {
        add(AudioGenerateTool)
        if (saveEnabled) add(AudioSaveTool(askBeforeSave))
        if (speakTool) add(SpeakTool)
    }

    override fun sections(env: PromptEnv): List<String> = emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = AudioState(port, saveEnabled, askBeforeSave, speakTool)
    }

    companion object {
        val KEY = CapabilityKey<AudioState>("engine_audio_state")
    }
}

private val audioGenerateDef = ToolDef(
    name = "audio_generate",
    description = "Generate spoken audio from text with the configured paid TTS model and save it under /workspace/.",
    props = mapOf(
        "text" to str("Text to synthesize (up to the model limit, default 4000 chars)."),
        "voice" to str("Optional voice id."),
        "speed" to num("Playback speed (0.25 to 4.0).", min = 0.25, max = 4.0),
        "format" to str("Audio format: wav or mp3 (default wav).", enum = listOf("wav", "mp3")),
        "name" to str("Optional output filename hint (up to 120 chars)."),
    ),
    required = listOf("text"),
)

private val audioSaveDef = ToolDef(
    name = "audio_save",
    description = "Save an audio file from /workspace/ to the phone's music library.",
    props = mapOf(
        "path" to str("Audio path under /workspace/."),
        "name" to str("Optional output filename (up to 120 chars)."),
    ),
    required = listOf("path"),
)

private val speakDef = ToolDef(
    name = "speak",
    description = "Speak a short line aloud using the configured TTS model.",
    props = mapOf(
        "text" to str("Text to speak aloud (up to the model limit, default 2000 chars)."),
        "voice" to str("Optional voice id."),
    ),
    required = listOf("text"),
)

private fun mapAudioError(e: Exception): ToolExecution = when (e) {
    is TtsError.Unsupported -> fail("audio_unsupported", e.message ?: "Unsupported audio format or voice.", false)
    is TtsError.BadAudio -> fail("audio_bad_response", e.message ?: "Service returned invalid audio.", true)
    is TtsError.TooLarge -> fail("audio_too_large", e.message ?: "Audio file exceeds 20 MB limit.", true)
    is ModelError -> {
        val (code, recoverable) = MediaShared.mapModelError("audio", e)
        fail(code, e.message ?: "Audio synthesis failed.", recoverable)
    }
    else -> fail("audio_failed", e.message ?: "Audio operation failed.", true)
}

internal object AudioGenerateTool : AgentTool {
    override val def = audioGenerateDef
    override val verb = Verb.AudioGenerate
    override val capability = AUDIO
    override val offScreen = true
    override val risk = Risk.External

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[AudioCapability.KEY] ?: return fail("audio_unavailable", "Audio port is unavailable.", false)
        val caps = state.port.capabilities
        // Validate ALL inputs (including name) BEFORE calling the paid service (fixes F3).
        val text = a.str("text", min = 1, max = caps.maxChars.coerceAtLeast(1))!!
        val nameHint = MediaShared.optionalName(a.o, "name")
        val voice = a.str("voice", min = 1, max = 120)
        val speedDouble = a.number("speed")
        if (speedDouble != null && (speedDouble < 0.25 || speedDouble > 4.0)) {
            throw ArgError("speed", "must be between 0.25 and 4.0")
        }
        val format = a.str("format", min = 1, max = 16)?.lowercase() ?: "wav"
        if (format !in setOf("wav", "mp3")) {
            throw ArgError("format", "must be 'wav' or 'mp3'")
        }
        if (caps.formats.isNotEmpty() && format !in caps.formats.map { it.lowercase() }) {
            throw ArgError("format", "unsupported format '$format' for ${state.port.modelName}")
        }
        if (voice != null && caps.voices != null && caps.voices!!.isNotEmpty() && voice !in caps.voices!!) {
            throw ArgError("voice", "unsupported voice '$voice' for ${state.port.modelName}")
        }

        val req = TtsRequest(text = text, voice = voice, speed = speedDouble?.toFloat(), format = format)
        val response = try {
            state.port.synthesize(req)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            return mapAudioError(e)
        }
        return try {
            val stored = state.port.store(response, nameHint, text)
            ok {
                put("model", state.port.modelName)
                put("path", stored.path)
                put("mime", stored.mime)
                put("bytes", stored.bytes)
                put("format", format)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            fail("audio_failed", e.message ?: "Audio was generated but could not be stored.", true)
        }
    }
}

internal class AudioSaveTool(private val askBeforeSave: Boolean = true) : AgentTool {
    override val def = audioSaveDef
    override val verb = Verb.AudioSave
    override val capability = AUDIO
    override val offScreen = true
    override val risk = Risk.Write

    override fun askFirst(args: JsonObject): ConfirmationRequest? {
        if (!askBeforeSave) return null
        val rawName = (args["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val rawPath = (args["path"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val label = (rawName ?: rawPath.substringAfterLast('/')).take(120)
        return ConfirmationRequest(
            action = IrrevAction.submit,
            target = "music",
            content = label,
            amount = null,
            app = "ezer:music",
        )
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[AudioCapability.KEY] ?: return fail("audio_unavailable", "Audio port is unavailable.", false)
        if (!state.saveEnabled) return fail("audio_unsupported", "Saving audio to music library is disabled.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        val name = MediaShared.optionalName(a.o, "name")
        return try {
            val saved = state.port.saveToMusic(path, name)
            ok {
                put("savedAs", saved.savedAs)
                put("uri", saved.uri)
                put("bytes", saved.bytes)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            mapAudioError(e)
        }
    }
}

internal object SpeakTool : AgentTool {
    override val def = speakDef
    override val verb = Verb.Speak
    override val capability = AUDIO
    override val offScreen = true
    override val risk = Risk.Read

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[AudioCapability.KEY] ?: return fail("audio_unavailable", "Audio port is unavailable.", false)
        if (!state.speakTool) return fail("audio_unsupported", "Speak tool is disabled.", false)
        val maxChars = state.port.capabilities.maxChars.coerceAtLeast(1)
        val text = a.str("text", min = 1, max = maxChars)!!
        val voice = a.str("voice", min = 1, max = 120)
        return try {
            state.port.speak(TtsRequest(text = text, voice = voice))
            ok { put("played", true) }
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            mapAudioError(e)
        }
    }
}

internal object AudioGroup {
    val tools: List<AgentTool> = listOf(AudioGenerateTool, AudioSaveTool(askBeforeSave = true), SpeakTool)
}
