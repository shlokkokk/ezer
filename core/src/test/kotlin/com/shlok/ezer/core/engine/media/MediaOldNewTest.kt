package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.cap.audio.AudioCapability as OldAudioCapability
import com.shlok.ezer.core.cap.audio.AudioPort
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesCapability as OldDeviceFilesCapability
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesPort
import com.shlok.ezer.core.cap.image.ImageCapability as OldImageCapability
import com.shlok.ezer.core.cap.image.ImagePort
import com.shlok.ezer.core.cap.image.SavedImage
import com.shlok.ezer.core.cap.image.StoredImage
import com.shlok.ezer.core.cap.transcribe.TranscribeCapability as OldTranscribeCapability
import com.shlok.ezer.core.cap.transcribe.TranscribePort
import com.shlok.ezer.core.cap.transcribe.Transcript
import com.shlok.ezer.core.cap.video.SavedVideo
import com.shlok.ezer.core.cap.video.VideoCapability as OldVideoCapability
import com.shlok.ezer.core.cap.video.VideoFrame
import com.shlok.ezer.core.cap.video.VideoInfo
import com.shlok.ezer.core.cap.video.VideoPort
import com.shlok.ezer.core.capability.Capability
import com.shlok.ezer.core.capability.PromptEnv
import com.shlok.ezer.core.model.GeneratedImage
import com.shlok.ezer.core.model.ImageCapabilities
import com.shlok.ezer.core.model.ImageReference
import com.shlok.ezer.core.model.ImageRequest
import com.shlok.ezer.core.model.ImageResponse
import com.shlok.ezer.core.model.SavedAudio
import com.shlok.ezer.core.model.StoredAudio
import com.shlok.ezer.core.model.TtsCapabilities
import com.shlok.ezer.core.model.TtsRequest
import com.shlok.ezer.core.model.TtsResponse
import com.shlok.ezer.core.workspace.DeviceFileImport
import com.shlok.ezer.core.workspace.DeviceFilePage
import com.shlok.ezer.core.workspace.DeviceFileSearchQuery
import com.shlok.ezer.core.workspace.DeviceFileSearchResult
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Compares all 5 capabilities through the public AgentTool / Capability interface:
 * ids, tool names, ToolDef specs (description, params, order), settings (risk, approvalRisk,
 * askFirst, logged, wideTarget, entry, concurrency, label), folds, dynamicAvailability, and sections(env).
 */
class MediaOldNewTest {

    private fun compareCap(old: Capability, new: Capability, diffs: MutableList<String>) {
        assertEquals("id mismatch", old.id, new.id)
        if (old.folds != new.folds) diffs += "${old.id}.folds: old=${old.folds} new=${new.folds}"
        if (old.dynamicAvailability != new.dynamicAvailability) diffs += "${old.id}.dynamicAvailability: old=${old.dynamicAvailability} new=${new.dynamicAvailability}"

        val oldTools = old.tools().associateBy { it.name }
        val newTools = new.tools().associateBy { it.name }
        assertEquals("tool names mismatch for ${old.id}", oldTools.keys, newTools.keys)

        val env = PromptEnv(offered = oldTools.keys, inlineScreen = false)
        assertEquals("sections mismatch for ${old.id}", old.sections(env), new.sections(env))
        assertEquals("closed sections mismatch for ${old.id}", old.sections(PromptEnv(oldTools.keys, false, open = emptySet())), new.sections(PromptEnv(oldTools.keys, false, open = emptySet())))

        for (name in oldTools.keys.sorted()) {
            val ot = oldTools.getValue(name)
            val nt = newTools.getValue(name)
            if (ot.risk != nt.risk) diffs += "$name.risk: old=${ot.risk} new=${nt.risk}"
            if (ot.logged != nt.logged) diffs += "$name.logged: old=${ot.logged} new=${nt.logged}"
            if (ot.wideTarget != nt.wideTarget) diffs += "$name.wideTarget: old=${ot.wideTarget} new=${nt.wideTarget}"
            if (ot.entry != nt.entry) diffs += "$name.entry: old=${ot.entry} new=${nt.entry}"
            if (ot.concurrency != nt.concurrency) diffs += "$name.concurrency: old=${ot.concurrency} new=${nt.concurrency}"
            if (ot.label != nt.label) diffs += "$name.label: old=${ot.label} new=${nt.label}"
            if (ot.def.description != nt.def.description) diffs += "$name.description differs"
            if (ot.def.required != nt.def.required) diffs += "$name.required: old=${ot.def.required} new=${nt.def.required}"
            if (ot.def.props.keys.toList() != nt.def.props.keys.toList()) diffs += "$name.props.keys: old=${ot.def.props.keys} new=${nt.def.props.keys}"
            for ((k, ov) in ot.def.props) {
                val nv = nt.def.props[k]
                if (nv != null && ov != nv) {
                    diffs += "$name.props[$k]: old=$ov new=$nv"
                }
            }

            val sampleArgs = buildJsonObject { put("path", "/workspace/a.png"); put("name", "demo") }
            if (ot.approvalRisk(sampleArgs) != nt.approvalRisk(sampleArgs)) {
                diffs += "$name.approvalRisk: old=${ot.approvalRisk(sampleArgs)} new=${nt.approvalRisk(sampleArgs)}"
            }
            if (ot.askFirst(sampleArgs) != nt.askFirst(sampleArgs)) {
                diffs += "$name.askFirst: old=${ot.askFirst(sampleArgs)} new=${nt.askFirst(sampleArgs)}"
            }
        }
    }

