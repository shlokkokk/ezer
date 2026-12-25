package com.shlok.ezer.core.engine.media

import com.shlok.ezer.core.cap.audio.AudioCapability as OldAudioCapability
import com.shlok.ezer.core.cap.audio.AudioPort as OldAudioPort
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesCapability as OldDeviceFilesCapability
import com.shlok.ezer.core.cap.devicefiles.DeviceFilesPort as OldDeviceFilesPort
import com.shlok.ezer.core.cap.image.ImageCapability as OldImageCapability
import com.shlok.ezer.core.cap.image.ImagePort as OldImagePort
import com.shlok.ezer.core.cap.transcribe.TranscribeCapability as OldTranscribeCapability
import com.shlok.ezer.core.cap.transcribe.TranscribePort as OldTranscribePort
import com.shlok.ezer.core.cap.transcribe.Transcript as OldTranscript
import com.shlok.ezer.core.cap.video.VideoCapability as OldVideoCapability
import com.shlok.ezer.core.cap.video.VideoPort as OldVideoPort
import com.shlok.ezer.core.model.ImageCapabilities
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
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Compares capability IDs and offered tool names between old (core.cap.*)
 * and new (core.engine.media.*) implementations across all five media families.
 */
class MediaOldNewTest {

    @Test
    fun allFiveCapabilitiesExposeIdenticalIdsAndToolSets() {
        val oldVid = OldVideoCapability(object : OldVideoPort {
            override suspend fun info(path: String) = throw NotImplementedError()
            override suspend fun frames(path: String, count: Int) = throw NotImplementedError()
            override suspend fun saveToMovies(path: String, name: String?) = throw NotImplementedError()
        })
        val newVid = VideoCapability(object : VideoPort {
            override suspend fun info(path: String) = throw NotImplementedError()
            override suspend fun frames(path: String, count: Int) = throw NotImplementedError()
            override suspend fun saveToMovies(path: String, name: String?) = throw NotImplementedError()
        })
        assertEquals(oldVid.id, newVid.id)
        assertEquals(oldVid.tools().map { it.name }.toSet(), newVid.tools().map { it.name }.toSet())

        val oldImg = OldImageCapability(object : OldImagePort {
            override val modelName = "m"
            override val capabilities = ImageCapabilities(supportsEdit = true)
            override suspend fun generate(request: ImageRequest) = ImageResponse(emptyList())
            override suspend fun readReference(path: String) = throw NotImplementedError()
            override suspend fun store(image: com.shlok.ezer.core.model.GeneratedImage, nameHint: String?, prompt: String) = throw NotImplementedError()
            override suspend fun saveToGallery(path: String, name: String?) = throw NotImplementedError()
        }, saveEnabled = true, askBeforeSave = true, maxPerTask = 4)
        val newImg = ImageCapability(object : ImagePort {
            override val modelName = "m"
            override val capabilities = ImageCapabilities(supportsEdit = true)
            override suspend fun generate(request: ImageRequest) = ImageResponse(emptyList())
            override suspend fun readReference(path: String) = throw NotImplementedError()
            override suspend fun store(image: com.shlok.ezer.core.model.GeneratedImage, nameHint: String?, prompt: String) = throw NotImplementedError()
            override suspend fun saveToGallery(path: String, name: String?) = throw NotImplementedError()
        }, saveEnabled = true, askBeforeSave = true, maxPerTask = 4)
        assertEquals(oldImg.id, newImg.id)
        assertEquals(oldImg.tools().map { it.name }.toSet(), newImg.tools().map { it.name }.toSet())

        val oldAud = OldAudioCapability(object : OldAudioPort {
            override val modelName = "m"
            override val capabilities = TtsCapabilities()
            override suspend fun synthesize(request: TtsRequest) = TtsResponse(ByteArray(0), "audio/wav")
            override suspend fun store(response: TtsResponse, nameHint: String?, text: String) = StoredAudio("/workspace/a.wav", 0, "audio/wav")
            override suspend fun saveToMusic(path: String, name: String?) = SavedAudio("a.wav", "u", 0)
            override suspend fun speak(request: TtsRequest) {}
        }, saveEnabled = true, askBeforeSave = true, speakTool = true)
        val newAud = AudioCapability(object : AudioPort {
            override val modelName = "m"
            override val capabilities = TtsCapabilities()
            override suspend fun synthesize(request: TtsRequest) = TtsResponse(ByteArray(0), "audio/wav")
            override suspend fun store(response: TtsResponse, nameHint: String?, text: String) = StoredAudio("/workspace/a.wav", 0, "audio/wav")
            override suspend fun saveToMusic(path: String, name: String?) = SavedAudio("a.wav", "u", 0)
            override suspend fun speak(request: TtsRequest) {}
        }, saveEnabled = true, askBeforeSave = true, speakTool = true)
        assertEquals(oldAud.id, newAud.id)
        assertEquals(oldAud.tools().map { it.name }.toSet(), newAud.tools().map { it.name }.toSet())

        val oldTr = OldTranscribeCapability(fixedPort = object : OldTranscribePort {
            override suspend fun transcribe(path: String, language: String?) = OldTranscript("ok")
        })
        val newTr = TranscribeCapability(fixedPort = object : TranscribePort {
            override suspend fun transcribe(path: String, language: String?) = Transcript("ok")
        })
        assertEquals(oldTr.id, newTr.id)
        assertEquals(oldTr.tools().map { it.name }.toSet(), newTr.tools().map { it.name }.toSet())

        val oldDf = OldDeviceFilesCapability(object : OldDeviceFilesPort {
            override suspend fun list(path: String?, cursor: String?, limit: Int) = DeviceFilePage(emptyList())
            override suspend fun importFile(path: String, workspace: String) = DeviceFileImport("/workspace/a", 0)
            override suspend fun search(query: DeviceFileSearchQuery) = DeviceFileSearchResult(emptyList(), 0, false)
        }, { "/workspace" })
        val newDf = DeviceFilesCapability(object : DeviceFilesPort {
            override suspend fun list(path: String?, cursor: String?, limit: Int) = DeviceFilePage(emptyList())
            override suspend fun importFile(path: String, workspace: String) = DeviceFileImport("/workspace/a", 0)
            override suspend fun search(query: DeviceFileSearchQuery) = DeviceFileSearchResult(emptyList(), 0, false)
        }, "/workspace")
        assertEquals(oldDf.id, newDf.id)
        assertEquals(oldDf.tools().map { it.name }.toSet(), newDf.tools().map { it.name }.toSet())
    }
}
