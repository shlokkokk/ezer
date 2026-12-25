package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.action.ActionRisk
import com.shlok.ezer.core.action.Risk as ApprovalRisk
import com.shlok.ezer.core.cap.audio.AUDIO
import com.shlok.ezer.core.cap.audio.AudioPort
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.model.TtsError
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.safety.gate.ConfirmationRequest
import com.shlok.ezer.core.safety.gate.IrrevAction
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.ArgError
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Entry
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
    override val folds: Boolean = true

    override fun status(): CapabilityStatus = CapabilityStatus.Available

    override fun tools(): List<AgentTool> = buildList {
        add(AudioGenerateTool)
        if (saveEnabled) add(AudioSaveTool(askBeforeSave))
        if (speakTool) add(SpeakTool)
    }

    override fun sections(env: PromptEnv): List<String> =
        MediaShared.capabilitySections(id, tools().mapTo(mutableSetOf()) { it.name }, env)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = AudioState(port, saveEnabled, askBeforeSave, speakTool)
    }

    companion object {
        val KEY = CapabilityKey<AudioState>("engine_audio_state")
    }
}

private val audioGenerateDef = ToolDef(
    name = "audio_generate",
    description = Prompts.tool("audio_generate"),
    props = linkedMapOf(
        "text" to str("The script to speak, 1-4000 characters."),
        "voice" to str("Optional voice name; leave out to use the configured voice."),
        "speed" to num("Optional speaking speed, 0.25-4.0; leave out for the service default.", min = 0.25, max = 4.0),
        "format" to str("Output format: wav or mp3 (default wav).", enum = listOf("wav", "mp3")),
        "name" to str("Optional file name to suggest, without a path."),
    ),
    required = listOf("text"),
)

private val audioSaveDef = ToolDef(
    name = "audio_save",
    description = Prompts.tool("audio_save"),
    props = linkedMapOf(
        "path" to str("Workspace audio path, e.g. /workspace/out/audio/line.wav."),
        "name" to str("Optional file name to save as, without a path."),
    ),
    required = listOf("path"),
)

private val speakDef = ToolDef(
    name = "speak",
    description = Prompts.tool("speak"),
    props = linkedMapOf(
        "text" to str("The line to say, 1-2000 characters."),
        "voice" to str("Optional voice name; leave out to use the configured voice."),
    ),
    required = listOf("text"),
)

private fun mapAudioError(e: Exception): ToolExecution = when (e) {
    is TtsError.Unsupported -> fail("audio_unsupported", e.message ?: "Unsupported audio format or voice.", false)
    is TtsError.BadAudio -> fail("audio_bad_response", e.message ?: "Service returned invalid audio.", true)
    is TtsError.TooLarge -> fail("audio_too_large", e.message ?: "Audio file exceeds 20 MB limit.", true)
    is ModelError.IllegalHeader -> fail("audio_key_invalid", e.message ?: "Invalid API key header.", false)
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
    override val risk = Risk.Write
    override val logged: Boolean = true
    override val wideTarget: Boolean = true
    override val entry: Entry = Entry.Opens
    override val label: String = "Generate speech"

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[AudioCapability.KEY] ?: return fail("audio_unavailable", "Audio tools are unavailable.", false)
        val caps = state.port.capabilities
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
        if (voice != null && caps.voices != null && caps.voices.isNotEmpty() && voice !in caps.voices) {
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
    override val logged: Boolean = true
    override val label: String = "Save audio"

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    // Repair point 5: question lives inside approvalRisk, NOT askFirst.
    override fun approvalRisk(args: JsonObject): ApprovalRisk {
        if (!askBeforeSave) return ApprovalRisk(ActionRisk.Change)
        val rawName = (args["name"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val rawPath = (args["path"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val label = (rawName ?: rawPath.substringAfterLast('/')).take(120)
        return ApprovalRisk(
            level = ActionRisk.Change,
            ask = ConfirmationRequest(
                action = IrrevAction.other,
                target = "",
                content = "Save audio to music library: $label",
                amount = null,
                app = "ezer:music",
            ),
        )
    }

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[AudioCapability.KEY] ?: return fail("audio_unavailable", "Audio tools are unavailable.", false)
        if (!state.saveEnabled) return fail("audio_unsupported", "Saving audio to music library is disabled.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        val name = MediaShared.optionalName(a.o, "name")
        return try {
            val saved = state.port.saveToMusic(path, name)
            ok {
                put("path", path)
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
    override val entry: Entry = Entry.Opens
    override val label: String = "Speak"

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val state = ctx[AudioCapability.KEY] ?: return fail("audio_unavailable", "Audio tools are unavailable.", false)
        if (!state.speakTool) return fail("audio_unsupported", "Speak tool is disabled.", false)
        val text = a.str("text", min = 1, max = state.port.capabilities.maxChars.coerceAtLeast(1))!!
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