    @Test
    fun compareAllFiveCapabilitiesAndReportAnyDiffs() {
        val vidPort = object : VideoPort {
            override suspend fun info(path: String) = VideoInfo(path, 1000L, 100, 100, "video/mp4", 10L, false)
            override suspend fun frames(path: String, count: Int) = listOf(VideoFrame(0L, ByteArray(1)))
            override suspend fun saveToMovies(path: String, name: String?) = SavedVideo("v.mp4", "u", 10L)
        }
        val imgPort = object : ImagePort {
            override val modelName = "m"
            override val capabilities = ImageCapabilities(supportsEdit = true)
            override suspend fun generate(request: ImageRequest) = ImageResponse(emptyList())
            override suspend fun readReference(path: String) = ImageReference(ByteArray(1), "image/png")
            override suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String) = StoredImage("/workspace/a.png", 1, 1, 1)
            override suspend fun saveToGallery(path: String, name: String?) = SavedImage("a.png", "u", 1L)
        }
        val audPort = object : AudioPort {
            override val modelName = "m"
            override val capabilities = TtsCapabilities()
            override suspend fun synthesize(request: TtsRequest) = TtsResponse(ByteArray(0), "audio/wav")
            override suspend fun store(response: TtsResponse, nameHint: String?, text: String) = StoredAudio("/workspace/a.wav", 0, "audio/wav")
            override suspend fun saveToMusic(path: String, name: String?) = SavedAudio("a.wav", "u", 0)
            override suspend fun speak(request: TtsRequest) {}
        }
        val trPort = object : TranscribePort {
            override suspend fun transcribe(path: String, language: String?) = Transcript("ok")
        }
        val dfPort = object : DeviceFilesPort {
            override suspend fun list(path: String?, cursor: String?, limit: Int) = DeviceFilePage(emptyList())
            override suspend fun importFile(path: String, workspace: String) = DeviceFileImport("/workspace/a", 0)
            override suspend fun search(query: DeviceFileSearchQuery) = DeviceFileSearchResult(emptyList(), 0, false)
        }

        val diffs = mutableListOf<String>()
        compareCap(OldVideoCapability(vidPort), VideoCapability(vidPort), diffs)
        compareCap(OldImageCapability(imgPort, true, true, 4), ImageCapability(imgPort, true, true, 4), diffs)
        compareCap(OldAudioCapability(audPort, true, true, true), AudioCapability(audPort, true, true, true), diffs)
        compareCap(OldTranscribeCapability(fixedPort = trPort), TranscribeCapability(fixedPort = trPort), diffs)
        compareCap(OldDeviceFilesCapability(dfPort) { "/workspace" }, DeviceFilesCapability(dfPort) { "/workspace" }, diffs)

        if (diffs.isNotEmpty()) {
            println("MEDIA_OLD_NEW_DIFFS:\n" + diffs.joinToString("\n"))
        }
        assertTrue("Expected zero structural diffs or inspect printout above:\n" + diffs.joinToString("\n"), diffs.isEmpty())
    }
}
