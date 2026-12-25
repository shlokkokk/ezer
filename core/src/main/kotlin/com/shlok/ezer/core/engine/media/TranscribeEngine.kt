package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.cap.transcribe.TRANSCRIBE
import com.shlok.ezer.core.cap.transcribe.TranscribeError
import com.shlok.ezer.core.cap.transcribe.TranscribePort
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.CapabilityKey
import com.shlok.ezer.core.capability.CapabilityStatus
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.model.BackupStopped
import com.shlok.ezer.core.model.ModelError
import com.shlok.ezer.core.prompt.Prompts
import com.shlok.ezer.core.screen.observation.ObsKind
import com.shlok.ezer.core.screen.observation.Observation
import com.shlok.ezer.core.screen.observation.Place
import com.shlok.ezer.core.tool.AgentTool
import com.shlok.ezer.core.tool.Args
import com.shlok.ezer.core.tool.Concurrency
import com.shlok.ezer.core.tool.Entry
import com.shlok.ezer.core.tool.Risk
import com.shlok.ezer.core.tool.ToolContext
import com.shlok.ezer.core.tool.ToolDef
import com.shlok.ezer.core.tool.ToolExecution
import com.shlok.ezer.core.tool.Verb
import com.shlok.ezer.core.tool.fail
import com.shlok.ezer.core.tool.ok
import com.shlok.ezer.core.tool.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal class TranscribeState(
    private val fixedPort: TranscribePort?,
    private val portProvider: (() -> TranscribePort?)?,
) {
    // Repair point 16: if portProvider is present, it alone decides (no fallback to fixedPort).
    fun currentPort(): TranscribePort? = if (portProvider != null) portProvider.invoke() else fixedPort
}

internal class TranscribeCapability(
    private val fixedPort: TranscribePort? = null,
    private val portProvider: (() -> TranscribePort?)? = null,
) : Capability {
    override val id: String = TRANSCRIBE
    override val folds: Boolean = true
    override val dynamicAvailability: Boolean = portProvider != null

    private fun currentPort(): TranscribePort? = if (portProvider != null) portProvider.invoke() else fixedPort

    override fun status(): CapabilityStatus =
        if (currentPort() != null) CapabilityStatus.Available
        else CapabilityStatus.Unavailable("transcribe_unavailable")

    override fun tools(): List<AgentTool> = TranscribeGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        MediaShared.capabilitySections(id, tools().mapTo(mutableSetOf()) { it.name }, env)

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = TranscribeState(fixedPort, portProvider)
    }

    companion object {
        val KEY = CapabilityKey<TranscribeState>("engine_transcribe_state")
    }
}

private val transcribeDef = ToolDef(
    name = "audio_transcribe",
    description = Prompts.tool("audio_transcribe"),
    props = linkedMapOf(
        "path" to str("Workspace audio path, e.g. /workspace/inbox/voice.m4a or /workspace/out/audio/line.wav."),
        "language" to str("Optional language hint, e.g. zh or en."),
    ),
    required = listOf("path"),
)

internal object AudioTranscribeTool : AgentTool {
    override val def = transcribeDef
    override val verb = Verb.AudioTranscribe
    override val capability = TRANSCRIBE
    override val offScreen = true
    override val risk = Risk.Read
    override val entry: Entry = Entry.Opens
    override val concurrency: Concurrency = Concurrency.ParallelSafe
    override val label: String = "Transcribe audio"

    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext): String? =
        (o["path"] as? JsonPrimitive)?.contentOrNull

    override fun available(ctx: ToolContext): Boolean =
        ctx[TranscribeCapability.KEY]?.currentPort() != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val port = ctx[TranscribeCapability.KEY]?.currentPort()
            ?: return fail("transcribe_unavailable", "No speech transcription model is configured. Ask the user to pick one in Settings > Models.", false)
        val path = MediaShared.requireWorkspacePath(a.str("path", min = 1, max = 500)!!, "path")
        val language = a.str("language", min = 1, max = 20)
        return try {
            val result = port.transcribe(path, language)
            val obs = if (result.text.isNotBlank()) {
                listOf(
                    Observation(
                        kind = ObsKind.Output,
                        text = result.text,
                        source = "audio_transcribe $path",
                        place = Place.file("audio_transcribe $path"),
                    ),
                )
            } else {
                emptyList()
            }
            ToolExecution(
                content = ok {
                    put("path", path)
                    put("text", result.text)
                    if (!result.language.isNullOrBlank()) put("language", result.language)
                }.content,
                observations = obs,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: BackupStopped) {
            fail("transcribe_stopped_by_user", e.message ?: "the user stopped the backup model", false)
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
